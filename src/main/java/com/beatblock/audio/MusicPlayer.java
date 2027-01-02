package com.beatblock.audio;

import com.beatblock.audio.playback.JavaSoundMixerSupport;
import com.beatblock.audio.playback.OpenAlMusicBackend;
import com.beatblock.audio.playback.PcmSpeedResampler;
import com.beatblock.audio.playback.StreamMusicBackend;
import com.beatblock.timeline.IAudioPlayer;
import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;

/**
 * 音乐播放与进度控制，与 BeatScheduler 同步驱动时间轴。
 * 播放后端：Clip / SourceDataLine / OpenAL（见 {@code com.beatblock.audio.playback}）。
 * <p>
 * 所有公共 API 在实例监视器上同步，可从 UI 线程与 OpenAL 恢复回调安全调用。
 */
public class MusicPlayer implements IAudioPlayer {
	private static final Logger LOGGER = LoggerFactory.getLogger(MusicPlayer.class);

	private boolean playing;
	private double currentTimeSeconds;
	private double durationSeconds;
	private double playbackSpeed = 1.0;
	private @Nullable Clip audioClip;
	private StreamMusicBackend streamBackend = new StreamMusicBackend();
	private OpenAlMusicBackend openAlBackend;
	private final AudioPreparationService preparationService;
	private final @Nullable PreparedAudioInstaller preparedAudioInstaller;
	private @Nullable String loadedAudioPath;
	private @Nullable String lastLoadError;
	private @Nullable PreparedAudio preparedAudio;
	private @Nullable String loadedRequestKey;
	private @Nullable String boundRequestRawPath;
	private @Nullable Path boundRequestProjectRoot;
	private long loadGeneration;
	private @Nullable PendingLoad pendingLoad;
	private boolean playWhenReady;
	private double pendingSeekSeconds;
	private @Nullable String failedRequestKey;
	private boolean muted;
	private boolean recoveringOpenAl;

	@FunctionalInterface
	interface PreparedAudioInstaller {
		void install(PreparedAudio audio) throws Exception;
	}

	private record PendingLoad(
		String rawPath,
		@Nullable Path containmentRoot,
		long generation,
		String requestKey,
		double seekSeconds,
		boolean playWhenReady
	) {}

	public MusicPlayer() {
		this(AudioPreparationService.shared(), null);
	}

	MusicPlayer(AudioPreparationService preparationService) {
		this(preparationService, null);
	}

	MusicPlayer(AudioPreparationService preparationService, @Nullable PreparedAudioInstaller installer) {
		this.playing = false;
		this.currentTimeSeconds = 0;
		this.durationSeconds = 0;
		this.muted = false;
		this.audioClip = null;
		this.loadedAudioPath = null;
		this.lastLoadError = null;
		this.preparationService = preparationService != null ? preparationService : AudioPreparationService.shared();
		this.preparedAudioInstaller = installer;
		this.openAlBackend = new OpenAlMusicBackend(LOGGER, this::recoverOpenAlBackend);
	}

	public synchronized void setMuted(boolean muted) {
		this.muted = muted;
		applyOutputGain();
	}

	public synchronized boolean isMuted() {
		return muted;
	}

	public synchronized boolean isPlaying() {
		syncClipState();
		return playing;
	}

