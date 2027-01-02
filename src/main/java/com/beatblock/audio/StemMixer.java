package com.beatblock.audio;

import com.beatblock.audio.playback.OpenAlRingStream;
import com.beatblock.audio.playback.PcmSpeedResampler;
import com.beatblock.timeline.IAudioPlayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.LineUnavailableException;
import java.io.IOException;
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
		final OpenAlRingStream stream;
		volatile boolean muted;
		volatile float gain = 1.0f;

		StemTrack(String key, PreparedAudio audio, OpenAlRingStream stream) {
			this.key = key;
			this.audio = audio;
			this.path = audio.path();
			this.stream = stream;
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
	/**
	 * Logical audio-resource identity for PresentationBaseline (BB-287).
	 * Bumps only on successful stem replace / clear — never on OpenAL backend rebuild.
	 */
	private long resourceGeneration;
	/** Cancels in-flight async loads when a newer load starts (BB-287). */
	private long loadEpoch;
	/** Diagnostic OpenAL rebuild counter; does not affect resource identity (BB-287). */
	private long backendEpoch;
	/** Independent bus gain multiplied into every stem (BB-281). Default 1. */
	private volatile float masterGain = 1.0f;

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
		long attempt = ++loadEpoch;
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
		return installPreparedStems(prepared, true, attempt, true, true);
	}

	/**
	 * Prepare every stem on a bounded worker, then atomically replace the mixer on
	 * the client thread. No decode or file read occurs on the render/playback thread.
	 */
	public synchronized void loadStemsAsync(Map<String, Path> resolvedStems, @Nullable Path beatmapRoot,
		Consumer<Boolean> onComplete) {
		long attempt = ++loadEpoch;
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
			boolean installed = installPreparedStems(prepared, true, attempt, true, true);
			if (installed) {
				LOGGER.info("BeatBlock StemMixer: loaded {} stems", prepared.size());
			} else {
				LOGGER.warn("BeatBlock StemMixer: stem batch was not installed");
			}
			onComplete.accept(installed);
		}, error -> {
			if (attempt == loadEpoch) {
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

	/**
	 * @param expectedLoadEpoch       must match {@link #loadEpoch} (async cancellation)
	 * @param resetMasterOnReplace    true for user resource replace; false for OpenAL rebuild (BB-286)
	 * @param bumpResourceGeneration  true when logical audio identity changes (BB-287)
	 */
	private synchronized boolean installPreparedStems(
		Map<String, PreparedAudio> prepared,
		boolean replaceAll,
		long expectedLoadEpoch,
		boolean resetMasterOnReplace,
		boolean bumpResourceGeneration
	) {
		if (expectedLoadEpoch != loadEpoch) return false;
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
			if (resetMasterOnReplace) {
				masterGain = 1.0f;
			}
			if (bumpResourceGeneration) {
				resourceGeneration++;
			}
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
		OpenAlRingStream stream = useOfflineOpenAlForTest
			? OpenAlRingStream.createOfflineForTest()
			: new OpenAlRingStream();
		try {
			stream.open(audio.pcmForPlayback(), audio.format(), 1.0f, (float) playbackSpeed);
			return new StemTrack(key, audio, stream);
		} catch (LineUnavailableException e) {
			stream.close();
			throw new IOException("OpenAL 环形流初始化失败: " + e.getMessage(), e);
		} catch (Throwable e) {
			stream.close();
			throw new IOException("OpenAL 环形流初始化失败: " + e.getMessage(), e);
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
		loadEpoch++;
		resourceGeneration++;
		for (StemTrack t : stems.values()) releaseTrack(t);
		stems.clear();
		playing = false;
		durationSeconds = 0.0;
		masterGain = 1.0f;
	}

	/**
	 * Logical stem-resource generation for PresentationBaseline identity (BB-283/287).
	 * Unchanged across OpenAL backend rebuilds.
	 */
	public synchronized long stemGeneration() {
		return resourceGeneration;
	}

	/** Alias of {@link #stemGeneration()} — logical resource identity (BB-287). */
	public synchronized long resourceGeneration() {
		return resourceGeneration;
	}

	/** OpenAL rebuild count (diagnostic only; not part of baseline identity). */
	public synchronized long backendEpoch() {
		return backendEpoch;
	}

	public synchronized float masterGain() {
		return masterGain;
	}

	/** Effective OpenAL gain for a stem base gain under current master (BB-281/286). */
	public synchronized float effectiveGainFor(float stemGain) {
		return effectiveGain(stemGain);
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
			t.stream.setGain(muted ? 0.0f : effectiveGain(t.gain));
		} catch (Throwable e) {
			LOGGER.debug("OpenAL gain update failed for stem={}", key, e);
		}
	}

	// ── IAudioPlayer ─────────────────────────────────────────────────────────

	/**
	 * Snapshot mix state: {@code master} bus gain plus per-stem gains (not effective product).
	 */
	public synchronized Map<String, Float> snapshotStemGains() {
		Map<String, Float> gains = new LinkedHashMap<>();
		gains.put("master", masterGain);
		for (StemTrack track : stems.values()) {
			gains.put(track.key, track.gain);
		}
		return gains;
	}

	/** 导出会话恢复：按捕获值还原 master + stem 增益（无 stem 时仍可还原 master）。 */
	public synchronized void restoreStemGains(@Nullable Map<String, Float> gains) {
		if (gains == null || gains.isEmpty()) {
			return;
		}
		Float master = null;
		Map<String, Float> stemsOnly = new LinkedHashMap<>();
		for (Map.Entry<String, Float> entry : gains.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) {
				continue;
			}
			if ("master".equalsIgnoreCase(entry.getKey())) {
				master = entry.getValue();
			} else {
				stemsOnly.put(entry.getKey(), entry.getValue());
			}
		}
		applyResolvedGains(master != null ? master : masterGain, stemsOnly);
	}

	/**
	 * One-shot deterministic mix apply (BB-281/282):
	 * {@code effective = clamp(masterGain * stemGain)} per stem.
	 * Missing stem keys keep their previous stem gain.
	 */
	/** Test-only: force {@link #applyResolvedGains} to fail without touching OpenAL (BB-296). */
	private volatile boolean forceApplyGainsFailureForTest;

	/**
	 * Test-only: create stems with {@link OpenAlRingStream#createOfflineForTest()} so Wave B
	 * can exercise Master×Stem / mute / rebuild without a native OpenAL device.
	 */
	private volatile boolean useOfflineOpenAlForTest;

	/** Wave B / BB-296 test hook. */
	public void setForceApplyGainsFailureForTest(boolean force) {
		this.forceApplyGainsFailureForTest = force;
	}

	/** Wave B offline OpenAL hook. */
	public void setUseOfflineOpenAlForTest(boolean offline) {
		this.useOfflineOpenAlForTest = offline;
	}

	public synchronized boolean applyResolvedGains(float master, @Nullable Map<String, Float> stemGains) {
		if (!Float.isFinite(master)) {
			return false;
		}
		if (forceApplyGainsFailureForTest) {
			return false;
		}
		if (!ensureOpenAlBackendReady()) {
			return false;
		}
		applyLogicalGains(master, stemGains);
		return refreshAllEffectiveGains();
	}

	/**
	 * Restore logical Master/Stem gains even when OpenAL apply is unavailable.
	 * Used when abandoning presentation ownership on project switch (R3-07) so show
	 * gains cannot become the next project's captured baseline.
	 */
	public synchronized void restoreLogicalGainsIgnoringBackend(float master, @Nullable Map<String, Float> stemGains) {
		if (!Float.isFinite(master)) {
			return;
		}
		applyLogicalGains(master, stemGains);
		if (!forceApplyGainsFailureForTest && ensureOpenAlBackendReady()) {
			refreshAllEffectiveGains();
		}
	}

	private void applyLogicalGains(float master, @Nullable Map<String, Float> stemGains) {
		this.masterGain = clamp01(master);
		if (stemGains == null) {
			return;
		}
		for (Map.Entry<String, Float> entry : stemGains.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) {
				continue;
			}
			if ("master".equalsIgnoreCase(entry.getKey())) {
				continue;
			}
			StemTrack track = findStemIgnoreCase(entry.getKey());
			if (track != null) {
				track.gain = clamp01(entry.getValue());
			}
		}
	}

	/**
	 * Sets master bus gain when key is {@code master}; otherwise sets one stem's base gain.
	 * Effective OpenAL gain is always {@code masterGain * stem.gain} (BB-281).
	 */
	public synchronized boolean setStemVolume(@Nullable String key, float volume) {
		if (!Float.isFinite(volume)) return false;
		float gain = clamp01(volume);
		if (!ensureOpenAlBackendReady()) return false;
		boolean master = key == null || key.isBlank() || "master".equalsIgnoreCase(key);
		if (master) {
			this.masterGain = gain;
			return refreshAllEffectiveGains();
		}
		StemTrack track = findStemIgnoreCase(key != null ? key : "");
		if (track == null) {
			return false;
		}
		track.gain = gain;
		try {
			track.stream.setGain(track.muted ? 0.0f : effectiveGain(track.gain));
			return true;
		} catch (Throwable e) {
			LOGGER.debug("OpenAL gain update failed for stem={}", key, e);
			return false;
		}
	}

	private boolean refreshAllEffectiveGains() {
		boolean applied = stems.isEmpty();
		for (StemTrack track : stems.values()) {
			try {
				track.stream.setGain(track.muted ? 0.0f : effectiveGain(track.gain));
				applied = true;
			} catch (Throwable e) {
				LOGGER.debug("OpenAL gain refresh failed for stem={}", track.key, e);
			}
		}
		return applied;
	}

	private float effectiveGain(float stemGain) {
		return clamp01(masterGain * stemGain);
	}

	private static float clamp01(float value) {
		return Float.isFinite(value) ? Math.max(0.0f, Math.min(1.0f, value)) : 0.0f;
	}

	private @Nullable StemTrack findStemIgnoreCase(String key) {
		StemTrack direct = stems.get(key);
		if (direct != null) {
			return direct;
		}
		for (StemTrack track : stems.values()) {
			if (track.key.equalsIgnoreCase(key)) {
				return track;
			}
		}
		return null;
	}

	/** 供客户端 tick 周期性续填环形缓冲区，避免长曲目流式欠载。 */
	public synchronized void tick() {
		if (stems.isEmpty() || !ensureOpenAlBackendReady()) {
			return;
		}
		pollAll();
	}

	@Override
	public synchronized boolean isPlaying() {
		ensureOpenAlBackendReady();
		if (playing) {
			pollAll();
		}
		return playing;
	}

	@Override
	public synchronized double getCurrentTimeSeconds() {
		if (!ensureOpenAlBackendReady()) return lastKnownTimeSeconds;
		pollAll();
		for (StemTrack t : stems.values()) {
			try {
				lastKnownTimeSeconds = t.stream.positionSeconds(lastKnownTimeSeconds);
				return lastKnownTimeSeconds;
			} catch (Throwable e) {
				LOGGER.debug("OpenAL position query failed for stem={}", t.key, e);
			}
		}
		return lastKnownTimeSeconds;
	}

	@Override
	public synchronized void setCurrentTimeSeconds(double seconds) {
		if (!Double.isFinite(seconds)) return;
		if (!ensureOpenAlBackendReady()) {
			lastKnownTimeSeconds = Math.max(0.0, seconds);
			playing = false;
			return;
		}
		double secs = Math.max(0.0, seconds);
		lastKnownTimeSeconds = secs;
		boolean wasPlaying = playing;
		if (wasPlaying) pauseAll();
		for (StemTrack t : stems.values()) {
			try {
				t.stream.seek(secs, false);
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
				t.stream.stop();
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

	private void pollAll() {
		boolean allEnded = playing && !stems.isEmpty();
		for (StemTrack t : stems.values()) {
			try {
				t.stream.poll(playing);
				if (allEnded && !t.stream.hasReachedEnd(true)) {
					allEnded = false;
				}
			} catch (Throwable e) {
				allEnded = false;
				LOGGER.debug("OpenAL ring poll failed for stem={}", t.key, e);
			}
		}
		if (allEnded && durationSeconds > 0.0) {
			playing = false;
			lastKnownTimeSeconds = durationSeconds;
		}
	}

	private void applyPitchAll() {
		float pitch = (float) playbackSpeed;
		for (StemTrack t : stems.values()) {
			try {
				t.stream.setPitch(pitch);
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
				t.stream.play(false);
			} catch (Throwable e) {
				LOGGER.warn("BeatBlock StemMixer: alSourcePlay failed stem={}: {}", t.key, e.getMessage());
			}
		}
	}

	private void pauseAll() {
		if (!ensureOpenAlBackendReady()) return;
		for (StemTrack t : stems.values()) {
			try {
				t.stream.pause();
			} catch (Throwable e) {
				LOGGER.debug("OpenAL alSourcePause failed for stem={}", t.key, e);
			}
		}
	}

	private void releaseTrack(StemTrack t) {
		try {
			t.stream.close();
		} catch (Throwable e) {
			LOGGER.debug("OpenAL ring stream release failed for stem={}", t.key, e);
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
				if (!t.stream.isValid()) {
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
		float retainedMaster = masterGain;
		Map<String, StemTrack> snapshot = new LinkedHashMap<>(stems);
		Map<String, PreparedAudio> retainedAudio = new LinkedHashMap<>();
		Map<String, Boolean> muted = new LinkedHashMap<>();
		Map<String, Float> gains = new LinkedHashMap<>();
		for (StemTrack track : snapshot.values()) {
			retainedAudio.put(track.key, track.audio);
			muted.put(track.key, track.muted);
			gains.put(track.key, track.gain);
		}
		try {
			LOGGER.warn("BeatBlock StemMixer: OpenAL handles became invalid, rebuilding {} stems at {}s",
				snapshot.size(), String.format("%.3f", resumeTime));
			for (StemTrack track : snapshot.values()) releaseTrack(track);
			stems.clear();
			durationSeconds = 0.0;
			// Keep loadEpoch / resourceGeneration — same logical audio (BB-286/287).
			if (!installPreparedStems(retainedAudio, true, loadEpoch, false, false)) {
				playing = false;
				return false;
			}
			restoreLogicalMixAfterBackendRebuild(retainedMaster, gains, muted);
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

	/**
	 * Shared mix restore after OpenAL backend rebuild (BB-286/295).
	 * Production recovery and tests must call this same path.
	 */
	private synchronized void restoreLogicalMixAfterBackendRebuild(
		float retainedMaster,
		@Nullable Map<String, Float> stemGains,
		@Nullable Map<String, Boolean> muted
	) {
		masterGain = clamp01(retainedMaster);
		for (StemTrack track : stems.values()) {
			if (stemGains != null && stemGains.containsKey(track.key)) {
				Float g = stemGains.get(track.key);
				if (g != null) {
					track.gain = clamp01(g);
				}
			}
			if (muted != null && muted.containsKey(track.key)) {
				track.muted = Boolean.TRUE.equals(muted.get(track.key));
			}
		}
		refreshAllEffectiveGains();
		backendEpoch++;
	}

	/**
	 * Package-visible test entry that exercises the same restore path as {@link #recoverOpenAlBackend()}.
	 */
	synchronized void restoreMixAfterBackendRebuildForTest(
		float retainedMaster,
		@Nullable Map<String, Float> stemGains,
		@Nullable Map<String, Boolean> muted
	) {
		restoreLogicalMixAfterBackendRebuild(retainedMaster, stemGains, muted);
	}

}
