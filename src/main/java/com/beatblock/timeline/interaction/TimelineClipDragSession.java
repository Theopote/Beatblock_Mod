package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 片段拖动（显式联动 / 摄像机片内事件）快照。 */
public final class TimelineClipDragSession {

	private double initialStart;
	private double initialEnd;
	private double initialMouseTime;
	private final Map<String, Double> linkedEventOriginalTimes = new HashMap<>();
	private final Map<String, List<double[]>> featureEventSnapshot = new HashMap<>();
	private final Map<String, Double> cameraClipEventOriginalTimes = new HashMap<>();
	private ClipDragStateSnapshot undoSnapshot;

	public double initialStart() {
		return initialStart;
	}

	public double initialEnd() {
		return initialEnd;
	}

	public double initialMouseTime() {
		return initialMouseTime;
	}

	public Map<String, Double> linkedEventOriginalTimes() {
		return Map.copyOf(linkedEventOriginalTimes);
	}

	/** Explicit linkage only (BB-170) — not filled from time overlap. */
	public void putLinkedEvent(@Nullable String eventId, double originalTimeSeconds) {
		if (eventId == null || eventId.isBlank()) return;
		linkedEventOriginalTimes.put(eventId, originalTimeSeconds);
	}

	public Map<String, List<double[]>> featureEventSnapshot() {
		return copyFeatureEventSnapshot(featureEventSnapshot);
	}

	public Map<String, Double> cameraClipEventOriginalTimes() {
		return Map.copyOf(cameraClipEventOriginalTimes);
	}

	public ClipDragStateSnapshot undoSnapshot() {
		return undoSnapshot;
	}

	public static TimelineClipDragSession beginAudioClipDrag(
		Timeline timeline,
		String trackId,
		String clipId,
		Clip hitClip,
		InteractionState interactionState,
		TimelineViewState viewState,
		TimelineLayout layout,
		float mx,
		float my
	) {
		TimelineClipDragSession session = new TimelineClipDragSession();
		session.initialStart = hitClip.getStartTimeSeconds();
		session.initialEnd = hitClip.getEndTimeSeconds();
		session.initialMouseTime = viewState.screenToTime(mx - layout.contentLeft);

		// BB-170: Move Audio moves only this clip (and its own audio metadata).
		// Do not infer cross-track event / feature linkage from time overlap.
		session.undoSnapshot = ClipDragStateSnapshot.capture(
			timeline,
			trackId,
			clipId,
			Map.of(),
			Map.of()
		);

		interactionState.setMode(com.beatblock.timeline.editor.InteractionMode.DRAG_CLIP);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveClipId(clipId);
		interactionState.setActiveTrackId(trackId);
		return session;
	}

	public static TimelineClipDragSession beginCameraClipDrag(
		Timeline timeline,
		String trackId,
		String clipId,
		Clip hitClip,
		InteractionState interactionState,
		TimelineViewState viewState,
		TimelineLayout layout,
		float mx,
		float my
	) {
		TimelineClipDragSession session = new TimelineClipDragSession();
		session.initialStart = hitClip.getStartTimeSeconds();
		session.initialEnd = hitClip.getEndTimeSeconds();
		session.initialMouseTime = viewState.screenToTime(mx - layout.contentLeft);
		for (TimelineEvent se : hitClip.getEvents()) {
			session.cameraClipEventOriginalTimes.put(se.getId(), se.getTimeSeconds());
		}
		session.undoSnapshot = ClipDragStateSnapshot.capture(
			timeline,
			trackId,
			clipId,
			session.cameraClipEventOriginalTimes,
			Map.of()
		);

		interactionState.setMode(com.beatblock.timeline.editor.InteractionMode.DRAG_CLIP);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveClipId(clipId);
		interactionState.setActiveTrackId(trackId);
		return session;
	}

	public void clear() {
		initialStart = 0.0;
		initialEnd = 0.0;
		initialMouseTime = 0.0;
		linkedEventOriginalTimes.clear();
		featureEventSnapshot.clear();
		cameraClipEventOriginalTimes.clear();
		undoSnapshot = null;
	}

	private static Map<String, List<double[]>> copyFeatureEventSnapshot(
		Map<String, List<double[]>> source
	) {
		Map<String, List<double[]>> copy = new HashMap<>();
		for (Map.Entry<String, List<double[]>> entry : source.entrySet()) {
			List<double[]> events = new ArrayList<>();
			for (double[] event : entry.getValue()) {
				events.add(event.clone());
			}
			copy.put(entry.getKey(), List.copyOf(events));
		}
		return Map.copyOf(copy);
	}
}
