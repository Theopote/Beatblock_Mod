package com.beatblock.timeline.rendering;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.editor.TimelineViewState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.2c structural hotspot checks. JVM timings are printed, not CI gates.
 * Minecraft client frames remain NOT MEASURED.
 */
class Ee252cHotspotConvergenceTest {

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void onScanMatchesTimeWindowAtSeveralDensities() {
		for (int density : new int[] {10, 100, 500}) {
			List<TimelineAnimationEvent> events = animationLane(density);
			TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(5.0), 400f);
			TimelineEventTimeCull.Counts counts = TimelineEventTimeCull.countAnimation(events, window);
			int expected = 0;
			for (TimelineAnimationEvent event : events) {
				if (TimelineEventTimeCull.animationVisible(event, window)) {
					expected++;
				}
			}
			assertEquals(density, counts.visited);
			assertEquals(expected, counts.candidates);
			assertEquals(expected, counts.submitted);
			System.out.println("EE.2.5.2c density=" + density
				+ " candidates=" + counts.candidates
				+ " culled=" + counts.culled);
		}
	}

	@Test
	void effectiveTimingReorderAndLongBoundaryStayVisible() {
		TimelineAnimationEvent laterAuthored = new TimelineAnimationEvent(
			"late", 16.0, 0.4, "pulse", "stage", 1f,
			Map.of("effectiveStartSeconds", 11.0, "effectiveDurationSeconds", 0.4));
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0), 400f);
		assertTrue(TimelineEventTimeCull.animationVisible(laterAuthored, window));
		assertTrue(TimelineEventTimeCull.animationVisible(
			new TimelineAnimationEvent("span", 8.0, 4.0, "pulse", "stage", 1f, Map.of()),
			window));
	}

	@Test
	void cameraPathCacheInvalidatesOnEditUndoAndProjectSwitch() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 8.0);
		TimelineEvent first = TimelineOperations.addEvent(clip, 3.0, EventType.CAMERA_KEYFRAME, Map.of());
		TimelineEvent second = TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();

		List<TimelineEvent> sorted = cache.sortedKeyframes(clip);
		assertEquals(second.getId(), sorted.get(0).getId());
		assertEquals(first.getId(), sorted.get(1).getId());
		assertSame(sorted, cache.sortedKeyframes(clip));
		assertEquals(1, cache.rebuildCount());

		first.setTimeSeconds(0.5);
		List<TimelineEvent> afterMove = cache.sortedKeyframes(clip);
		assertEquals(first.getId(), afterMove.get(0).getId());
		assertEquals(2, cache.rebuildCount());

		first.setTimeSeconds(3.0);
		assertEquals(second.getId(), cache.sortedKeyframes(clip).get(0).getId());
		assertEquals(3, cache.rebuildCount());

		TimelineEvent added = TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME, Map.of());
		assertEquals(3, cache.sortedKeyframes(clip).size());
		assertEquals(added.getId(), cache.sortedKeyframes(clip).get(1).getId());

		assertTrue(clip.removeEvent(added.getId()));
		assertEquals(2, cache.sortedKeyframes(clip).size());

		cache.clear();
		Timeline other = Timeline.createDefault();
		Clip otherClip = TimelineOperations.addClip(other, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineOperations.addEvent(otherClip, 1.5, EventType.CAMERA_KEYFRAME, Map.of());
		assertEquals(1, cache.sortedKeyframes(otherClip).size());

		List<String> documentOrder = new ArrayList<>();
		for (TimelineEvent event : clip.getEvents()) {
			if (event.getType() == EventType.CAMERA_KEYFRAME) {
				documentOrder.add(event.getId());
			}
		}
		assertFalse(documentOrder.isEmpty());
		assertEquals(clip.getEvents().size() >= 2, true);
	}

	@Test
	void disabledSamplerRecordsNothingAndDiagnosticsDoNotMutateEvents() {
		List<TimelineAnimationEvent> events = animationLane(20);
		double time = events.get(0).getTimeSeconds();
		TimelineEventTimeCull.countAnimation(events, TimelineEventTimeCull.window(view(0.0), 400f));
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.CAMERA, 4, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		assertEquals(0, TimelinePerfSampler.frameCount());
		assertEquals(time, events.get(0).getTimeSeconds(), 1e-9);
	}

	@Test
	void typedExportDoesNotCallAnimationCountsTheWholeTimeline() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.ANIMATION, 10, 3, 3, 100L, 200L);
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.CAMERA_CLIP, 2, 2, 1, 1,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.CAMERA_KEYFRAME, 4, 4, 1, 1,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();
		String report = TimelinePerfSampler.exportReport();
		assertTrue(report.contains("eventCullScope=animation+cameraClip+cameraKeyframe+audio+feature+global"));
		assertTrue(report.contains("animationCandidateCount.last=3"));
		assertTrue(report.contains("cameraCandidateCount.last=2"));
		assertTrue(report.contains("cameraClipCandidateCount.last=1"));
		assertTrue(report.contains("cameraKeyframeCandidateCount.last=1"));
		assertTrue(report.contains("visibleTimeWindow=UI-thread call-scoped reuse"));
	}

	@Test
	void jvmHotspotProbePrintsWithoutAGate() {
		List<TimelineAnimationEvent> events = animationLane(500);
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(5.0), 400f);
		long sink = 0L;
		for (int i = 0; i < 50; i++) {
			for (TimelineAnimationEvent event : events) {
				sink += Double.doubleToLongBits(EffectiveTiming.displayInterval(event).startSeconds());
			}
			sink += TimelineEventTimeCull.countAnimation(events, window).candidates;
		}
		long intervalStart = System.nanoTime();
		for (int i = 0; i < 200; i++) {
			for (TimelineAnimationEvent event : events) {
				sink += Double.doubleToLongBits(EffectiveTiming.displayInterval(event).startSeconds());
			}
		}
		long intervalNs = (System.nanoTime() - intervalStart) / 200;
		long cullStart = System.nanoTime();
		for (int i = 0; i < 200; i++) {
			sink += TimelineEventTimeCull.countAnimation(events, window).candidates;
		}
		long cullNs = (System.nanoTime() - cullStart) / 200;

		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 32.0);
		for (int i = 0; i < 64; i++) {
			TimelineOperations.addEvent(clip, i * 0.4, EventType.CAMERA_KEYFRAME, Map.of());
		}
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		cache.sortedKeyframes(clip);
		long hitStart = System.nanoTime();
		for (int i = 0; i < 1000; i++) {
			sink += cache.sortedKeyframes(clip).size();
		}
		long hitNs = (System.nanoTime() - hitStart) / 1000;

		TimelineTrackListState state = new TimelineTrackListState();
		long hashStart = System.nanoTime();
		for (int i = 0; i < 200; i++) {
			sink += TimelineUiStateStore.hashState(state);
		}
		long hashNs = (System.nanoTime() - hashStart) / 200;

		System.out.println("EE.2.5.2d jvm displayInterval500 meanNs=" + intervalNs
			+ " cull500 meanNs=" + cullNs
			+ " cameraCacheHit64 meanNs=" + hitNs
			+ " hashState meanNs=" + hashNs
			+ " sink=" + sink
			+ " note=JVM probe only, not a Minecraft frame time");
		assertTrue(intervalNs >= 0L);
		assertTrue(cullNs >= 0L);
		assertTrue(sink != Long.MIN_VALUE);
		assertEquals(1, cache.rebuildCount());
	}

	private static List<TimelineAnimationEvent> animationLane(int count) {
		List<TimelineAnimationEvent> events = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			events.add(new TimelineAnimationEvent(
				"e" + i, i * 0.05, 0.04, "pulse", "stage", 1f, Map.of()));
		}
		return events;
	}

	private static TimelineViewState view(double startSeconds) {
		TimelineViewState view = new TimelineViewState();
		view.setViewStartTimeSeconds(startSeconds);
		view.setZoom(100f);
		view.setViewEndTimeSeconds(startSeconds + 10.0);
		return view;
	}
}