	public synchronized void play() {
		syncClipState();
		if (pendingLoad != null) {
			// BB-145: silence old backends; playWhenReady applies only to the pending request.
			playWhenReady = true;
			pendingLoad = new PendingLoad(
				pendingLoad.rawPath(),
				pendingLoad.containmentRoot(),
				pendingLoad.generation(),
				pendingLoad.requestKey(),
				pendingLoad.seekSeconds(),
				true
			);
			pendingSeekSeconds = pendingLoad.seekSeconds();
			silenceActiveBackendsWithoutClearingPending();
			playing = false;
			applyOutputGain();
			return;
		}
		if (audioClip != null) {
			if (durationSeconds > 0 && currentTimeSeconds >= durationSeconds - 0.001) {
				currentTimeSeconds = 0;
				audioClip.setMicrosecondPosition(0);
			}
			audioClip.start();
			LOGGER.info("BeatBlock MusicPlayer: playback started path={} time={}s", loadedAudioPath, String.format("%.3f", currentTimeSeconds));
		} else if (streamBackend.isActive()) {
			if (durationSeconds > 0 && currentTimeSeconds >= durationSeconds - 0.001) {
				streamBackend.setBytePosition(0);
				currentTimeSeconds = 0;
			}
			streamBackend.setStreamRunning(true);
			if (!startStreamPlayback()) {
				LOGGER.warn("BeatBlock MusicPlayer: stream playback start failed. lastLoadError={}", lastLoadError);
				playing = false;
				return;
			}
		} else if (openAlBackend.isActive()) {
			if (!ensureOpenAlBackendReady()) {
				LOGGER.warn("BeatBlock MusicPlayer: OpenAL backend is unavailable after device reset. lastLoadError={}", lastLoadError);
				playing = false;
				return;
			}
			boolean restart = durationSeconds > 0 && currentTimeSeconds >= durationSeconds - 0.001;
			if (restart) {
				currentTimeSeconds = 0;
			}
			openAlBackend.play(restart, currentTimeSeconds);
			LOGGER.info("BeatBlock MusicPlayer: OpenAL playback started path={} time={}s", loadedAudioPath, String.format("%.3f", currentTimeSeconds));
		} else {
			LOGGER.warn("BeatBlock MusicPlayer: play requested but no audio clip is loaded. lastLoadError={}", lastLoadError);
		}
		applyOutputGain();
		playing = true;
	}

	public synchronized void pause() {
		playWhenReady = false;
		if (pendingLoad != null) {
			pendingLoad = new PendingLoad(
				pendingLoad.rawPath(),
				pendingLoad.containmentRoot(),
				pendingLoad.generation(),
				pendingLoad.requestKey(),
				pendingLoad.seekSeconds(),
				false
			);
		}
		if (audioClip != null) {
			audioClip.stop();
			currentTimeSeconds = clipPositionSeconds();
		} else if (streamBackend.isActive()) {
			streamBackend.setStreamRunning(false);
			streamBackend.stopPlayback(false);
			currentTimeSeconds = streamBackend.positionSeconds(currentTimeSeconds);
		} else if (openAlBackend.isActive()) {
			if (!ensureOpenAlBackendReady()) {
				playing = false;
				return;
			}
			currentTimeSeconds = openAlBackend.positionSeconds(currentTimeSeconds);
			openAlBackend.pause(currentTimeSeconds);
		}
		playing = false;
	}

	public synchronized void stop() {
		cancelPendingLoad();
		if (audioClip != null) {
			audioClip.stop();
			audioClip.setMicrosecondPosition(0);
		} else if (streamBackend.isActive()) {
			streamBackend.setStreamRunning(false);
			streamBackend.stopPlayback(true);
		} else if (openAlBackend.isActive()) {
			if (!ensureOpenAlBackendReady()) {
				playing = false;
				currentTimeSeconds = 0;
				return;
			}
			openAlBackend.stop();
		}
		playing = false;
		currentTimeSeconds = 0;
	}

	public synchronized double getCurrentTimeSeconds() {
		syncClipState();
		return currentTimeSeconds;
	}

