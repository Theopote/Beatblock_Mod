package com.beatblock.ui.performance;

import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class PerformanceMonitorTest {

	@Test
	void snapshotReflectsTimelineScaleAndSystemMetrics() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(42.0);
		timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("e1", 1.0, 1.0, "Pulse", "stage", 1f, Map.of()));
		timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_AUTO,
			new TimelineAnimationEvent("e2", 2.0, 1.0, "Wave", "stage", 1f, Map.of()));

		BeatBlockContext ctx = BeatBlockContext.builder()
			.timeline(timeline)
			.build();

		PerformanceMonitor.markFrame();
		PerformanceMonitor.markFrame();

		PerformanceMonitor.Snapshot snap = PerformanceMonitor.snapshot(ctx);
		assertEquals(1, snap.manualAnimationEvents());
		assertEquals(1, snap.autoAnimationEvents());
		assertEquals(42.0, snap.timelineDurationSeconds(), 1e-9);
		assertTrue(snap.heapMaxMb() > 0);
		assertTrue(snap.heapUsedMb() >= 0);
		assertTrue(snap.uptimeSeconds() >= 0);
		assertTrue(snap.fps() >= 0.0);
	}
}
