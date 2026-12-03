package com.beatblock.audio;

import com.beatblock.audio.playback.PcmSpeedResampler;
import com.beatblock.timeline.IAudioPlayer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 多茎播放器 —— 每条 Demucs 茎对应一个独立 OpenAL source，
 * 通过 AL_GAIN 控制静音/独奏，避免依赖 JavaSound（在 Minecraft 环境下不可用）。
 *
 * <p>WAV 加载由后台音频准备服务完成；每条茎保留已解码 PCM，
 * OpenAL 句柄失效时可在渲染线程直接重建，无需再次读取文件。</p>
 */
public final class StemMixer implements IAudioPlayer {

	private static final Logger LOGGER = LoggerFactory.getLogger(StemMixer.class);

	// ── 每条茎的状态 ──────────────────────────────────────────────────────────

	private static final class StemTrack {
		final String key;
		final Path path;
		final PreparedAudio audio;
		final int alSource;
		final int alBuffer;
		volatile boolean muted;
		volatile float gain = 1.0f;

		StemTrack(String key, PreparedAudio audio, int alSource, int alBuffer) {
			this.key = key;
			this.audio = audio;
			this.path = audio.path();
			this.alSource = alSource;
			this.alBuffer = alBuffer;
		}
	}

	// ── 状态字段 ─────────────────────────────────────────────────────────────

	private final Map<String, StemTrack> stems = new LinkedHashMap<>();
	private final AudioPreparationService preparationService;
	private volatile boolean playing = false;
	private volatile double durationSeconds   = 0.0;
	private volatile double lastKnownTimeSeconds = 0.0;
	private volatile double playbackSpeed = 1.0;
	private volatile boolean recoveringOpenAl = false;
	private long stemGeneration;
	// ── 公共 API ─────────────────────────────────────────────────────────────

	public StemMixer() {
		this(AudioPreparationService.shared());
	}

	StemMixer(AudioPreparationService preparationService) {
		this.preparationService = preparationService;
	}

	/**
	 * Synchronous all-or-nothing batch replacement. The supplied paths must already
	 * be canonical stem paths contained by {@code beatmapRoot}.
	 */
	public synchronized boolean loadStems(Map<String, Path> resolvedStems, @Nullable Path beatmapRoot) {
		long generation = ++stemGeneration;
		Map<String, String> validated;
		try {
			validated = validateResolvedStems(resolvedStems, beatmapRoot);
		} catch (Exception e) {
			LOGGER.warn("BeatBlock StemMixer: stem batch validation failed: {}", e.getMessage());
			return false;
		}
		Map<String, PreparedAudio> prepared = new LinkedHashMap<>();
		try {
			for (Map.Entry<String, String> entry : validated.entrySet()) {
				PreparedAudio audio = preparationService.prepareBlocking(entry.getValue(), beatmapRoot);
				if (audio == null) throw new IOException("茎音频准备未返回结果");
				prepared.put(entry.getKey(), audio);
			}
		} catch (Exception e) {
			LOGGER.warn("BeatBlock StemMixer: failed to prepare stem batch: {}", e.getMessage());
			return false;
		}
		return installPreparedStems(prepared, true, generation);
	}

	/**
	 * Prepare every stem on a bounded worker, then atomically replace the mixer on
	 * the client thread. No decode or file read occurs on the render/playback thread.
	 */
	public synchronized void loadStemsAsync(Map<String, Path> resolvedStems, @Nullable Path beatmapRoot,
		Consumer<Boolean> onComplete) {
		long generation = ++stemGeneration;
		Map<String, String> validated;
		try {
			validated = validateResolvedStems(resolvedStems, beatmapRoot);
		} catch (Exception e) {
			LOGGER.warn("BeatBlock StemMixer: stem batch validation failed: {}", e.getMessage());
			onComplete.accept(false);
			return;
		}
		List<String> paths = new java.util.ArrayList<>(validated.values());
		preparationService.submitBatch(beatmapRoot, paths, audios -> {
			Map<String, PreparedAudio> prepared = new LinkedHashMap<>();
			int index = 0;
			for (String key : validated.keySet()) {
				prepared.put(key, audios.get(index++));
			}
			boolean installed = installPreparedStems(prepared, true, generation);
			if (installed) {
				LOGGER.info("BeatBlock StemMixer: loaded {} stems", prepared.size());
			} else {
				LOGGER.warn("BeatBlock StemMixer: stem batch was not installed");
			}
			onComplete.accept(installed);
		}, error -> {
			if (generation == stemGeneration) {
				LOGGER.warn("BeatBlock StemMixer: failed to prepare stem batch: {}", error.getMessage());
			}
			onComplete.accept(false);
		});
	}

