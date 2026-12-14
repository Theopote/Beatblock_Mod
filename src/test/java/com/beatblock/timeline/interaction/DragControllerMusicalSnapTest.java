package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DragControllerMusicalSnapTest {

	@Test
	void musicalEventDragSnapsByImpactNotStart() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 120.0);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", 1.0,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"Pulse",
			1.0,
			0.5
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 0.1, EventType.ANIMATION, params);

		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(true);
		toolbar.setMagnetSnap(false);
		TimelineViewState view = new TimelineViewState();
		InteractionState interaction = new InteractionState();

		// Beat grid at 0.5s (BPM 120). Proposed start 0.52 → impact 1.02.
		// Snap impact to 1.0 (within SNAP_THRESHOLD) → newStart = 1.0 - 0.5 = 0.5.
		DragController.dragEvent(
			timeline,
			Timeline.TRACK_ID_ANIMATION_AUTO,
			clip.getId(),
			event.getId(),
			0.52,
			toolbar,
			view,
			interaction
		);

		assertEquals(0.5, event.getTimeSeconds(), 1e-6);
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT, ImpactAnchorTiming.modeOf(event.getParameters()));
		assertEquals(0.5, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 1.0), 1e-9);
	}

	@Test
	void musicalSnapNearZeroIsRefusedWithoutTruncatingOffset() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 60.0);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "RhythmDrop",
				"durationSeconds", 1.0,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"RhythmDrop",
			1.0,
			0.8
		);
		TimelineEvent event = TimelineOperations.addEvent(clip, 0.05, EventType.ANIMATION, params);

		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(true);
		toolbar.setMagnetSnap(false);

		DragController.dragEvent(
			timeline,
			Timeline.TRACK_ID_ANIMATION_AUTO,
			clip.getId(),
			event.getId(),
			0.05,
			toolbar,
			null,
			null
		);

		org.junit.jupiter.api.Assertions.assertTrue(event.getTimeSeconds() >= 0.0);
		assertEquals(0.8, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 1.0), 1e-9);
	}
}