		public synchronized void setCurrentTimeSeconds(double currentTimeSeconds) {
			if (!Double.isFinite(currentTimeSeconds)) return;
			// BB-144: pending seek must not be clamped by the old asset's duration.
			if (pendingLoad != null) {
				double seek = Math.max(0, currentTimeSeconds);
				pendingSeekSeconds = seek;
				this.currentTimeSeconds = seek;
				pendingLoad = new PendingLoad(
					pendingLoad.rawPath(),
					pendingLoad.containmentRoot(),
					pendingLoad.generation(),
					pendingLoad.requestKey(),
					seek,
					pendingLoad.playWhenReady() || playWhenReady
				);
				return;
			}
			if (durationSeconds > 0) {
				this.currentTimeSeconds = Math.max(0, Math.min(currentTimeSeconds, durationSeconds));
			} else {
				this.currentTimeSeconds = Math.max(0, currentTimeSeconds);
			}
			pendingSeekSeconds = this.currentTimeSeconds;

		if (audioClip != null) {
			boolean restart = playing && audioClip.isRunning();
			audioClip.stop();
			audioClip.setMicrosecondPosition((long) Math.max(0, this.currentTimeSeconds * 1_000_000.0));
			if (restart) {
				audioClip.start();
			}
		} else if (streamBackend.isActive()) {
			streamBackend.setBytePosition(streamBackend.bytePositionForSeconds(this.currentTimeSeconds));
			if (playing) {
				streamBackend.setStreamRunning(false);
				streamBackend.stopPlayback(false);
				streamBackend.setStreamRunning(true);
				startStreamPlayback();
			}
		} else if (openAlBackend.isActive()) {
			if (!ensureOpenAlBackendReady()) {
				playing = false;
				return;
			}
			openAlBackend.seek(this.currentTimeSeconds, playing);
		}
	}

	public synchronized double getDurationSeconds() {
		return durationSeconds;
	}

	public synchronized void setDurationSeconds(double durationSeconds) {
		this.durationSeconds = Double.isFinite(durationSeconds) ? Math.max(0, durationSeconds) : 0.0;
	}

	@Override
	public synchronized double getPlaybackSpeed() {
		return playbackSpeed;
	}

	@Override
	public synchronized void setPlaybackSpeed(double playbackSpeed) {
		double clamped = PcmSpeedResampler.clampSpeed(playbackSpeed);
		if (Math.abs(this.playbackSpeed - clamped) <= 1e-6) {
			return;
		}
		this.playbackSpeed = clamped;
		streamBackend.setPlaybackSpeed(clamped);
		openAlBackend.setPlaybackSpeed(clamped);
		if (audioClip != null && !PcmSpeedResampler.isUnitySpeed(clamped) && preparedAudio != null) {
			migrateClipToVariableSpeedBackend();
			return;
		}
		if (streamBackend.isActive() && playing) {
			double pos = streamBackend.positionSeconds(currentTimeSeconds);
			currentTimeSeconds = pos;
			streamBackend.setBytePosition(streamBackend.bytePositionForSeconds(pos));
			streamBackend.setStreamRunning(false);
			streamBackend.stopPlayback(false);
			streamBackend.setStreamRunning(true);
			if (!startStreamPlayback()) {
				playing = false;
			} else {
				applyOutputGain();
			}
		} else if (openAlBackend.isActive()) {
			if (ensureOpenAlBackendReady()) {
				openAlBackend.setPlaybackSpeed(clamped);
			}
		}
	}

	private void migrateClipToVariableSpeedBackend() {
		PreparedAudio audio = preparedAudio;
		if (audio == null) return;
		boolean wasPlaying = playing;
		double resumeTime = clipPositionSeconds();
		try {
			openPcmAsPlaybackBackend(audio.pcmForPlayback(), audio.format());
			currentTimeSeconds = Math.max(0.0, Math.min(resumeTime, durationSeconds));
			applyOutputGain();
			if (streamBackend.isActive()) {
				streamBackend.setBytePosition(streamBackend.bytePositionForSeconds(currentTimeSeconds));
				if (wasPlaying) {
					streamBackend.setStreamRunning(true);
					if (!startStreamPlayback()) {
						playing = false;
					} else {
						applyOutputGain();
					}
				}
			} else if (openAlBackend.isActive()) {
				openAlBackend.setPlaybackSpeed(playbackSpeed);
				openAlBackend.seek(currentTimeSeconds, wasPlaying);
			}
		} catch (Throwable error) {
			LOGGER.warn("BeatBlock MusicPlayer: failed to switch Clip to variable-speed backend: {}", error.toString());
		}
	}

