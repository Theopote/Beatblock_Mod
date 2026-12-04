package com.beatblock.ui.presenter;

import com.beatblock.timeline.IAudioPlayer;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.playback.PerformanceCheckController;
import com.beatblock.timeline.playback.TimelineValidationReport;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.util.MusicTimeFormatter;
import com.beatblock.audio.MusicPlayer;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.ui.notification.ToastNotificationSystem;
import com.beatblock.ui.i18n.BBTexts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * 时间线 Transport：播放/暂停/停止、跳转、事件导航、Marker 创建、循环区。
 */
public final class TimelineTransportPresenter {

	private static final double DEFAULT_FALLBACK_DURATION_SECONDS = 60.0;

	public record TransportViewState(
		boolean hasMusic,
		boolean playing,
		double bpm,
		double seekStep,
		double stepSeek,
		double currentTimeSeconds,
		double durationSeconds,
		String positionDisplay
	) {}

	public interface TimelineDriveControl {
		default boolean isDriving() {
			return false;
		}

		default void startDriving() {}

		default void stopDriving() {}
	}

	private final Supplier<TimelineEditor> timelineEditor;
	private final Supplier<Timeline> timeline;
	private final Supplier<MusicPlayer> musicPlayer;
	private final Supplier<IAudioPlayer> activeAudioPlayer;
	private final TimelineDriveControl driveControl;
	private final Supplier<BlockAnimationEngine> animationEngine;
	private final Supplier<BuildLayerManager> layerManager;

	public TimelineTransportPresenter(
		Supplier<TimelineEditor> timelineEditor,
		Supplier<Timeline> timeline,
		Supplier<MusicPlayer> musicPlayer,
		Supplier<IAudioPlayer> activeAudioPlayer,
		TimelineDriveControl driveControl
	) {
		this(timelineEditor, timeline, musicPlayer, activeAudioPlayer, driveControl, () -> null, () -> null);
	}

	public TimelineTransportPresenter(
		Supplier<TimelineEditor> timelineEditor,
		Supplier<Timeline> timeline,
		Supplier<MusicPlayer> musicPlayer,
		Supplier<IAudioPlayer> activeAudioPlayer,
		TimelineDriveControl driveControl,
		Supplier<BlockAnimationEngine> animationEngine,
		Supplier<BuildLayerManager> layerManager
	) {
		this.timelineEditor = timelineEditor;
		this.timeline = timeline;
		this.musicPlayer = musicPlayer;
		this.activeAudioPlayer = activeAudioPlayer;
		this.driveControl = driveControl != null ? driveControl : new TimelineDriveControl() {};
		this.animationEngine = animationEngine != null ? animationEngine : () -> null;
		this.layerManager = layerManager != null ? layerManager : () -> null;
	}

	public TransportViewState viewState(TimelineEditor editor, boolean shiftHeld) {
		if (editor == null) {
			return new TransportViewState(false, false, 0, 1.0, shiftHeld ? 5.0 : 1.0,
				0, DEFAULT_FALLBACK_DURATION_SECONDS, "");
		}
		Timeline currentTimeline = timeline.get();
		MusicPlayer music = musicPlayer.get();
		double bpm = currentTimeline != null ? currentTimeline.getBpm() : 0;
		double seekStep = resolveSeekStep(bpm);
		double stepSeek = shiftHeld ? 5.0 : seekStep;
		var session = editor.getPlaybackSession();
		double currentTime = session.currentTimeSeconds();
		double duration = resolveDuration(editor);
		boolean hasMusic = music != null && currentTimeline != null && currentTimeline.getDurationSeconds() > 0;
		// 有音乐时以 session（音频）为准；无音乐测试路径仍可读 clock
		boolean playing = session.isPlaying();
		String positionDisplay = MusicTimeFormatter.formatPositionDisplay(currentTime, duration, bpm);
		return new TransportViewState(hasMusic, playing, bpm, seekStep, stepSeek,
			currentTime, duration, positionDisplay);
	}

