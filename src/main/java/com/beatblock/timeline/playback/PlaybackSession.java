package com.beatblock.timeline.playback;

import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.MusicPlayer;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.IAudioPlayer;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.util.TimeUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

/**
 * 播放会话：时间轴时钟与音频源的<strong>唯一协调门面</strong>。
 * <p>
 * 规则：
 * <ul>
 *   <li>{@link #isPlaying()} 以活跃音频源为准；无音频时回退 {@link TimelineClock}</li>
 *   <li>{@link #currentTimeSeconds()} 播放中优先跟音频；暂停/scrub 时以时钟为准</li>
 *   <li>{@link #seek(double)} 同时更新时钟与音频（含分段音频路径）</li>
 *   <li>{@link #syncFromAudio()} 每帧在 UI 中把音频进度拉回时钟，并处理循环区</li>
 * </ul>
 * {@link TimelineClock} 仍作本地缓存（标尺/面板读时间），但不应再被业务代码单独 play/pause。
 */
public final class PlaybackSession {

	private static final Logger LOGGER = LoggerFactory.getLogger(PlaybackSession.class);

	/** 驱动 ClientDriver 舞台回放（可空）。 */
	public interface DriveControl {
		boolean isDriving();
		void startDriving();
		void stopDriving();
	}

	private final TimelineClock clock;
	private final Timeline timeline;
	private final TimelineToolbarState toolbarState;
	private final @Nullable MusicPlayer musicPlayer;
	private final @Nullable IAudioPlayer boundAudioPlayer;
	private Supplier<@Nullable IAudioPlayer> activeAudioSupplier;
	private DriveControl driveControl = new DriveControl() {
		@Override public boolean isDriving() { return false; }
		@Override public void startDriving() {}
		@Override public void stopDriving() {}
	};
	/**
	 * Loop wrap 或显式 seek 时置位：ClientDriver 应走 {@code RECONSTRUCT_STATE}，
	 * 避免前向跳转把跨越过的瞬态事件当作正常播放重新触发。
	 */
	private boolean pendingWorldReconstruct;
	private @Nullable WorldReconstructReason pendingWorldReconstructReason;
	private @Nullable String failedAudioRequest;
	/** Tick jitter tolerance only — never gates explicit Seek / Loop reconstruct. */
	private static final double TICK_STABILITY_EPSILON = 1e-4;
	private PlaybackPhase phase = PlaybackPhase.STOPPED;
	/** When true, formal snapshot is bound (empty schedule ≠ unbound preview). */
	private boolean formalBound;
	private @Nullable List<CompiledAudioClip> formalAudioSchedule;
	private double formalDurationSeconds = -1.0;
	private boolean userWantsPlaying;
	private @Nullable String desiredClipId;
	private @Nullable String desiredPath;
	private @Nullable Path desiredContainmentRoot;
	private boolean desiredExplicitImport;
	private double desiredSourceTime;
	private long audioDesireGeneration;

	public PlaybackSession(
		@NonNull TimelineClock clock,
		@NonNull Timeline timeline,
		@NonNull TimelineToolbarState toolbarState,
		@Nullable MusicPlayer musicPlayer,
		@Nullable IAudioPlayer boundAudioPlayer
	) {
		this.clock = clock;
		this.timeline = timeline;
		this.toolbarState = toolbarState;
		this.musicPlayer = musicPlayer;
		this.boundAudioPlayer = boundAudioPlayer;
		this.activeAudioSupplier = () -> boundAudioPlayer;
	}

	/** 分轨模式下切换活跃音频源（StemMixer / MusicPlayer）。 */
	public void setActiveAudioSupplier(@Nullable Supplier<@Nullable IAudioPlayer> supplier) {
		this.activeAudioSupplier = supplier != null ? supplier : () -> boundAudioPlayer;
	}

	public void setDriveControl(@Nullable DriveControl driveControl) {
		this.driveControl = driveControl != null ? driveControl : new DriveControl() {
			@Override public boolean isDriving() { return false; }
			@Override public void startDriving() {}
			@Override public void stopDriving() {}
		};
	}

	public @NonNull TimelineClock clock() {
		return clock;
	}

	public @Nullable IAudioPlayer activeAudio() {
		IAudioPlayer active = activeAudioSupplier.get();
		if (active != null) return active;
		return boundAudioPlayer;
	}

	public PlaybackPhase phase() {
		return phase;
	}

	/**
	 * Bind a full formal compiled program. {@code null} unbinds (editor preview may use live Timeline).
	 * Bound empty audio schedule stays bound — never falls back to live metadata.
	 */
	public void bindFormalProgram(@Nullable CompiledTimelineSnapshot snapshot) {
		if (snapshot == null) {
			clearFormalProgram();
			return;
		}
		formalBound = true;
		formalDurationSeconds = Math.max(0.0, snapshot.durationSeconds());
		if (formalDurationSeconds > 0) {
			clock.setDurationSeconds(formalDurationSeconds);
		}
		List<CompiledAudioClip> clips = snapshot.audio() != null ? snapshot.audio().clips() : List.of();
		formalAudioSchedule = List.copyOf(clips);
	}

	/**
	 * Bind formal audio schedule only. Empty list is a bound empty schedule (not unbound).
	 * Prefer {@link #bindFormalProgram} for production formal driving.
	 */
	public void bindFormalAudioSchedule(@Nullable List<CompiledAudioClip> clips) {
		formalBound = true;
		formalAudioSchedule = clips != null ? List.copyOf(clips) : List.of();
	}

	public void clearFormalAudioSchedule() {
		clearFormalProgram();
	}

	public void clearFormalProgram() {
		formalBound = false;
		formalAudioSchedule = null;
		formalDurationSeconds = -1.0;
	}