	/**
	 * Queue an explicit local import. Returns false only for an invalid request;
	 * true means preparation was accepted, not that decoding has completed.
	 */
	public synchronized boolean loadAudio(@Nullable String path) {
		return requestLoad(path, null);
	}

	/** Queue project-embedded audio, confined to the owning project's real directory. */
	public synchronized boolean loadEmbeddedAudio(@Nullable String path, @Nullable Path projectRoot) {
		if (projectRoot == null) {
			lastLoadError = BBTexts.get("beatblock.audio.player.error.project_dir_unavailable");
			return false;
		}
		return requestLoad(path, projectRoot);
	}

	/** Best-effort cache warming for the next segmented-audio boundary. */
	public void preloadAudio(@Nullable String path, @Nullable Path projectRoot) {
		preparationService.preload(path, projectRoot);
	}

	/** Project-open preparation may block off the play/seek/tick paths. */
	public synchronized @Nullable PreparedAudio prepareAudioBlocking(@Nullable String path, @Nullable Path projectRoot)
		throws IOException {
		return preparationService.prepareBlocking(path, projectRoot);
	}

	/** Atomically install already prepared PCM, preserving current audio on failure. */
	public synchronized boolean commitPreparedAudio(@Nullable PreparedAudio audio) {
		return commitPreparedAudio(audio, null, null);
	}

	/**
	 * Install prepared PCM and bind an in-memory request key so playback ticks never need
	 * filesystem identity probes. When {@code rawPath} is null, the resolved audio path is
	 * treated as an explicit import key.
	 */
	public synchronized boolean commitPreparedAudio(
		@Nullable PreparedAudio audio,
		@Nullable String rawPath,
		@Nullable Path projectRoot
	) {
		cancelPendingLoad();
		if (audio == null || audio.sizeBytes() == 0) {
			lastLoadError = BBTexts.get("beatblock.audio.player.error.empty_prepared");
			return false;
		}
		try {
			installPreparedAudio(audio);
			preparedAudio = audio;
			loadedAudioPath = audio.path().toAbsolutePath().normalize().toString();
			bindRequestIdentity(rawPath, projectRoot, audio);
			durationSeconds = audio.durationSeconds();
			playing = false;
			currentTimeSeconds = 0;
			lastLoadError = null;
			applyOutputGain();
			LOGGER.info("BeatBlock MusicPlayer: audio prepared path={} duration={}s",
				loadedAudioPath, String.format("%.3f", durationSeconds));
			return true;
		} catch (Throwable error) {
			lastLoadError = formatError("beatblock.audio.player.error.bind_failed", error.getMessage());
			LOGGER.warn("BeatBlock MusicPlayer: failed to install prepared audio path={} reason={}",
				audio.path(), error.toString());
			return false;
		}
	}

	public synchronized @Nullable PreparedAudio getPreparedAudio() {
		return preparedAudio;
	}

	public synchronized @Nullable String getBoundRequestRawPath() {
		return boundRequestRawPath;
	}

	public synchronized @Nullable Path getBoundRequestProjectRoot() {
		return boundRequestProjectRoot;
	}

	public synchronized boolean isLoading() {
		return pendingLoad != null;
	}