	public static double resolveSeekStep(double bpm) {
		return bpm > 0 ? 60.0 / bpm : 1.0;
	}

	public void seekTo(TimelineEditor editor, double targetSeconds) {
		if (editor == null) {
			return;
		}
		bindPlaybackSession(editor);
		ensureMusicDurationForPlayback(editor);
		double duration = resolveDuration(editor);
		double time = Math.max(0, Math.min(targetSeconds, duration));
		editor.getPlaybackSession().seek(time);
		if (isStemPlaybackMode()) syncFullMixTime(time);
	}

	public void seekBy(TimelineEditor editor, double deltaSeconds) {
		if (editor == null) {
			return;
		}
		seekTo(editor, editor.getPlaybackSession().currentTimeSeconds() + deltaSeconds);
	}

	public void play(TimelineEditor editor) {
		TimelineEditor currentEditor = editor != null ? editor : timelineEditor.get();
		if (currentEditor == null) {
			return;
		}
		final TimelineEditor ed = currentEditor;
		TimelineValidationReport report = PerformanceCheckController.gatePlay(
			timeline.get(),
			animationEngine.get(),
			layerManager.get(),
			() -> startPlayInternal(ed)
		);
		if (report.hasErrors()) {
			ToastNotificationSystem.showError(BBTexts.get(
				"beatblock.performance_check.play_blocked_toast",
				report.errorCount()
			));
		} else if (report.hasWarnings()) {
			ToastNotificationSystem.showWarning(BBTexts.get(
				"beatblock.performance_check.play_warnings_toast",
				report.warningCount()
			));
		}
	}

	/** Run validation and open Performance check without starting play. */
	public TimelineValidationReport runPerformanceCheck() {
		return PerformanceCheckController.checkOnly(
			timeline.get(),
			animationEngine.get(),
			layerManager.get()
		);
	}

	/**
	 * Apply pending jump from Performance check problem list (seek + center view + select event/clip/track).
	 * Call once per UI frame while the editor is open.
	 */
	public void consumePerformanceCheckJump(TimelineEditor editor) {
		if (editor == null) {
			editor = timelineEditor.get();
		}
		Double time = PerformanceCheckController.consumePendingSeekTime();
		String eventId = PerformanceCheckController.consumePendingSeekEventId();
		String trackHint = PerformanceCheckController.consumePendingSeekTrackHint();
		if (time == null && eventId == null && trackHint == null) {
			return;
		}
		if (editor == null) {
			return;
		}
		double seek = time != null ? time : 0;
		String resolvedTrackId = trackHint;
		String resolvedClipId = null;

		Timeline tl = timeline.get();
		if (tl != null && eventId != null && !eventId.isBlank()) {
			boolean foundInTracks = false;
			for (Track track : tl.getTracks()) {
				if (track == null) continue;
				for (Clip clip : track.getClips()) {
					if (clip == null) continue;
					for (TimelineEvent ev : clip.getEvents()) {
						if (ev != null && eventId.equals(ev.getId())) {
							if (time == null) {
								seek = ev.getTimeSeconds();
							}
							resolvedTrackId = track.getId();
							resolvedClipId = clip.getId();
							foundInTracks = true;
							break;
						}
					}
					if (foundInTracks) break;
				}
				if (foundInTracks) break;
			}
			if (!foundInTracks && time == null) {
				for (var ev : tl.getStageEvents()) {
					if (ev != null && eventId.equals(ev.getEventId())) {
						seek = ev.getTimeSeconds();
						break;
					}
				}
			}
		}

		seekTo(editor, seek);
		// Center view around jump time
		var view = editor.getViewState();
		if (view != null) {
			double span = Math.max(2.0, view.getViewEndTimeSeconds() - view.getViewStartTimeSeconds());
			double start = Math.max(0, seek - span * 0.35);
			view.setViewStartTimeSeconds(start);
			view.setViewEndTimeSeconds(start + span);
		}
		// Select owning track, clip, and event so inspector & timeline highlight immediately
		var selection = editor.getSelectionState();
		if (eventId != null && !eventId.isBlank()) {
			selection.clearAll();
			if (resolvedTrackId != null && !resolvedTrackId.isBlank()) {
				selection.selectTrack(resolvedTrackId);
			}
			if (resolvedClipId != null && !resolvedClipId.isBlank()) {
				selection.selectClip(resolvedClipId);
			}
			selection.selectEvent(eventId);
		} else if (resolvedTrackId != null && !resolvedTrackId.isBlank()) {
			selection.clearAll();
			selection.selectTrack(resolvedTrackId);
		}
	}