	public boolean isFormalBound() {
		return formalBound;
	}

	public boolean userWantsPlaying() {
		return userWantsPlaying;
	}

	/**
	 * Playing when the session intends performance progress: audio device OR silent timeline clock.
	 */
	public boolean isPlaying() {
		if (phase == PlaybackPhase.STOPPED || phase == PlaybackPhase.FAILED) {
			return false;
		}
		if (phase == PlaybackPhase.PLAYING_SILENT || phase == PlaybackPhase.PLAYING_AUDIO) {
			return userWantsPlaying || clock.isPlaying();
		}
		IAudioPlayer audio = activeAudio();
		if (audio != null && audio.isPlaying()) {
			return true;
		}
		return clock.isPlaying();
	}

	/**
	 * 当前时间（秒）。
	 * 音频正在播放时跟音频；否则跟时钟（scrub / 暂停后的权威位置）。
	 */
	public double currentTimeSeconds() {
		IAudioPlayer audio = activeAudio();
		if (audio != null && audio.isPlaying() && !isSegmentedMusicPath()) {
			return clampTime(audio.getCurrentTimeSeconds());
		}
		return clampTime(clock.getCurrentTimeSeconds());
	}

	public double durationSeconds() {
		if (formalBound && formalDurationSeconds >= 0.0) {
			return formalDurationSeconds > 0 ? formalDurationSeconds : Math.max(clock.getDurationSeconds(), 0.0);
		}
		double d = timeline.getDurationSeconds();
		if (d > 0) return d;
		if (musicPlayer != null && musicPlayer.getDurationSeconds() > 0) {
			return musicPlayer.getDurationSeconds();
		}
		double cd = clock.getDurationSeconds();
		return cd > 0 ? cd : 60.0;
	}

	/**
	 * Production clock drive from {@code BeatBlockClientDriver}. UI must not be required to advance time.
	 */
	public void tick(double deltaSeconds) {
		if (!Double.isFinite(deltaSeconds) || deltaSeconds < 0) return;
		if (!userWantsPlaying) return;
		if (phase == PlaybackPhase.STOPPED
			|| phase == PlaybackPhase.FAILED
			|| phase == PlaybackPhase.PAUSED
			|| phase == PlaybackPhase.RECONSTRUCTING) {
			return;
		}
		if (phase == PlaybackPhase.PREPARING) {
			if (musicPlayer != null && musicPlayer.isLoading()) {
				return;
			}
			leavePreparingIntoPlayback();
			return;
		}
			if (phase == PlaybackPhase.PLAYING_SILENT) {
				boolean loop = toolbarState != null && toolbarState.isLoop();
				double now = clock.getCurrentTimeSeconds();
				double step = deltaSeconds * Math.max(0.1, clock.getPlaybackSpeed());
				Double nextStart = nextVoicedStartAfter(now);
				if (nextStart != null && nextStart > now && nextStart <= now + step + TICK_STABILITY_EPSILON) {
					clock.setCurrentTimeSeconds(nextStart);
					if (applyToolbarLoopAt(nextStart)) {
						return;
					}
					if (!isFailedVoicedAt(nextStart)) {
						enterVoicedAt(nextStart);
					}
					return;
				}
				clock.update(deltaSeconds, false);
				double t = clock.getCurrentTimeSeconds();
				if (applyToolbarLoopAt(t)) {
					return;
				}
				if (!clock.isPlaying()) {
					userWantsPlaying = false;
					phase = PlaybackPhase.PAUSED;
					return;
				}
				if (resolveVoicedAt(t) != null && !isFailedVoicedAt(t)) {
					enterVoicedAt(t);
				} else if (loop) {
					// loop handled above
				}
				return;
			}
		if (phase == PlaybackPhase.PLAYING_AUDIO) {
			syncFromAudio(activeAudio());
		}
	}

	/** Explicit user/API Seek — always requests world reconstruct as {@link WorldReconstructReason#SEEK}. */
	public void seek(double timeSeconds) {
		seek(timeSeconds, WorldReconstructReason.SEEK);
	}

	/** Loop wrap Seek — reconstruct reason {@link WorldReconstructReason#LOOP} (BB-338). */
	public void seekForLoop(double timeSeconds) {
		seek(timeSeconds, WorldReconstructReason.LOOP);
	}

	private void seek(double timeSeconds, WorldReconstructReason reason) {
		failedAudioRequest = null;
		double t = clampTime(timeSeconds);
		// Freeze transport; stay RECONSTRUCTING until completeTransportAfterReconstruct (BB-143).
		pauseRealAudioOutput();
		clock.seek(t);
		requestWorldReconstruct(reason);
		// Update desire / playhead mapping without starting the device.
		alignAudioQuiet(t);
		notifyCameraTick();
	}

	/** Align audio mapping/desire without calling {@code play()} on the device. */
	private void alignAudioQuiet(double t) {
		IAudioPlayer audio = activeAudio();
		if (audio == null) return;
		boolean wasWants = userWantsPlaying;
		userWantsPlaying = false;
		try {
			applyAudioSeek(audio, t);
		} finally {
			userWantsPlaying = wasWants;
		}
		if (musicPlayer != null && audio != musicPlayer) {
			musicPlayer.setCurrentTimeSeconds(t);
		}
	}

	/**
	 * Internal playhead sync (hot-reload / reconstruct complete) — does not latch reconstruct.
	 */
	public void syncPlayhead(double timeSeconds) {
		failedAudioRequest = null;
		double t = clampTime(timeSeconds);
		clock.seek(t);
		alignAudioAt(t);
		resolvePhaseAfterSeek(t);
		notifyCameraTick();
	}