	/**
	 * True when the request identity is already installed or is the current pending request.
	 * Hot path: memory key equality only — no filesystem probes.
	 */
	public synchronized boolean isAudioReadyOrPending(@Nullable String path, @Nullable Path projectRoot) {
		Path lexical = projectRoot != null
			? AudioPathPolicy.resolveEmbeddedLexical(path, projectRoot)
			: AudioPathPolicy.resolveImportLexical(path);
		if (lexical == null) return false;
		String key = requestKey(path, projectRoot);
		if (pendingLoad != null && pendingLoad.requestKey().equals(key)) return true;
		return loadedRequestKey != null && loadedRequestKey.equals(key);
	}

	public synchronized boolean hasFailedRequest(@Nullable String path, @Nullable Path projectRoot) {
		return failedRequestKey != null && failedRequestKey.equals(requestKey(path, projectRoot));
	}

	private boolean requestLoad(@Nullable String path, @Nullable Path projectRoot) {
		if (path == null || path.isBlank()) {
			lastLoadError = BBTexts.get("beatblock.audio.player.error.missing_path");
			return false;
		}
		Path lexical = projectRoot != null
			? AudioPathPolicy.resolveEmbeddedLexical(path, projectRoot)
			: AudioPathPolicy.resolveImportLexical(path);
		if (lexical == null) {
			lastLoadError = formatError("beatblock.audio.player.error.unsupported_path", path);
			return false;
		}
		String key = requestKey(path, projectRoot);
		if (loadedRequestKey != null && loadedRequestKey.equals(key)) {
			// A→B→A: returning to the installed selection must invalidate B's pending callback.
			if (pendingLoad != null && !pendingLoad.requestKey().equals(key)) {
				cancelPendingLoad();
			}
			lastLoadError = null;
			return true;
		}
		if (pendingLoad != null && pendingLoad.requestKey().equals(key)) {
			lastLoadError = null;
			return true;
		}

			long generation = ++loadGeneration;
			playWhenReady = playing;
			pendingSeekSeconds = currentTimeSeconds;
			pendingLoad = new PendingLoad(path, projectRoot, generation, key, pendingSeekSeconds, playWhenReady);
			failedRequestKey = null;
			lastLoadError = null;
			preparationService.submit(path, projectRoot,
				prepared -> completeLoad(generation, key, prepared),
				error -> failLoad(generation, key, error));
			LOGGER.debug("BeatBlock MusicPlayer: queued audio path={} root={} generation={}",
				path, projectRoot, generation);
			return true;
		}

		private void completeLoad(long generation, String requestKey, PreparedAudio audio) {
			synchronized (this) {
				if (!isCurrentRequest(generation, requestKey)) return;
				PendingLoad completed = pendingLoad;
				boolean shouldPlay = completed != null ? completed.playWhenReady() : playWhenReady;
				double seekSeconds = completed != null ? completed.seekSeconds() : pendingSeekSeconds;
				pendingLoad = null;
				playWhenReady = false;
			try {
				installPreparedAudio(audio);
			} catch (Throwable error) {
				lastLoadError = formatError("beatblock.audio.player.error.bind_failed", error.getMessage());
				failedRequestKey = requestKey;
				if (!hasPlaybackBackend()) playing = false;
				LOGGER.warn("BeatBlock MusicPlayer: failed to install prepared audio path={} reason={}",
					audio.path(), error.toString());
				return;
			}
			preparedAudio = audio;
			loadedAudioPath = audio.path().toAbsolutePath().normalize().toString();
			loadedRequestKey = requestKey;
			if (completed != null) {
				boundRequestRawPath = completed.rawPath();
				boundRequestProjectRoot = completed.containmentRoot();
			}
			durationSeconds = audio.durationSeconds();
			currentTimeSeconds = Math.max(0.0, Math.min(seekSeconds, durationSeconds));
			playing = false;
			lastLoadError = null;
			applyOutputGain();
			if (shouldPlay) play();
			LOGGER.info("BeatBlock MusicPlayer: async audio loaded path={} time={}s play={}",
				loadedAudioPath, String.format("%.3f", currentTimeSeconds), shouldPlay);
		}
	}