	private void startPlayInternal(TimelineEditor currentEditor) {
		bindPlaybackSession(currentEditor);
		ensureMusicDurationForPlayback(currentEditor);
		pauseFullMixIfStemMode();
		// drive 由 session 绑定的 DriveControl 触发；未绑定时在此兜底
		currentEditor.getPlaybackSession().play();
		if (!driveControl.isDriving()) {
			driveControl.startDriving();
		}
	}

	public void pause() {
		TimelineEditor editor = timelineEditor.get();
		if (editor != null) {
			bindPlaybackSession(editor);
			editor.getPlaybackSession().pause();
			pauseFullMixIfStemMode();
		} else {
			IAudioPlayer playback = resolvedPlaybackPlayer();
			if (playback != null) {
				playback.pause();
			}
			pauseFullMixIfStemMode();
		}
	}

	public void stop(TimelineEditor editor) {
		TimelineEditor currentEditor = editor != null ? editor : timelineEditor.get();
		if (currentEditor != null) {
			// stop 内会 stopDriving + seek(0)；额外再调一次确保 Presenter 绑定的 driveControl 一致
			currentEditor.getPlaybackSession().stop();
		}
		driveControl.stopDriving();
		if (currentEditor != null) {
			seekTo(currentEditor, 0);
		}
	}

	public void jumpToNearbyEvent(TimelineEditor editor, boolean forward) {
		if (editor == null) {
			return;
		}
		Timeline currentTimeline = timeline.get();
		if (currentTimeline == null) {
			return;
		}
		List<Double> marks = collectNavigationTimes(currentTimeline);
		if (marks.isEmpty()) {
			return;
		}
		double current = editor.getPlaybackSession().currentTimeSeconds();
		double eps = 1e-6;
		double target = current;
		if (forward) {
			for (double t : marks) {
				if (t > current + eps) {
					target = t;
					break;
				}
			}
		} else {
			for (int i = marks.size() - 1; i >= 0; i--) {
				double t = marks.get(i);
				if (t < current - eps) {
					target = t;
					break;
				}
			}
		}
		seekTo(editor, target);
	}

	public boolean addMarkerAtCurrentTime(TimelineEditor editor) {
		if (editor == null) {
			return false;
		}
		Timeline currentTimeline = timeline.get();
		if (currentTimeline == null) {
			return false;
		}
		double time = editor.getPlaybackSession().currentTimeSeconds();
		com.beatblock.timeline.marker.MarkerInsertionService.insertAtTime(currentTimeline, editor, time);
		return true;
	}

	public double currentPlaybackSpeed(TimelineEditor editor) {
		if (editor != null) {
			return editor.getPlaybackSession().getPlaybackSpeed();
		}
		MusicPlayer music = musicPlayer.get();
		return music != null ? music.getPlaybackSpeed() : 1.0;
	}

	public void setPlaybackSpeed(TimelineEditor editor, double speed) {
		if (editor != null) {
			bindPlaybackSession(editor);
			editor.getPlaybackSession().setPlaybackSpeed(speed);
		}
		MusicPlayer music = musicPlayer.get();
		if (music != null) {
			music.setPlaybackSpeed(speed);
		}
	}

	private void bindPlaybackSession(TimelineEditor editor) {
		editor.getPlaybackSession().setActiveAudioSupplier(this::resolvedPlaybackPlayer);
	}