	/** Stop/reset without reloading audio or requesting reconstruct. */
	public void resetPlayhead(double timeSeconds) {
		double t = clampTime(timeSeconds);
		clock.seek(t);
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.setCurrentTimeSeconds(t);
		}
		desiredClipId = null;
		desiredPath = null;
		notifyCameraTick();
	}

	/**
	 * After restore CONFIRMED + reconstruct settle: align audio then honor latest play intent.
	 * Must not call {@link DriveControl#startDriving()} (BB-149).
	 */
	public void completeTransportAfterReconstruct(double targetTime) {
		resumeTransportAfterReconstruct(targetTime);
	}

	/** Internal transport resume after reconstruct — never re-enters Driver start. */
	public void resumeTransportAfterReconstruct(double targetTime) {
		syncPlayhead(targetTime);
		if (userWantsPlaying) {
			enterPlaybackWithoutStartingDriver();
		} else {
			clock.pause();
			phase = PlaybackPhase.PAUSED;
			IAudioPlayer audio = activeAudio();
			if (audio != null) {
				audio.pause();
			}
			if (musicPlayer != null) {
				musicPlayer.pause();
			}
		}
	}

	/** Like {@link #play()} audio/phase path but skips {@link DriveControl#startDriving()}. */
	private void enterPlaybackWithoutStartingDriver() {
		failedAudioRequest = null;
		userWantsPlaying = true;
		phase = PlaybackPhase.PREPARING;
		ensureMusicBound();
		pauseFullMixIfStem();
		IAudioPlayer audio = activeAudio();
		CompiledAudioClip voiced = resolveActiveCompiledClip(clock.getCurrentTimeSeconds());
		Clip live = voiced == null ? resolveActiveLiveClip(clock.getCurrentTimeSeconds()) : null;
		boolean silentGap = hasSegmentedClipAudio() && voiced == null && live == null;
		if (silentGap) {
			if (audio != null) {
				audio.pause();
			}
			phase = PlaybackPhase.PLAYING_SILENT;
		} else {
			if (audio != null) {
				audio.setPlaybackSpeed(clock.getPlaybackSpeed());
				audio.play();
			}
			boolean waitingOnLoad = musicPlayer != null
				&& musicPlayer.isLoading()
				&& (voiced != null || live != null);
			if (waitingOnLoad) {
				phase = PlaybackPhase.PREPARING;
			} else {
				phase = (voiced != null || live != null || audio != null)
					? PlaybackPhase.PLAYING_AUDIO
					: PlaybackPhase.PLAYING_SILENT;
			}
		}
		clock.play();
	}

	private void alignAudioAt(double t) {
		IAudioPlayer audio = activeAudio();
		if (audio == null) return;
		applyAudioSeek(audio, t);
		if (musicPlayer != null && audio != musicPlayer) {
			musicPlayer.setCurrentTimeSeconds(t);
		}
	}

	private void resolvePhaseAfterSeek(double t) {
		if (userWantsPlaying) {
			phase = resolveVoicedAt(t) != null
				? PlaybackPhase.PLAYING_AUDIO
				: PlaybackPhase.PLAYING_SILENT;
			if (phase == PlaybackPhase.PLAYING_SILENT && !clock.isPlaying()) {
				clock.play();
			}
		} else {
			phase = PlaybackPhase.PAUSED;
		}
	}

	private @Nullable Object resolveVoicedAt(double t) {
		CompiledAudioClip frozen = resolveActiveCompiledClip(t);
		if (frozen != null) return frozen;
		return resolveActiveLiveClip(t);
	}

	/** True when the voiced clip at {@code t} already failed audio preparation this desire. */
	private boolean isFailedVoicedAt(double t) {
		if (musicPlayer == null) return false;
		CompiledAudioClip frozen = resolveActiveCompiledClip(t);
		if (frozen != null) {
			String key = audioRequestKey(frozen.path(), frozen.containmentRootPath());
			return key.equals(failedAudioRequest)
				|| musicPlayer.hasFailedRequest(frozen.path(), frozen.containmentRootPath());
		}
		Clip live = resolveActiveLiveClip(t);
		if (live == null) return false;
		Object pathObj = timeline.getMetadata("clipAudioPath_" + live.getId());
		if (pathObj == null || pathObj.toString().isBlank()) return false;
		String path = pathObj.toString();
		Path root = desiredContainmentRoot;
		String key = audioRequestKey(path, root);
		return key.equals(failedAudioRequest) || musicPlayer.hasFailedRequest(path, root);
	}

	private void enterVoicedAt(double t) {
		phase = PlaybackPhase.PLAYING_AUDIO;
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			applyAudioSeek(audio, t);
			if (userWantsPlaying) {
				audio.setPlaybackSpeed(clock.getPlaybackSpeed());
				audio.play();
			}
		}
	}

	/** Loop wrap 或显式 seek 后，下一帧正式播放应重建舞台世界态。 */
	public void requestWorldReconstruct() {
		requestWorldReconstruct(WorldReconstructReason.SEEK);
	}

	public void requestWorldReconstruct(@Nullable WorldReconstructReason reason) {
		pendingWorldReconstruct = true;
		pendingWorldReconstructReason = reason != null ? reason : WorldReconstructReason.SEEK;
	}

	/** @return 是否有待处理的世界态重建请求（读取即清除） */
	public boolean consumePendingWorldReconstruct() {
		return consumePendingWorldReconstructReason() != null;
	}

	/**
	 * Consume pending reconstruct and return its reason (BB-337/338).
	 * {@code null} when none pending.
	 */
	public @Nullable WorldReconstructReason consumePendingWorldReconstructReason() {
		if (!pendingWorldReconstruct) {
			return null;
		}
		pendingWorldReconstruct = false;
		WorldReconstructReason reason = pendingWorldReconstructReason;
		pendingWorldReconstructReason = null;
		return reason != null ? reason : WorldReconstructReason.SEEK;
	}

	public boolean hasPendingWorldReconstruct() {
		return pendingWorldReconstruct;
	}

	public void play() {
		failedAudioRequest = null;
		userWantsPlaying = true;
		if (phase == PlaybackPhase.RECONSTRUCTING) {
			// Intent only until finishFormalReconstruct completes (BB-143).
			if (!driveControl.isDriving()) {
				driveControl.startDriving();
			}
			return;
		}
		phase = PlaybackPhase.PREPARING;
		ensureMusicBound();
		pauseFullMixIfStem();
		IAudioPlayer audio = activeAudio();
		CompiledAudioClip voiced = resolveActiveCompiledClip(clock.getCurrentTimeSeconds());
		Clip live = voiced == null ? resolveActiveLiveClip(clock.getCurrentTimeSeconds()) : null;
		boolean silentGap = hasSegmentedClipAudio() && voiced == null && live == null;
		if (silentGap) {
			// Segmented schedule with no active clip: keep clock, leave device quiet.
			if (audio != null && audio.isPlaying()) {
				audio.pause();
			}
			phase = PlaybackPhase.PLAYING_SILENT;
		} else {
			if (audio != null) {
				audio.setPlaybackSpeed(clock.getPlaybackSpeed());
				audio.play();
			}
			boolean waitingOnLoad = musicPlayer != null
				&& musicPlayer.isLoading()
				&& (voiced != null || live != null);
			if (waitingOnLoad) {
				phase = PlaybackPhase.PREPARING;
			} else {
				phase = (voiced != null || live != null || audio != null)
					? PlaybackPhase.PLAYING_AUDIO
					: PlaybackPhase.PLAYING_SILENT;
			}
		}
		clock.play();
		if (!driveControl.isDriving()) {
			driveControl.startDriving();
		}
	}

		private void leavePreparingIntoPlayback() {
			double t = clock.getCurrentTimeSeconds();
			String failPath = desiredPath;
			Path failRoot = desiredContainmentRoot;
			if (failPath == null) {
				CompiledAudioClip active = resolveActiveCompiledClip(t);
				if (active != null) {
					failPath = active.path();
					failRoot = active.containmentRootPath();
				}
			}
			if (musicPlayer != null && failPath != null
				&& musicPlayer.hasFailedRequest(failPath, failRoot)) {
				// BB-145: failed preparation must not spin PREPARING forever.
				failedAudioRequest = audioRequestKey(failPath, failRoot);
				phase = PlaybackPhase.PLAYING_SILENT;
				if (!clock.isPlaying()) clock.play();
				return;
			}
			if (musicPlayer != null && desiredPath != null
				&& !musicPlayer.isAudioReadyOrPending(desiredPath, desiredContainmentRoot)
				&& musicPlayer.isLoading()) {
				return;
			}
			Object voiced = resolveVoicedAt(t);
			if (voiced != null) {
				CompiledAudioClip frozen = voiced instanceof CompiledAudioClip c ? c : null;
				if (frozen != null && musicPlayer != null
					&& musicPlayer.hasFailedRequest(frozen.path(), frozen.containmentRootPath())) {
					failedAudioRequest = audioRequestKey(frozen.path(), frozen.containmentRootPath());
					phase = PlaybackPhase.PLAYING_SILENT;
					if (!clock.isPlaying()) clock.play();
					return;
				}
				enterVoicedAt(t);
				return;
			}
		if (hasSegmentedClipAudio()) {
			phase = PlaybackPhase.PLAYING_SILENT;
			if (!clock.isPlaying()) clock.play();
			return;
		}
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			phase = PlaybackPhase.PLAYING_AUDIO;
			if (!clock.isPlaying()) clock.play();
			syncFromAudio(audio);
		} else {
			phase = PlaybackPhase.PLAYING_SILENT;
			if (!clock.isPlaying()) clock.play();
		}
	}

	private @Nullable Double nextVoicedStartAfter(double timeSeconds) {
		if (formalBound && formalAudioSchedule != null) {
			Double best = null;
			for (CompiledAudioClip clip : formalAudioSchedule) {
				if (clip == null) continue;
				double start = clip.timelineStartSeconds();
				if (start > timeSeconds + TICK_STABILITY_EPSILON) {
					if (best == null || start < best) best = start;
				}
			}
			return best;
		}
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return null;
		Double best = null;
		for (Clip clip : audioTrack.getClips()) {
			if (clip == null) continue;
			Object pathObj = timeline.getMetadata("clipAudioPath_" + clip.getId());
			if (pathObj == null || pathObj.toString().isBlank()) continue;
			double start = clip.getStartTimeSeconds();
			if (start > timeSeconds + TICK_STABILITY_EPSILON) {
				if (best == null || start < best) best = start;
			}
		}
		return best;
	}

	public void pause() {
		userWantsPlaying = false;
		// BB-153: clear playWhenReady even when device is already silent.
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.pause();
		}
		pauseFullMixIfStem();
		if (musicPlayer != null) {
			musicPlayer.pause();
		}
		if (phase == PlaybackPhase.RECONSTRUCTING) {
			// Intent only; stay frozen until reconstruct completion (BB-143).
			clock.pause();
			return;
		}
		clock.pause();
		phase = PlaybackPhase.PAUSED;
	}

	/** Pause real device output + logic clock during world restore without clearing user intent. */
	public void pauseRealAudioOutput() {
		if (phase != PlaybackPhase.FAILED) {
			phase = PlaybackPhase.RECONSTRUCTING;
		}
		clock.pause();
		// BB-153: always clear async autoplay intent, not only when isPlaying().
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.pause();
		}
		pauseFullMixIfStem();
		if (musicPlayer != null) {
			musicPlayer.pause();
		}
	}

	public void markRestoreFailed() {
		userWantsPlaying = false;
		pauseRealAudioOutput();
		clock.pause();
		phase = PlaybackPhase.FAILED;
	}

	public void stop() {
		userWantsPlaying = false;
		desiredClipId = null;
		desiredPath = null;
		desiredContainmentRoot = null;
		audioDesireGeneration++;
		pendingWorldReconstruct = false;
		pendingWorldReconstructReason = null;
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.stop();
		}
		// BB-153: clear pending autoplay even when stem/full-mix was already silent.
		if (musicPlayer != null) {
			musicPlayer.pause();
		}
		clock.pause();
		driveControl.stopDriving();
		resetPlayhead(0);
		phase = PlaybackPhase.STOPPED;
	}

	public double getPlaybackSpeed() {
		IAudioPlayer active = activeAudio();
		if (active != null && active != musicPlayer) {
			return active.getPlaybackSpeed();
		}
		if (musicPlayer != null) {
			return musicPlayer.getPlaybackSpeed();
		}
		return clock.getPlaybackSpeed();
	}

	public void setPlaybackSpeed(double speed) {
		clock.setPlaybackSpeed(speed);
		if (musicPlayer != null) {
			musicPlayer.setPlaybackSpeed(speed);
		}
		IAudioPlayer active = activeAudio();
		if (active != null && active != musicPlayer) {
			active.setPlaybackSpeed(speed);
		}
	}

	/**
	 * 每帧调用：音频播放中把进度写入时钟，并处理循环区。
	 *
	 * @param preferredAudio 面板传入的活跃播放器（可与 supplier 一致）；null 则用 supplier
	 */
	public void syncFromAudio(@Nullable IAudioPlayer preferredAudio) {
		if (phase == PlaybackPhase.FAILED
			|| phase == PlaybackPhase.STOPPED
			|| phase == PlaybackPhase.RECONSTRUCTING
			|| phase == PlaybackPhase.PREPARING) {
			return;
		}
		IAudioPlayer playback = preferredAudio != null ? preferredAudio : activeAudio();
		if (userWantsPlaying && playback == musicPlayer && syncSegmentedMusicPlayback()) {
			return;
		}
		if (playback == null || !playback.isPlaying()) {
			// Silent performance keeps the clock running; only align pause when user paused.
			if (!userWantsPlaying && !playbackPlaying(playback) && clock.isPlaying() && playback != null) {
				clock.pause();
			}
			if (userWantsPlaying && clock.isPlaying()) {
				phase = PlaybackPhase.PLAYING_SILENT;
			}
			return;
		}
		if (!userWantsPlaying) {
			return;
		}
		if (!clock.isPlaying()) {
			clock.play();
		}

		double t = playback.getCurrentTimeSeconds();
		if (applyToolbarLoopIfNeeded(playback, t)) {
			return;
		}
		clock.setCurrentTimeSeconds(t);
		phase = PlaybackPhase.PLAYING_AUDIO;
	}

		private boolean applyToolbarLoopIfNeeded(IAudioPlayer playback, double globalTime) {
			if (!shouldLoopWrap(globalTime)) {
				return false;
			}
			double loopIn = Math.max(0, toolbarState.getLoopInSeconds());
			// BB-154: voiced Loop shares the same Seek / RECONSTRUCTING transaction as silent Loop.
			seekForLoop(loopIn);
			return true;
		}

	private boolean applyToolbarLoopAt(double globalTime) {
		if (!shouldLoopWrap(globalTime)) {
			return false;
		}
		double loopIn = Math.max(0, toolbarState.getLoopInSeconds());
		// Loop uses the same reconstruct transaction as Seek (BB-142/143) with LOOP reason (BB-338).
		seekForLoop(loopIn);
		return true;
	}

	private boolean shouldLoopWrap(double globalTime) {
		if (toolbarState == null || !toolbarState.isLoop()) {
			return false;
		}
		double duration = durationSeconds();
		double loopIn = Math.max(0, toolbarState.getLoopInSeconds());
		double loopOut = toolbarState.hasLoopRange() ? toolbarState.getLoopOutSeconds() : duration;
		if (loopOut <= loopIn) loopOut = duration;
		if (loopOut <= 0 || (globalTime >= loopIn && globalTime < loopOut)) {
			return false;
		}
		return true;
	}

	// ── internal ─────────────────────────────────────────────────────

	private boolean playbackPlaying(@Nullable IAudioPlayer playback) {
		return playback != null && playback.isPlaying();
	}

	private double clampTime(double t) {
		double dur = durationSeconds();
		if (dur <= 0) return Math.max(0, t);
		return Math.max(0, Math.min(t, dur));
	}

	private boolean isStemMode() {
		IAudioPlayer active = activeAudio();
		return active != null && musicPlayer != null && active != musicPlayer;
	}

	private void pauseFullMixIfStem() {
		if (!isStemMode() || musicPlayer == null) return;
		if (musicPlayer.isPlaying()) {
			musicPlayer.pause();
		}
	}

	private boolean isSegmentedMusicPath() {
		if (musicPlayer == null) return false;
		IAudioPlayer active = activeAudio();
		if (active != musicPlayer) return false;
		return hasSegmentedClipAudio();
	}

	private void applyAudioSeek(IAudioPlayer audio, double timelineTime) {
		if (musicPlayer == null || audio != musicPlayer || !hasSegmentedClipAudio()) {
			audio.setCurrentTimeSeconds(timelineTime);
			return;
		}

		CompiledAudioClip frozen = resolveActiveCompiledClip(timelineTime);
		if (frozen != null) {
			boolean allowDevicePlay = phase != PlaybackPhase.RECONSTRUCTING
				&& (audio.isPlaying() || userWantsPlaying);
			if (!requestFrozenMusic(frozen)) return;
			double localTime = frozen.sourceStartSeconds()
				+ Math.max(0, timelineTime - frozen.timelineStartSeconds());
			localTime = Math.min(localTime, frozen.sourceEndSeconds());
			desiredSourceTime = localTime;
			audio.setCurrentTimeSeconds(localTime);
			if (allowDevicePlay && userWantsPlaying) audio.play();
			desiredClipId = frozen.clipId();
			timeline.setMetadata("activeAudioClipId", frozen.clipId());
			return;
		}
		if (formalBound) {
			timeline.setMetadata("activeAudioClipId", null);
			desiredClipId = null;
			if (audio.isPlaying()) audio.pause();
			return;
		}

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) {
			audio.setCurrentTimeSeconds(timelineTime);
			return;
		}

		Clip targetClip = resolveActiveAudioClip(audioTrack, timelineTime);
		if (targetClip == null) {
			timeline.setMetadata("activeAudioClipId", null);
			desiredClipId = null;
			if (audio.isPlaying()) {
				audio.pause();
			}
			// Silent gap: keep clock running when user wants performance (BB-130).
			return;
		}

		Object pathObj = timeline.getMetadata("clipAudioPath_" + targetClip.getId());
		if (pathObj != null) {
			String path = pathObj.toString();
			boolean explicitImport = isExplicitClipImport(targetClip.getId());
			boolean allowDevicePlay = phase != PlaybackPhase.RECONSTRUCTING
				&& (audio.isPlaying() || userWantsPlaying);
			if (!requestMusic(path, explicitImport)) return;
			double sourceStart = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.getSourceStartSeconds(timeline, targetClip.getId());
			double localTime = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.timelineToSourceSeconds(targetClip, timelineTime, sourceStart);
			desiredSourceTime = localTime;
			audio.setCurrentTimeSeconds(localTime);
			if (allowDevicePlay && userWantsPlaying) audio.play();
			desiredClipId = targetClip.getId();
			timeline.setMetadata("activeAudioClipId", targetClip.getId());
			return;
		}
		audio.setCurrentTimeSeconds(timelineTime);
	}

	private boolean syncSegmentedMusicPlayback() {
		if (musicPlayer == null) return false;
		IAudioPlayer active = activeAudio();
		if (active != musicPlayer) return false;
		if (!hasSegmentedClipAudio()) return false;

		double clockTime = clock.getCurrentTimeSeconds();
		CompiledAudioClip frozen = resolveActiveCompiledClip(clockTime);
		if (formalBound) {
			if (frozen == null) {
				if (musicPlayer.isPlaying()) {
					musicPlayer.pause();
				}
				desiredClipId = null;
				if (userWantsPlaying) {
					if (!clock.isPlaying()) clock.play();
					phase = PlaybackPhase.PLAYING_SILENT;
				}
				return true;
			}
			return syncFrozenClip(frozen, clockTime);
		}

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) return false;

		Clip activeClip = resolveActiveAudioClip(audioTrack, clockTime);
		if (activeClip == null) {
			if (musicPlayer.isPlaying()) {
				musicPlayer.pause();
			}
			desiredClipId = null;
			if (userWantsPlaying) {
				if (!clock.isPlaying()) clock.play();
				phase = PlaybackPhase.PLAYING_SILENT;
			}
			return true;
		}

		Object pathObj = timeline.getMetadata("clipAudioPath_" + activeClip.getId());
		if (pathObj == null) return false;
		String targetPath = pathObj.toString();
		boolean explicitImport = isExplicitClipImport(activeClip.getId());
		Path root = containmentRoot(explicitImport);
		boolean desireShifted = desireChanged(activeClip.getId(), targetPath, root);
		updateDesire(activeClip.getId(), targetPath, root, explicitImport, -1);
		// Always re-enter requestLoad when desire changed so A→B→A cancels stale B (BB-131).
			if (desireShifted || !musicPlayer.isAudioReadyOrPending(targetPath, root)) {
				if (!requestMusic(targetPath, explicitImport)) return true;
				if (musicPlayer.isLoading() || !musicPlayer.isAudioReadyOrPending(targetPath, root)) {
					if (userWantsPlaying) phase = PlaybackPhase.PREPARING;
					return true;
				}
			} else if (musicPlayer.isLoading()) {
				if (userWantsPlaying) phase = PlaybackPhase.PREPARING;
				return true;
			}

		Clip next = nextClipAtOrAfter(audioTrack, activeClip.getEndTimeSeconds());
		if (next != null) {
			Object nextPathObj = timeline.getMetadata("clipAudioPath_" + next.getId());
			if (nextPathObj != null) {
				musicPlayer.preloadAudio(nextPathObj.toString(), containmentRoot(isExplicitClipImport(next.getId())));
			}
		}

		double sourceStart = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
			.getSourceStartSeconds(timeline, activeClip.getId());
		double globalTime = activeClip.getStartTimeSeconds()
			+ (musicPlayer.getCurrentTimeSeconds() - sourceStart);
		if (applyToolbarLoopIfNeeded(musicPlayer, globalTime)) {
			return true;
		}
		if (globalTime >= activeClip.getEndTimeSeconds()) {
			if (next != null
				&& next.getStartTimeSeconds() <= activeClip.getEndTimeSeconds() + TICK_STABILITY_EPSILON) {
				Object nextPathObj = timeline.getMetadata("clipAudioPath_" + next.getId());
				if (nextPathObj != null) {
					String nextPath = nextPathObj.toString();
					boolean nextExplicit = isExplicitClipImport(next.getId());
					boolean wasPlaying = musicPlayer.isPlaying() || userWantsPlaying;
					if (requestMusic(nextPath, nextExplicit)) {
						double nextSourceStart = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
							.getSourceStartSeconds(timeline, next.getId());
						musicPlayer.setCurrentTimeSeconds(nextSourceStart);
						if (wasPlaying && userWantsPlaying) musicPlayer.play();
						globalTime = next.getStartTimeSeconds();
						desiredClipId = next.getId();
					}
				}
			} else {
				if (musicPlayer.isPlaying()) musicPlayer.pause();
				clock.setCurrentTimeSeconds(activeClip.getEndTimeSeconds());
				if (userWantsPlaying) {
					phase = PlaybackPhase.PLAYING_SILENT;
					if (!clock.isPlaying()) clock.play();
				}
				return true;
			}
		}
		clock.setCurrentTimeSeconds(globalTime);
		phase = PlaybackPhase.PLAYING_AUDIO;
		return true;
	}

	private boolean syncFrozenClip(@NonNull CompiledAudioClip activeClip, double clockTime) {
		MusicPlayer player = musicPlayer;
		if (player == null) return false;
		Path root = activeClip.containmentRootPath();
		boolean desireShifted = desireChanged(activeClip.clipId(), activeClip.path(), root);
		updateDesire(activeClip.clipId(), activeClip.path(), root, activeClip.explicitImport(), -1);
		// Desire change always re-enters requestLoad (A→B→A). Same-asset adjacent clips reuse backend.
			if (desireShifted || !player.isAudioReadyOrPending(activeClip.path(), root)) {
				if (!requestFrozenMusic(activeClip)) return true;
				if (player.isLoading() || !player.isAudioReadyOrPending(activeClip.path(), root)) {
					if (userWantsPlaying) phase = PlaybackPhase.PREPARING;
					return true;
				}
				// Ready immediately (same asset): fall through and seek source time.
			} else if (player.isLoading()) {
				if (userWantsPlaying) phase = PlaybackPhase.PREPARING;
				return true;
			}

		CompiledAudioClip next = nextCompiledClipAtOrAfter(activeClip.timelineEndSeconds());
		if (next != null) {
			player.preloadAudio(next.path(), next.containmentRootPath());
		}

		double globalTime = activeClip.timelineStartSeconds()
			+ (player.getCurrentTimeSeconds() - activeClip.sourceStartSeconds());
		if (applyToolbarLoopIfNeeded(player, globalTime)) {
			return true;
		}
		if (globalTime >= activeClip.timelineEndSeconds()) {
			if (next != null
				&& next.timelineStartSeconds() <= activeClip.timelineEndSeconds() + TICK_STABILITY_EPSILON) {
				boolean wasPlaying = player.isPlaying() || userWantsPlaying;
				if (requestFrozenMusic(next)) {
					player.setCurrentTimeSeconds(next.sourceStartSeconds());
					if (wasPlaying && userWantsPlaying) player.play();
					globalTime = next.timelineStartSeconds();
					desiredClipId = next.clipId();
				}
			} else {
				// Gap or tail: never jump to next.start — enter silent and let tick advance.
				if (player.isPlaying()) player.pause();
				clock.setCurrentTimeSeconds(activeClip.timelineEndSeconds());
				if (userWantsPlaying) {
					phase = PlaybackPhase.PLAYING_SILENT;
					if (!clock.isPlaying()) clock.play();
				}
				return true;
			}
		}
		clock.setCurrentTimeSeconds(globalTime);
		phase = PlaybackPhase.PLAYING_AUDIO;
		return true;
	}

	private boolean requestFrozenMusic(@NonNull CompiledAudioClip clip) {
		if (musicPlayer == null || clip.path().isBlank()) return false;
		Path root = clip.containmentRootPath();
		String key = audioRequestKey(clip.path(), root);
		if (key.equals(failedAudioRequest) || musicPlayer.hasFailedRequest(clip.path(), root)) return false;
		updateDesire(clip.clipId(), clip.path(), root, clip.explicitImport(), desiredSourceTime);
		boolean accepted = clip.explicitImport()
			? musicPlayer.loadAudio(clip.path())
			: musicPlayer.loadEmbeddedAudio(clip.path(), root);
		if (!accepted) {
			failedAudioRequest = key;
			LOGGER.warn("BeatBlock playback: refused frozen audio path={} root={} reason={}",
				clip.path(), root, musicPlayer.getLastLoadError());
			return false;
		}
		failedAudioRequest = null;
		return true;
	}

	private void updateDesire(
		@NonNull String clipId,
		@NonNull String path,
		@Nullable Path root,
		boolean explicitImport,
		double sourceTime
	) {
		if (!clipId.equals(desiredClipId)
			|| !path.equals(desiredPath)
			|| !java.util.Objects.equals(root, desiredContainmentRoot)
			|| explicitImport != desiredExplicitImport) {
			audioDesireGeneration++;
		}
		desiredClipId = clipId;
		desiredPath = path;
		desiredContainmentRoot = root;
		desiredExplicitImport = explicitImport;
		if (sourceTime >= 0) desiredSourceTime = sourceTime;
	}

	private boolean desireChanged(@NonNull String clipId, @NonNull String path, @Nullable Path root) {
		return !clipId.equals(desiredClipId)
			|| !path.equals(desiredPath)
			|| !java.util.Objects.equals(root, desiredContainmentRoot);
	}

	private @Nullable CompiledAudioClip resolveActiveCompiledClip(double timelineTime) {
		if (!formalBound || formalAudioSchedule == null) return null;
		CompiledAudioClip match = null;
		for (CompiledAudioClip c : formalAudioSchedule) {
			if (c == null) continue;
			if (TimeUtils.containsHalfOpen(c.timelineStartSeconds(), c.timelineEndSeconds(), timelineTime)) {
				match = c;
			}
		}
		return match;
	}

	private @Nullable CompiledAudioClip nextCompiledClipAtOrAfter(double timeSeconds) {
		if (!formalBound || formalAudioSchedule == null) return null;
		CompiledAudioClip next = null;
		for (CompiledAudioClip clip : formalAudioSchedule) {
			if (clip != null && clip.timelineStartSeconds() >= timeSeconds) {
				if (next == null || clip.timelineStartSeconds() < next.timelineStartSeconds()) {
					next = clip;
				}
			}
		}
		return next;
	}

	private @Nullable Clip resolveActiveLiveClip(double timelineTime) {
		if (formalBound) return null;
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return null;
		return resolveActiveAudioClip(audioTrack, timelineTime);
	}

	private @Nullable Clip nextClipAtOrAfter(Track audioTrack, double timeSeconds) {
		Clip next = null;
		for (Clip clip : audioTrack.getClips()) {
			if (clip != null && clip.getStartTimeSeconds() >= timeSeconds) {
				if (next == null || clip.getStartTimeSeconds() < next.getStartTimeSeconds()) {
					next = clip;
				}
			}
		}
		return next;
	}

	private boolean hasSegmentedClipAudio() {
		if (formalBound) {
			// Bound empty schedule still owns audio mapping — never fall back to live clips.
			return formalAudioSchedule != null;
		}
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return false;
		for (Clip c : audioTrack.getClips()) {
			if (c == null) continue;
			Object pathObj = timeline.getMetadata("clipAudioPath_" + c.getId());
			if (pathObj != null && !pathObj.toString().isBlank()) return true;
		}
		return false;
	}

	/**
	 * Half-open active audio clip: {@code [start, end)}. At {@code A.end == B.start}, ownership is B.
	 * Prefer clips that appear later when iterating so a later-listed B wins if ranges ever overlap
	 * (overlap mix rules are Phase 1.2).
	 */
	@Nullable
	private static Clip resolveActiveAudioClip(@NonNull Track audioTrack, double timelineTime) {
		Clip match = null;
		for (Clip c : audioTrack.getClips()) {
			if (c == null) continue;
			if (TimeUtils.containsHalfOpen(c.getStartTimeSeconds(), c.getEndTimeSeconds(), timelineTime)) {
				match = c;
			}
		}
		return match;
	}

	/** Ensure binding without decoding or waiting; safe on play/seek/render ticks. */
	public void ensureAudioForPlayback() {
		ensureMusicBound();
	}

	private void ensureMusicBound() {
		if (musicPlayer == null) return;
		if (formalBound) {
			// Formal sessions never re-bind from live Timeline audio metadata.
			if (musicPlayer.getDurationSeconds() <= 0) {
				double d = durationSeconds();
				if (d > 0) musicPlayer.setDurationSeconds(d);
			}
			return;
		}
		Object audioPath = timeline.getMetadata("audioPath");
		if (audioPath instanceof String path && !path.isBlank()) {
			requestMusic(path, isExplicitMainImport());
		}
		if (musicPlayer.getDurationSeconds() <= 0) {
			double d = durationSeconds();
			if (d > 0) {
				musicPlayer.setDurationSeconds(d);
			}
		}
	}

	private boolean requestMusic(String path, boolean explicitImport) {
		if (musicPlayer == null || path.isBlank()) return false;
		Path root = containmentRoot(explicitImport);
		String key = audioRequestKey(path, root);
		if (key.equals(failedAudioRequest) || musicPlayer.hasFailedRequest(path, root)) return false;
		// Always enter MusicPlayer.requestLoad so A→B→A cancels stale pending B.
		boolean accepted = explicitImport
			? musicPlayer.loadAudio(path)
			: musicPlayer.loadEmbeddedAudio(path, root);
		if (!accepted) {
			failedAudioRequest = key;
			LOGGER.warn("BeatBlock playback: refused audio path={} root={} reason={}",
				path, root, musicPlayer.getLastLoadError());
			return false;
		}
		failedAudioRequest = null;
		return true;
	}

	private @Nullable Path containmentRoot(boolean explicitImport) {
		if (explicitImport) return null;
		Object root = timeline.getMetadata(AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA);
		if (root instanceof String value && !value.isBlank()) {
			try {
				return Path.of(value);
			} catch (RuntimeException ignored) {
				// Fall through to legacy projectPath metadata.
			}
		}
		Object projectPath = timeline.getMetadata("projectPath");
		if (projectPath instanceof String value && !value.isBlank()) {
			try {
				Path path = Path.of(value).toAbsolutePath().normalize();
				Path parent = path.getParent();
				if (parent != null) return parent;
			} catch (RuntimeException ignored) {
				// No safe root: MusicPlayer will reject the embedded request.
			}
		}
		return null;
	}

	private boolean isExplicitMainImport() {
		Object explicit = timeline.getMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA);
		return explicit instanceof Boolean value && value;
	}

	private boolean isExplicitClipImport(String clipId) {
		Object explicit = timeline.getMetadata("clipAudioPathExplicitImport_" + clipId);
		return explicit instanceof Boolean value && value;
	}

	private static String audioRequestKey(String path, @Nullable Path root) {
		return (root != null ? root.toAbsolutePath().normalize() : "<import>") + "|" + path;
	}

	private static void notifyCameraTick() {
		try {
			com.beatblock.client.camera.TimelineCameraController.getInstance().tick();
		} catch (Throwable ignored) {
			// 单元测试无客户端环境
		}
	}
}