	private Map<String, String> validateResolvedStems(Map<String, Path> resolvedStems,
		@Nullable Path beatmapRoot) throws IOException {
		if (resolvedStems == null || resolvedStems.isEmpty()) return Map.of();
		if (beatmapRoot == null) throw new AudioPathPolicy.PolicyException("茎音频根目录不可用");
		Map<String, String> validated = new LinkedHashMap<>();
		for (Map.Entry<String, Path> entry : resolvedStems.entrySet()) {
			if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
				throw new AudioPathPolicy.PolicyException("茎元数据无效");
			}
			// Embedded resolution permits absolute paths only when they are contained.
			Path resolved = AudioPathPolicy.resolveEmbedded(entry.getValue().toString(), beatmapRoot);
			validated.put(entry.getKey(), resolved.toString());
		}
		return validated;
	}

	private synchronized boolean installPreparedStems(Map<String, PreparedAudio> prepared, boolean replaceAll,
		long expectedGeneration) {
		if (expectedGeneration != stemGeneration) return false;
		Map<String, StemTrack> candidates = new LinkedHashMap<>();
		try {
			for (Map.Entry<String, PreparedAudio> entry : prepared.entrySet()) {
				candidates.put(entry.getKey(), createTrack(entry.getKey(), entry.getValue()));
			}
		} catch (Exception e) {
			for (StemTrack candidate : candidates.values()) releaseTrack(candidate);
			LOGGER.warn("BeatBlock StemMixer: failed to upload stem batch: {}", e.getMessage());
			return false;
		}

		if (replaceAll) {
			for (StemTrack old : stems.values()) releaseTrack(old);
			stems.clear();
			durationSeconds = 0.0;
		} else {
			for (String key : candidates.keySet()) {
				StemTrack old = stems.remove(key);
				if (old != null) releaseTrack(old);
			}
		}
		stems.putAll(candidates);
		if (durationSeconds <= 0.0 && !candidates.isEmpty()) {
			PreparedAudio first = candidates.values().iterator().next().audio;
			durationSeconds = first.durationSeconds();
		}
		return true;
	}

	private StemTrack createTrack(String key, PreparedAudio audio) throws IOException {
		if (audio == null || audio.sizeBytes() == 0) throw new IOException("茎 PCM 为空");
		int channels = audio.format().getChannels();
		if (channels != 1 && channels != 2) throw new IOException("不支持的茎声道数: " + channels);
		byte[] pcm = audio.pcmForPlayback();
		ByteBuffer directBuf = ByteBuffer.allocateDirect(pcm.length);
		directBuf.put(pcm).flip();
		int alFormat = channels == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16;
		int buffer = AL10.alGenBuffers();
		try {
			AL10.alBufferData(buffer, alFormat, directBuf, (int) audio.format().getSampleRate());
			int error = AL10.alGetError();
			if (error != AL10.AL_NO_ERROR) throw new IOException("alBufferData failed: 0x" + Integer.toHexString(error));
			int source = AL10.alGenSources();
			try {
				AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
				AL10.alSourcef(source, AL10.AL_GAIN, 1.0f);
				AL10.alSourcef(source, AL10.AL_PITCH, (float) playbackSpeed);
				AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
				AL10.alSource3f(source, AL10.AL_POSITION, 0.0f, 0.0f, 0.0f);
				AL10.alSource3f(source, AL10.AL_VELOCITY, 0.0f, 0.0f, 0.0f);
				if (AL10.alGetError() != AL10.AL_NO_ERROR) throw new IOException("OpenAL source 配置失败");
				return new StemTrack(key, audio, source, buffer);
			} catch (Exception e) {
				AL10.alDeleteSources(source);
				throw e;
			}
		} catch (Exception e) {
			AL10.alDeleteBuffers(buffer);
			throw e;
		}
	}

	/** @return 是否至少有一条茎加载成功（决定 StemMixer 是否为活跃状态）。 */
	public boolean hasStems() {
		synchronized (this) {
			return !stems.isEmpty();
		}
	}

	/** 当前所有茎的总时长（秒，由首条茎计算）。 */
	public double getDurationSeconds() {
		return durationSeconds;
	}

	/**
	 * 停止播放并释放所有 OpenAL 资源。
	 * 必须从渲染线程调用。
	 */
	public synchronized void clearStems() {
		stemGeneration++;
		for (StemTrack t : stems.values()) releaseTrack(t);
		stems.clear();
		playing = false;
		durationSeconds = 0.0;
	}

	/**
	 * 设置指定茎的静音状态（立即生效：通过 AL_GAIN 为 0/1 实现）。
	 *
	 * @param key   茎名称
	 * @param muted true = 静音，false = 恢复
	 */
	public synchronized void setStemMuted(@Nullable String key, boolean muted) {
		ensureOpenAlBackendReady();
		StemTrack t = stems.get(key);
		if (t == null) return;
		t.muted = muted;
		try {
			AL10.alSourcef(t.alSource, AL10.AL_GAIN, muted ? 0.0f : t.gain);
		} catch (Throwable e) {
			LOGGER.debug("OpenAL alSourcef failed for stem={}", key, e);
		}
	}

	// ── IAudioPlayer ─────────────────────────────────────────────────────────

	/** 导出会话恢复：捕获当前各 stem 增益。 */
	public synchronized Map<String, Float> snapshotStemGains() {
		Map<String, Float> gains = new LinkedHashMap<>();
		for (StemTrack track : stems.values()) {
			gains.put(track.key, track.gain);
		}
		return gains;
	}

	/** 导出会话恢复：按捕获值还原 stem 增益（无 stem 时 no-op）。 */
	public synchronized void restoreStemGains(@Nullable Map<String, Float> gains) {
		if (gains == null || gains.isEmpty()) {
			return;
		}
		for (Map.Entry<String, Float> entry : gains.entrySet()) {
			Float volume = entry.getValue();
			if (volume != null) {
				setStemVolume(entry.getKey(), volume);
			}
		}
	}

	/** Applies immediate gain to one stem, or every stem when key is "master". */
	public synchronized boolean setStemVolume(@Nullable String key, float volume) {
		if (!Float.isFinite(volume)) return false;
		float gain = Math.max(0.0f, Math.min(1.0f, volume));
		if (!ensureOpenAlBackendReady()) return false;
		boolean master = key == null || key.isBlank() || "master".equalsIgnoreCase(key);
		boolean applied = false;
		for (StemTrack track : stems.values()) {
			if (!master && !track.key.equalsIgnoreCase(key)) continue;
			track.gain = gain;
			AL10.alSourcef(track.alSource, AL10.AL_GAIN, track.muted ? 0.0f : gain);
			applied = true;
		}
		return applied;
	}
	@Override
	public synchronized boolean isPlaying() {
		ensureOpenAlBackendReady();
		return playing;
	}

	@Override
	public synchronized double getCurrentTimeSeconds() {
		if (!ensureOpenAlBackendReady()) return lastKnownTimeSeconds;
		for (StemTrack t : stems.values()) {
			try {
				lastKnownTimeSeconds = AL11.alGetSourcef(t.alSource, AL11.AL_SEC_OFFSET);
				return lastKnownTimeSeconds;
			} catch (Throwable e) {
				LOGGER.debug("OpenAL alGetSourcef failed for stem={}", t.key, e);
			}
		}
		return lastKnownTimeSeconds;
	}

	@Override
	public synchronized void setCurrentTimeSeconds(double seconds) {
		if (!ensureOpenAlBackendReady()) {
			lastKnownTimeSeconds = Math.max(0.0, seconds);
			playing = false;
			return;
		}
		float secs = (float) Math.max(0.0, seconds);
		lastKnownTimeSeconds = secs;
		boolean wasPlaying = playing;
		if (wasPlaying) pauseAll();
		for (StemTrack t : stems.values()) {
			try {
				AL11.alSourcef(t.alSource, AL11.AL_SEC_OFFSET, secs);
			} catch (Throwable e) {
				LOGGER.debug("OpenAL seek failed for stem={}", t.key, e);
			}
		}
		if (wasPlaying) playAll();
	}

	@Override
	public synchronized void play() {
		if (stems.isEmpty()) return;
		if (!ensureOpenAlBackendReady()) {
			playing = false;
			return;
		}
		playAll();
		playing = true;
	}

	@Override
	public synchronized void pause() {
		if (!ensureOpenAlBackendReady()) {
			playing = false;
			return;
		}
		pauseAll();
		playing = false;
	}

	@Override
	public synchronized void stop() {
		if (!ensureOpenAlBackendReady()) {
			playing = false;
			lastKnownTimeSeconds = 0.0;
			return;
		}
		for (StemTrack t : stems.values()) {
			try {
				AL10.alSourceStop(t.alSource);
				AL11.alSourcef(t.alSource, AL11.AL_SEC_OFFSET, 0.0f);
			} catch (Throwable e) {
				LOGGER.debug("OpenAL stop failed for stem={}", t.key, e);
			}
		}
		playing = false;
		lastKnownTimeSeconds = 0.0;
	}

	@Override
	public synchronized double getPlaybackSpeed() {
		return playbackSpeed;
	}

	@Override
	public synchronized void setPlaybackSpeed(double speed) {
		double clamped = PcmSpeedResampler.clampSpeed(speed);
		this.playbackSpeed = clamped;
		if (stems.isEmpty() || !ensureOpenAlBackendReady()) {
			return;
		}
		applyPitchAll();
	}

	// ── 内部：OpenAL 操作 ─────────────────────────────────────────────────────

	private void applyPitchAll() {
		float pitch = (float) playbackSpeed;
		for (StemTrack t : stems.values()) {
			try {
				AL10.alSourcef(t.alSource, AL10.AL_PITCH, pitch);
			} catch (Throwable e) {
				LOGGER.debug("OpenAL pitch update failed for stem={}", t.key, e);
			}
		}
	}

	private void playAll() {
		if (!ensureOpenAlBackendReady()) return;
		applyPitchAll();
		for (StemTrack t : stems.values()) {
			try {
				AL10.alSourcePlay(t.alSource);
			} catch (Throwable e) {
				LOGGER.warn("BeatBlock StemMixer: alSourcePlay failed stem={}: {}", t.key, e.getMessage());
			}
		}
	}

	private void pauseAll() {
		if (!ensureOpenAlBackendReady()) return;
		for (StemTrack t : stems.values()) {
			try {
				AL10.alSourcePause(t.alSource);
			} catch (Throwable e) {
				LOGGER.debug("OpenAL alSourcePause failed for stem={}", t.key, e);
			}
		}
	}

	private void releaseTrack(StemTrack t) {
		try {
			AL10.alSourceStop(t.alSource);
			AL10.alSourcei(t.alSource, AL10.AL_BUFFER, 0);
			AL10.alDeleteSources(t.alSource);
		} catch (Throwable e) {
			LOGGER.debug("OpenAL source release failed for stem={}", t.key, e);
		}
		try {
			AL10.alDeleteBuffers(t.alBuffer);
		} catch (Throwable e) {
			LOGGER.debug("OpenAL buffer release failed for stem={}", t.key, e);
		}
	}

	private synchronized boolean ensureOpenAlBackendReady() {
		if (stems.isEmpty()) return true;
		if (recoveringOpenAl) return false;
		if (areStemHandlesValid()) return true;
		return recoverOpenAlBackend();
	}

	private boolean areStemHandlesValid() {
		if (stems.isEmpty()) return true;
		try {
			for (StemTrack t : stems.values()) {
				AL10.alGetError();
				boolean sourceValid = AL10.alIsSource(t.alSource);
				int sourceErr = AL10.alGetError();
				boolean bufferValid = AL10.alIsBuffer(t.alBuffer);
				int bufferErr = AL10.alGetError();
				if (sourceErr != AL10.AL_NO_ERROR || bufferErr != AL10.AL_NO_ERROR || !sourceValid || !bufferValid) {
					return false;
				}
			}
			return true;
		} catch (Throwable e) {
			LOGGER.debug("OpenAL handle validation failed", e);
			return false;
		}
	}

	private synchronized boolean recoverOpenAlBackend() {
		if (stems.isEmpty()) return true;
		recoveringOpenAl = true;
		boolean resumePlaying = playing;
		double resumeTime = lastKnownTimeSeconds;
		Map<String, StemTrack> snapshot = new LinkedHashMap<>(stems);
		Map<String, PreparedAudio> retainedAudio = new LinkedHashMap<>();
		Map<String, Boolean> muted = new LinkedHashMap<>();
		Map<String, Float> gains = new LinkedHashMap<>();
		for (StemTrack track : snapshot.values()) {
			retainedAudio.put(track.key, track.audio);
			muted.put(track.key, track.muted);
			gains.put(track.key, track.gain);
		}
		long generation = ++stemGeneration;
		try {
			LOGGER.warn("BeatBlock StemMixer: OpenAL handles became invalid, rebuilding {} stems at {}s",
				snapshot.size(), String.format("%.3f", resumeTime));
			for (StemTrack track : snapshot.values()) releaseTrack(track);
			stems.clear();
			durationSeconds = 0.0;
			if (!installPreparedStems(retainedAudio, true, generation)) {
				playing = false;
				return false;
			}
			for (StemTrack track : stems.values()) {
				track.muted = muted.getOrDefault(track.key, false);
				track.gain = gains.getOrDefault(track.key, 1.0f);
				AL10.alSourcef(track.alSource, AL10.AL_GAIN, track.muted ? 0.0f : track.gain);
			}
			setCurrentTimeSeconds(resumeTime);
			if (resumePlaying) {
				playAll();
				playing = true;
			} else {
				playing = false;
			}
			LOGGER.info("BeatBlock StemMixer: OpenAL backend rebuilt successfully with {} stems", stems.size());
			return true;
		} finally {
			recoveringOpenAl = false;
		}
	}

}