	public void setLoopInAt(TimelineToolbarState toolbarState, double nowSeconds, double seekStep) {
		if (toolbarState == null) {
			return;
		}
		toolbarState.setLoopInSeconds(nowSeconds);
		if (toolbarState.getLoopOutSeconds() > 0 && toolbarState.getLoopOutSeconds() <= nowSeconds) {
			toolbarState.setLoopOutSeconds(nowSeconds + Math.max(0.1, seekStep));
		}
	}

	public void setLoopOutAt(TimelineToolbarState toolbarState, double nowSeconds, double seekStep) {
		if (toolbarState == null) {
			return;
		}
		double loopIn = toolbarState.getLoopInSeconds();
		toolbarState.setLoopOutSeconds(Math.max(nowSeconds, loopIn + Math.max(0.1, seekStep)));
	}

	public void clearLoopRange(TimelineToolbarState toolbarState) {
		if (toolbarState != null) {
			toolbarState.clearLoopRange();
		}
	}

	public double resolveDuration(TimelineEditor editor) {
		Timeline currentTimeline = timeline.get();
		double timelineDur = currentTimeline != null ? currentTimeline.getDurationSeconds() : 0;
		if (timelineDur > 0) {
			return timelineDur;
		}
		MusicPlayer music = musicPlayer.get();
		double playerDur = music != null ? music.getDurationSeconds() : 0;
		if (playerDur > 0) {
			return playerDur;
		}
		if (editor != null) {
			double clockDur = editor.getClock().getDurationSeconds();
			if (clockDur > 0) {
				return clockDur;
			}
		}
		return DEFAULT_FALLBACK_DURATION_SECONDS;
	}

	public void ensureMusicDurationForPlayback(TimelineEditor editor) {
		MusicPlayer music = musicPlayer.get();
		if (music == null || editor == null) {
			return;
		}
		editor.getPlaybackSession().ensureAudioForPlayback();
		if (music.getDurationSeconds() > 0) {
			return;
		}
		double duration = resolveDuration(editor);
		if (duration > 0) {
			music.setDurationSeconds(duration);
		}
	}

	private IAudioPlayer resolvedPlaybackPlayer() {
		IAudioPlayer active = activeAudioPlayer.get();
		if (active != null) {
			return active;
		}
		return musicPlayer.get();
	}

	private boolean isStemPlaybackMode() {
		IAudioPlayer active = activeAudioPlayer.get();
		MusicPlayer music = musicPlayer.get();
		return active != null && music != null && active != music;
	}

	private void pauseFullMixIfStemMode() {
		if (!isStemPlaybackMode()) {
			return;
		}
		MusicPlayer music = musicPlayer.get();
		if (music != null && music.isPlaying()) {
			music.pause();
		}
	}

	private void syncFullMixTime(double timeSeconds) {
		MusicPlayer music = musicPlayer.get();
		if (music != null) {
			music.setCurrentTimeSeconds(timeSeconds);
		}
	}

	static List<Double> collectNavigationTimes(Timeline timeline) {
		if (timeline == null) {
			return List.of();
		}
		if (!timeline.getMarkers().isEmpty()) {
			List<Double> out = new ArrayList<>();
			for (TimelineMarker marker : timeline.getMarkers()) {
				if (marker != null) {
					out.add(marker.getTimeSeconds());
				}
			}
			Collections.sort(out);
			return out;
		}
		return collectEventTimes(timeline);
	}

	private static List<Double> collectEventTimes(Timeline timeline) {
		List<Double> out = new ArrayList<>();
		for (Track track : timeline.getTracks()) {
			if (track == null) {
				continue;
			}
			for (Clip clip : track.getClips()) {
				if (clip == null) {
					continue;
				}
				for (TimelineEvent event : clip.getEvents()) {
					if (event != null) {
						out.add(event.getTimeSeconds());
					}
				}
			}
		}
		Collections.sort(out);
		return out;
	}
}