	private void bindRequestIdentity(@Nullable String rawPath, @Nullable Path projectRoot, PreparedAudio audio) {
		if (rawPath != null && !rawPath.isBlank()) {
			boundRequestRawPath = rawPath;
			boundRequestProjectRoot = projectRoot;
			loadedRequestKey = requestKey(rawPath, projectRoot);
		} else {
			boundRequestRawPath = audio.path().toString();
			boundRequestProjectRoot = null;
			loadedRequestKey = requestKey(boundRequestRawPath, null);
		}
	}

	private void failLoad(long generation, String requestKey, Throwable error) {
		synchronized (this) {
			if (!isCurrentRequest(generation, requestKey)) return;
			pendingLoad = null;
			playWhenReady = false;
			failedRequestKey = requestKey;
			if (!hasPlaybackBackend()) playing = false;
			lastLoadError = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
			LOGGER.warn("BeatBlock MusicPlayer: async audio preparation failed request={} reason={}",
				requestKey, error.toString());
		}
	}

	private boolean isCurrentRequest(long generation, String requestKey) {
		return pendingLoad != null && pendingLoad.generation() == generation
			&& pendingLoad.requestKey().equals(requestKey) && loadGeneration == generation;
	}

	private void cancelPendingLoad() {
		if (pendingLoad != null) {
			loadGeneration++;
			pendingLoad = null;
			playWhenReady = false;
		}
	}

	/** Pause/stop installed backends without cancelling the in-flight PendingLoad. */
	private void silenceActiveBackendsWithoutClearingPending() {
		if (audioClip != null) {
			audioClip.stop();
			currentTimeSeconds = clipPositionSeconds();
		} else if (streamBackend.isActive()) {
			streamBackend.setStreamRunning(false);
			streamBackend.stopPlayback(false);
			currentTimeSeconds = streamBackend.positionSeconds(currentTimeSeconds);
		} else if (openAlBackend.isActive()) {
			if (ensureOpenAlBackendReady()) {
				currentTimeSeconds = openAlBackend.positionSeconds(currentTimeSeconds);
				openAlBackend.pause(currentTimeSeconds);
			}
		}
	}

	private boolean hasPlaybackBackend() {
		return audioClip != null || streamBackend.isActive() || openAlBackend.isActive();
	}

	private static String requestKey(@Nullable String path, @Nullable Path root) {
		Path lexical = root != null
			? AudioPathPolicy.resolveEmbeddedLexical(path, root)
			: AudioPathPolicy.resolveImportLexical(path);
		return (root != null ? root.toAbsolutePath().normalize() : "<import>") + "|" + lexical;
	}

	/** Explicit unload used by decoded/non-file sources. */
	public synchronized void clearAudio() {
		cancelPendingLoad();
		closeAudioClip();
		preparedAudio = null;
		loadedAudioPath = null;
		loadedRequestKey = null;
		boundRequestRawPath = null;
		boundRequestProjectRoot = null;
		lastLoadError = null;
		playing = false;
		currentTimeSeconds = 0;
	}

	public synchronized @Nullable String getLoadedAudioPath() {
		return loadedAudioPath;
	}

	public synchronized @Nullable String getLastLoadError() {
		return lastLoadError;
	}

		public synchronized void tick(double deltaSeconds) {
			if (audioClip != null || streamBackend.isActive() || openAlBackend.isActive()) {
				syncClipState();
				// Never clobber a pending replacement request's frozen seek with old backend time.
				return;
			}
			if (pendingLoad != null) {
				// Replacement in flight: do not advance or overwrite frozen seek from a missing backend.
				return;
			}
			if (!playing || !Double.isFinite(deltaSeconds)) return;
			currentTimeSeconds = Math.max(0, currentTimeSeconds + deltaSeconds * playbackSpeed);
			if (durationSeconds > 0 && currentTimeSeconds >= durationSeconds) {
				currentTimeSeconds = durationSeconds;
				playing = false;
			}
		}

