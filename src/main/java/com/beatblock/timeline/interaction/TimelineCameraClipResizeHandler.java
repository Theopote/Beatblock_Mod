package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.editing.CameraPathTimingPolicy;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.editor.TimelineViewState;

import java.util.HashMap;
import java.util.Map;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.CAMERA_EDGE_HIT_PX;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.CAMERA_MIN_CLIP_DURATION;

/** 摄像机轨道片段边缘缩放：按下、拖动、Undo 快照。 */
public final class TimelineCameraClipResizeHandler {

	public record Session(
		double initialStart,
		double initialEnd,
		Map<String, Double> eventOrigTimes,
		ClipDragStateSnapshot undoSnapshot
	) {
		public Session {
			eventOrigTimes = eventOrigTimes != null ? Map.copyOf(eventOrigTimes) : Map.of();
		}
	}

	private TimelineCameraClipResizeHandler() {}

	/**
	 * 在摄像机行上检测边缘命中并进入 {@code RESIZE_CLIP} 模式。
	 *
	 * @return 若已开始缩放则返回 session，否则 {@code null}
	 */
	public static Session tryBeginOnMouseClick(
		Timeline timeline,
		InteractionState interactionState,
		TimelineLayout layout,
		TimelineViewState viewState,
		TimelineTrackListState trackListState,
		float mx,
		float my
	) {
		if (timeline == null || interactionState == null || layout == null || viewState == null) return null;
		if (!layout.contentContains(mx, my) || trackListState == null) return null;
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_CAMERA)) return null;

		int camRow = layout.findRowAtScreenY(my);
		if (camRow != com.beatblock.timeline.rendering.TimelineTrackMeta.ROW_CAMERA || !layout.isRowVisible(camRow)) {
			return null;
		}
		float rowSy = layout.getRowScreenY(camRow);
		float rowH = layout.getRowHeight(camRow);
		CameraTrackHitTest.EdgeHit edge = CameraTrackHitTest.hitClipEdge(
			timeline, mx, my, rowSy, rowH, layout.contentLeft, layout.contentWidth, viewState, CAMERA_EDGE_HIT_PX);
		if (edge == null) return null;

		Track ct = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip c = ct != null ? ct.getClip(edge.clipId()) : null;
		if (c == null) return null;

		Session session = beginSession(timeline, c, edge.clipId());
		interactionState.setMode(com.beatblock.timeline.editor.InteractionMode.RESIZE_CLIP);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveClipId(edge.clipId());
		interactionState.setActiveTrackId(Timeline.TRACK_ID_CAMERA);
		interactionState.setResizeLeft(edge.leftEdge());
		return session;
	}

	public static Session beginSession(Timeline timeline, Clip clip, String clipId) {
		double start = clip.getStartTimeSeconds();
		double end = clip.getEndTimeSeconds();
		Map<String, Double> origTimes = new HashMap<>();
		for (TimelineEvent se : clip.getEvents()) {
			origTimes.put(se.getId(), se.getTimeSeconds());
		}
		ClipDragStateSnapshot snapshot = ClipDragStateSnapshot.capture(
			timeline,
			Timeline.TRACK_ID_CAMERA,
			clipId,
			origTimes,
			Map.of()
		);
		return new Session(start, end, origTimes, snapshot);
	}

	public static void applyDuringDrag(
		Timeline timeline,
		Session session,
		InteractionState interactionState,
		TimelineViewState viewState,
		TimelineToolbarState toolbarState,
		TimelineLayout layout,
		float mx
	) {
		if (timeline == null || session == null || interactionState == null || viewState == null || layout == null) {
			return;
		}
		Track ct = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip c = ct != null ? ct.getClip(interactionState.getActiveClipId()) : null;
		if (c == null) return;

			double mouseT = viewState.screenToTime(mx - layout.contentLeft);
			double snapped = DragController.snapTime(mouseT, null, timeline, toolbarState, viewState, interactionState);
			// BB-172 / BB-190 Trim: adjust bounds only via CameraPathTimingPolicy (no Move/Stretch).
			double newStart = session.initialStart();
			double newEnd = session.initialEnd();
			if (interactionState.isResizeLeft()) {
				newStart = Math.max(0.0, Math.min(snapped, session.initialEnd() - CAMERA_MIN_CLIP_DURATION));
				newStart = com.beatblock.timeline.editing.CameraClipEditPolicy.clampTrimStart(
					ct, c.getId(), newStart, session.initialEnd(), CAMERA_MIN_CLIP_DURATION, session.initialStart());
			} else {
				newEnd = Math.max(session.initialStart() + CAMERA_MIN_CLIP_DURATION, snapped);
				newEnd = com.beatblock.timeline.editing.CameraClipEditPolicy.clampTrimEnd(
					ct, c.getId(), session.initialStart(), newEnd, CAMERA_MIN_CLIP_DURATION, session.initialEnd());
			}
			c.setStartTimeSeconds(newStart);
			c.setEndTimeSeconds(newEnd);
			// Session originals keep Trim absolute across live drag frames (BB-190).
			Map<String, Double> remapped = CameraPathTimingPolicy.remapEventTimes(
				CameraPathTimingPolicy.Mode.TRIM,
				session.eventOrigTimes(),
				eventTypes(c),
				session.initialStart(),
				session.initialEnd(),
				newStart,
				newEnd
			);
			applyEventTimes(c, remapped);
			timeline.setDurationSeconds(Math.max(timeline.getDurationSeconds(), c.getEndTimeSeconds()));
		}

		private static Map<String, com.beatblock.timeline.EventType> eventTypes(Clip clip) {
			Map<String, com.beatblock.timeline.EventType> types = new HashMap<>();
			for (TimelineEvent se : clip.getEvents()) {
				if (se != null && se.getId() != null) {
					types.put(se.getId(), se.getType());
				}
			}
			return types;
		}

		private static void applyEventTimes(Clip clip, Map<String, Double> times) {
			if (times == null || times.isEmpty()) return;
			for (TimelineEvent se : clip.getEvents()) {
				if (se == null) continue;
				Double time = times.get(se.getId());
				if (time != null) {
					se.setTimeSeconds(time);
				}
			}
		}
	}
