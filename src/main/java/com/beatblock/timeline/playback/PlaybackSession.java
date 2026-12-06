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
	private @Nullable String failedAudioRequest;
	private static final double RECONSTRUCT_TIME_EPSILON = 1e-4;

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

	/**
	 * 是否正在播放。有音频源时以音频为准；仅时钟存在时用 clock 标志
	 * （无音乐预览 / 测试）。
	 */
	public boolean isPlaying() {
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			return audio.isPlaying();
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
		double d = timeline.getDurationSeconds();
		if (d > 0) return d;
		if (musicPlayer != null && musicPlayer.getDurationSeconds() > 0) {
			return musicPlayer.getDurationSeconds();
		}
		double cd = clock.getDurationSeconds();
		return cd > 0 ? cd : 60.0;
	}

	public void seek(double timeSeconds) {
		failedAudioRequest = null;
		double prev = clock.getCurrentTimeSeconds();
		double t = clampTime(timeSeconds);
		clock.seek(t);
		if (Math.abs(t - prev) > RECONSTRUCT_TIME_EPSILON) {
			requestWorldReconstruct();
		}
		IAudioPlayer audio = activeAudio();
		if (audio == null) {
			notifyCameraTick();
			return;
		}
		applyAudioSeek(audio, t);
		// 分轨时仍同步全曲混音进度，便于切换
		if (musicPlayer != null && audio != musicPlayer) {
			musicPlayer.setCurrentTimeSeconds(t);
		}
		notifyCameraTick();
	}

	/** Loop wrap 或显式 seek 后，下一帧正式播放应重建舞台世界态。 */
	public void requestWorldReconstruct() {
		pendingWorldReconstruct = true;
	}

	/** @return 是否有待处理的世界态重建请求（读取即清除） */
	public boolean consumePendingWorldReconstruct() {
		boolean pending = pendingWorldReconstruct;
		pendingWorldReconstruct = false;
		return pending;
	}

	public boolean hasPendingWorldReconstruct() {
		return pendingWorldReconstruct;
	}

	public void play() {
		failedAudioRequest = null;
		ensureMusicBound();
		pauseFullMixIfStem();
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.setPlaybackSpeed(clock.getPlaybackSpeed());
			audio.play();
		}
		clock.play();
		if (!driveControl.isDriving()) {
			driveControl.startDriving();
		}
	}

	public void pause() {
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.pause();
		}
		pauseFullMixIfStem();
		clock.pause();
	}

	public void stop() {
		IAudioPlayer audio = activeAudio();
		if (audio != null) {
			audio.stop();
		}
		if (isStemMode() && musicPlayer != null) {
			musicPlayer.pause();
		}
		clock.pause();
		driveControl.stopDriving();
		seek(0);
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
		IAudioPlayer playback = preferredAudio != null ? preferredAudio : activeAudio();
		if (playback == null || !playback.isPlaying()) {
			// 音频已停但 clock 仍标 playing → 对齐
			if (!playbackPlaying(playback) && clock.isPlaying() && playback != null) {
				clock.pause();
			}
			return;
		}
		// 确保 clock 与音频一致
		if (!clock.isPlaying()) {
			clock.play();
		}

		if (playback == musicPlayer && syncSegmentedMusicPlayback()) {
			return;
		}

		double t = playback.getCurrentTimeSeconds();
		if (applyToolbarLoopIfNeeded(playback, t)) {
			return;
		}
		clock.setCurrentTimeSeconds(t);
	}

	private boolean applyToolbarLoopIfNeeded(IAudioPlayer playback, double globalTime) {
		if (toolbarState == null || !toolbarState.isLoop()) {
			return false;
		}
		double duration = timeline.getDurationSeconds();
		double loopIn = Math.max(0, toolbarState.getLoopInSeconds());
		double loopOut = toolbarState.hasLoopRange() ? toolbarState.getLoopOutSeconds() : duration;
		if (loopOut <= loopIn) loopOut = duration;
		if (loopOut <= 0 || (globalTime >= loopIn && globalTime < loopOut)) {
			return false;
		}
		clock.seek(loopIn);
		applyAudioSeek(playback, loopIn);
		requestWorldReconstruct();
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

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) {
			audio.setCurrentTimeSeconds(timelineTime);
			return;
		}

			Clip targetClip = resolveActiveAudioClip(audioTrack, timelineTime);
			if (targetClip == null) {
				timeline.setMetadata("activeAudioClipId", null);
				if (audio.isPlaying()) {
					audio.pause();
					clock.pause();
				}
				return;
			}

		Object pathObj = timeline.getMetadata("clipAudioPath_" + targetClip.getId());
		if (pathObj != null) {
			String path = pathObj.toString();
			boolean explicitImport = isExplicitClipImport(targetClip.getId());
			boolean wasPlaying = audio.isPlaying();
			if (!requestMusic(path, explicitImport)) return;
				double sourceStart = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
					.getSourceStartSeconds(timeline, targetClip.getId());
				double localTime = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
					.timelineToSourceSeconds(targetClip, timelineTime, sourceStart);
				audio.setCurrentTimeSeconds(localTime);
			if (wasPlaying) audio.play();
			timeline.setMetadata("activeAudioClipId", targetClip.getId());
			return;
		}
		audio.setCurrentTimeSeconds(timelineTime);
	}

	private boolean syncSegmentedMusicPlayback() {
		if (musicPlayer == null) return false;
		IAudioPlayer active = activeAudio();
		if (active != musicPlayer) return false;
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) return false;
		if (!hasSegmentedClipAudio()) return false;

			double clockTime = clock.getCurrentTimeSeconds();
			Clip activeClip = resolveActiveAudioClip(audioTrack, clockTime);
			if (activeClip == null) {
			if (musicPlayer.isPlaying()) {
				musicPlayer.pause();
			}
			clock.pause();
			return true;
		}

		Object pathObj = timeline.getMetadata("clipAudioPath_" + activeClip.getId());
		if (pathObj == null) return false;
		String targetPath = pathObj.toString();
		boolean explicitImport = isExplicitClipImport(activeClip.getId());
		if (!musicPlayer.isAudioReadyOrPending(targetPath, containmentRoot(explicitImport))) {
			if (!requestMusic(targetPath, explicitImport)) return true;
			// The current audio remains untouched until the generation-checked callback.
			return true;
		}
		if (musicPlayer.isLoading()) return true;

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
			if (globalTime >= activeClip.getEndTimeSeconds() && next != null) {
				Object nextPathObj = timeline.getMetadata("clipAudioPath_" + next.getId());
				if (nextPathObj != null) {
					String nextPath = nextPathObj.toString();
					boolean nextExplicit = isExplicitClipImport(next.getId());
					boolean wasPlaying = musicPlayer.isPlaying();
					if (requestMusic(nextPath, nextExplicit)) {
						double nextSourceStart = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
							.getSourceStartSeconds(timeline, next.getId());
						musicPlayer.setCurrentTimeSeconds(nextSourceStart);
						if (wasPlaying) musicPlayer.play();
						globalTime = next.getStartTimeSeconds();
					}
				}
			}
		clock.setCurrentTimeSeconds(globalTime);
		return true;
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