	private void installPreparedAudio(PreparedAudio audio) throws Exception {
		if (preparedAudioInstaller != null) {
			preparedAudioInstaller.install(audio);
		} else {
			openPcmAsPlaybackBackend(audio.pcmForPlayback(), audio.format());
		}
	}

	private void syncClipState() {
		if (audioClip != null) {
			currentTimeSeconds = clipPositionSeconds();
			if (playing && !audioClip.isRunning()) {
				if (durationSeconds > 0 && currentTimeSeconds >= durationSeconds - 0.001) {
					currentTimeSeconds = durationSeconds;
				}
				playing = false;
			}
			return;
		}
		if (streamBackend.isActive()) {
			currentTimeSeconds = streamBackend.positionSeconds(currentTimeSeconds);
			if (playing && !streamBackend.isThreadAlive()) {
				if (durationSeconds > 0 && currentTimeSeconds >= durationSeconds - 0.001) {
					currentTimeSeconds = durationSeconds;
				}
				playing = false;
			}
			return;
		}
		if (openAlBackend.isActive()) {
			if (!ensureOpenAlBackendReady()) {
				playing = false;
				return;
			}
			openAlBackend.poll(playing);
			currentTimeSeconds = openAlBackend.positionSeconds(currentTimeSeconds);
			if (playing && openAlBackend.syncPlayingState(true, durationSeconds)) {
				currentTimeSeconds = durationSeconds;
				playing = false;
			}
		}
	}

	private void applyOutputGain() {
		if (audioClip != null && audioClip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
			float gain = muted ? 0.0f : 1.0f;
			try {
				FloatControl control = (FloatControl) audioClip.getControl(FloatControl.Type.MASTER_GAIN);
				if (gain <= 0.0001f) {
					control.setValue(control.getMinimum());
				} else {
					float db = (float) (20.0 * Math.log10(gain));
					db = Math.max(control.getMinimum(), Math.min(control.getMaximum(), db));
					control.setValue(db);
				}
			} catch (IllegalArgumentException e) {
				LOGGER.debug("Unable to set MASTER_GAIN to {} dB", gain, e);
			}
		}
		streamBackend.applyGain(muted);
		if (openAlBackend.isActive()) {
			if (!ensureOpenAlBackendReady()) {
				return;
			}
			openAlBackend.applyGain(muted);
		}
	}

	private double clipPositionSeconds() {
		if (audioClip == null) return currentTimeSeconds;
		return audioClip.getMicrosecondPosition() / 1_000_000.0;
	}

	private void closeAudioClip() {
		streamBackend.close(false);
		openAlBackend.close();
		if (audioClip == null) return;
		try {
			audioClip.stop();
			audioClip.close();
		} finally {
			audioClip = null;
		}
	}

	private synchronized boolean ensureOpenAlBackendReady() {
		if (recoveringOpenAl) {
			return false;
		}
		if (loadedAudioPath == null) {
			lastLoadError = BBTexts.get("beatblock.audio.player.error.no_audio_loaded");
			return false;
		}
		StringBuilder error = new StringBuilder();
		boolean ready = openAlBackend.ensureReady(loadedAudioPath, error);
		if (!error.isEmpty()) {
			lastLoadError = error.toString();
		}
		return ready;
	}

	private synchronized boolean recoverOpenAlBackend() {
		PreparedAudio audio = preparedAudio;
		if (audio == null) {
			openAlBackend.close();
			lastLoadError = BBTexts.get("beatblock.audio.player.error.openal_recover_no_pcm");
			return false;
		}
		recoveringOpenAl = true;
		boolean resumePlaying = playing;
		double resumeTime = currentTimeSeconds;
		try {
			LOGGER.warn("BeatBlock MusicPlayer: OpenAL handles became invalid, rebuilding from prepared PCM path={} time={}s",
				audio.path(), String.format("%.3f", resumeTime));
			installPreparedAudio(audio);
			durationSeconds = audio.durationSeconds();
			currentTimeSeconds = Math.max(0.0, Math.min(resumeTime, durationSeconds));
			playing = false;
			if (resumePlaying) play();
			LOGGER.info("BeatBlock MusicPlayer: OpenAL backend rebuilt successfully path={}", audio.path());
			return true;
		} catch (Throwable error) {
			lastLoadError = formatError("beatblock.audio.player.error.openal_rebuild_failed", error.getMessage());
			playing = false;
			LOGGER.warn("BeatBlock MusicPlayer: OpenAL backend rebuild failed path={} reason={}",
				audio.path(), error.toString());
			return false;
		} finally {
			recoveringOpenAl = false;
		}
	}

	private void openPcmAsPlaybackBackend(byte[] pcmBytes, AudioFormat pcmFmt) throws LineUnavailableException, IOException {
		if (pcmBytes == null || pcmBytes.length == 0) {
			throw new IOException("PCM 数据为空");
		}
		long frameLength = pcmBytes.length / Math.max(1, pcmFmt.getFrameSize());

		if (PcmSpeedResampler.isUnitySpeed(playbackSpeed)) {
			try (AudioInputStream pcmStream = new AudioInputStream(new ByteArrayInputStream(pcmBytes), pcmFmt, frameLength)) {
				Clip candidate = null;
				try {
					candidate = JavaSoundMixerSupport.acquireClipFromAnyMixer(pcmFmt);
					candidate.open(pcmStream);
				} catch (Throwable error) {
					if (candidate != null) {
						try { candidate.close(); } catch (Throwable ignored) {}
					}
					LOGGER.warn("BeatBlock MusicPlayer: Clip backend failed ({}), trying SourceDataLine", error.getMessage());
				}
				if (candidate != null) {
					closeAudioClip();
					audioClip = candidate;
					LOGGER.info("BeatBlock MusicPlayer: using Clip backend for {}Hz/{}ch",
						(int) pcmFmt.getSampleRate(), pcmFmt.getChannels());
					return;
				}
			}
		}

		SourceDataLine probe = JavaSoundMixerSupport.openSourceDataLineFromAnyMixer(pcmFmt);
		if (probe != null) {
			probe.close();
			StreamMusicBackend candidate = new StreamMusicBackend();
			candidate.setPlaybackSpeed(playbackSpeed);
			candidate.load(pcmBytes, pcmFmt);
			closeAudioClip();
			streamBackend = candidate;
			LOGGER.info("BeatBlock MusicPlayer: using SourceDataLine stream backend for {}Hz/{}ch speed={}x",
				(int) pcmFmt.getSampleRate(), pcmFmt.getChannels(), String.format("%.2f", playbackSpeed));
			return;
		}

		LOGGER.info("BeatBlock MusicPlayer: JavaSound unavailable (0 mixers), using OpenAL backend");
		OpenAlMusicBackend candidate = new OpenAlMusicBackend(LOGGER, this::recoverOpenAlBackend);
		candidate.setPlaybackSpeed(playbackSpeed);
		candidate.open(pcmBytes, pcmFmt);
		closeAudioClip();
		openAlBackend = candidate;
	}

	private boolean startStreamPlayback() {
		if (loadedAudioPath == null) {
			lastLoadError = BBTexts.get("beatblock.audio.player.error.no_audio_loaded");
			return false;
		}
		StringBuilder error = new StringBuilder();
		boolean started = streamBackend.startPlayback(LOGGER, loadedAudioPath, error);
		if (!started && !error.isEmpty()) {
			lastLoadError = error.toString();
		}
		return started;
	}

	private static String formatError(String key, @Nullable String detail) {
		String prefix = BBTexts.get(key);
		return detail == null || detail.isBlank() ? prefix : prefix + ": " + detail;
	}
}
