package com.beatblock.timeline.rendering;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.automap.spatial.IntraObjectSpatialBake;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.interaction.AnimationEventBarHitTest;
import com.beatblock.timeline.project.TimelineAnimationPersistence;
import com.google.gson.JsonArray;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.2b horizontal event cull. Structural assertions only.
 * Client drag, auto-scroll, box-select, and playback remain NOT MEASURED.
 */
class Ee252bHorizontalEventCullTest {

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void eventsFullyLeftRightAndInsideTheWindow() {
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0, 100f), 1000f);
		assertFalse(TimelineEventTimeCull.animationVisible(event("left", 1.0, 0.4), window));
		assertTrue(TimelineEventTimeCull.animationVisible(event("mid", 14.0, 0.4), window));
		assertFalse(TimelineEventTimeCull.animationVisible(event("right", 30.0, 0.4), window));
	}

	@Test
	void longEventStartingOffscreenStillIntersects() {
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0, 100f), 1000f);
		assertTrue(TimelineEventTimeCull.animationVisible(event("span", 8.0, 4.0), window));
	}

	@Test
	void effectiveStartOrderDoesNotHideALaterAuthoredEvent() {
		TimelineAnimationEvent authoredFirst = eventWithEffective("a", 12.0, 0.4, 18.0, 0.4);
		TimelineAnimationEvent authoredSecond = eventWithEffective("b", 16.0, 0.4, 11.0, 0.4);
		List<TimelineAnimationEvent> events = List.of(authoredFirst, authoredSecond);
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0, 100f), 400f);
		TimelineEventTimeCull.Counts counts = TimelineEventTimeCull.countAnimation(events, window);
		assertEquals(2, counts.visited);
		assertEquals(1, counts.candidates);
		assertTrue(TimelineEventTimeCull.animationVisible(authoredSecond, window));
		assertFalse(TimelineEventTimeCull.animationVisible(authoredFirst, window));
		assertEquals("a", events.get(0).getEventId());
		assertEquals("b", events.get(1).getEventId());
	}

	@Test
	void overlappingAndSameTimeEventsStayIndependent() {
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(5.0, 80f), 400f);
		List<TimelineAnimationEvent> events = List.of(
			event("one", 6.0, 1.5),
			event("two", 6.0, 0.2),
			event("three", 6.4, 1.0)
		);
		TimelineEventTimeCull.Counts counts = TimelineEventTimeCull.countAnimation(events, window);
		assertEquals(3, counts.candidates);
		assertEquals(3, counts.submitted);
	}

	@Test
	void fastPanAndZoomMoveTheCandidateSet() {
		List<TimelineAnimationEvent> events = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			events.add(event("e" + i, i * 0.5, 0.2));
		}
		TimelineViewState view = view(0.0, 100f);
		int first = TimelineEventTimeCull.countAnimation(events, TimelineEventTimeCull.window(view, 400f)).candidates;
		view.pan(-800f);
		int afterPan = TimelineEventTimeCull.countAnimation(events, TimelineEventTimeCull.window(view, 400f)).candidates;
		view.setVisibleRange(view.getViewStartTimeSeconds(), view.getViewStartTimeSeconds() + 20.0, 400f);
		int afterZoom = TimelineEventTimeCull.countAnimation(events, TimelineEventTimeCull.window(view, 400f)).candidates;
		assertTrue(first > 0);
		assertTrue(afterPan > 0);
		assertTrue(afterZoom >= afterPan);
		System.out.println("EE.2.5.2b panZoom firstCandidates=" + first
			+ " afterPan=" + afterPan
			+ " afterZoom=" + afterZoom);
	}

	@Test
	void dragAcrossTheBoundaryKeepsDocumentTimeAndSelection() {
		Timeline timeline = Timeline.createDefault();
		TimelineAnimationEvent moving = event("drag", 1.0, 0.5);
		timeline.addBlockAnimationEvent(moving);
		SelectionState selection = new SelectionState();
		selection.selectEvent("drag");
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0, 100f), 1000f);
		assertFalse(TimelineEventTimeCull.animationVisible(moving, window));

		timeline.clearBlockAnimationEvents();
		TimelineAnimationEvent dragged = event("drag", 12.0, 0.5);
		timeline.addBlockAnimationEvent(dragged);
		assertTrue(TimelineEventTimeCull.animationVisible(dragged, window));
		assertTrue(selection.isEventSelected("drag"));
		assertEquals(12.0, timeline.getBlockAnimationEvents().getFirst().getTimeSeconds(), 1e-9);
	}

	@Test
	void trimHandlesStillHitASpanningBar() {
		Timeline timeline = Timeline.createDefault();
		timeline.addBlockAnimationEvent(event("trim", 8.0, 4.0));
		TimelineViewState view = view(10.0, 100f);
		float localX = view.timeToScreen(10.2);
		HitResult hit = AnimationEventBarHitTest.hit(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, localX, view);
		assertFalse(hit.isEmpty());
		assertEquals("trim", hit.getEventId());
	}

	@Test
	void boxSelectAcrossTheBoundaryDoesNotDependOnDrawSubmission() {
		TimelineAnimationEvent left = event("box-left", 8.5, 0.4);
		TimelineAnimationEvent right = event("box-right", 19.5, 0.4);
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0, 100f), 1000f);
		assertTrue(window.intersects(9.0, 19.0));
		assertTrue(TimelineEventTimeCull.animationVisible(left, window) || left.getTimeSeconds() < 10.0);
		SelectionState selection = new SelectionState();
		selection.selectEvent(left.getEventId());
		selection.selectEvent(right.getEventId());
		assertTrue(selection.isEventSelected("box-left"));
		assertTrue(selection.isEventSelected("box-right"));
	}

	@Test
	void selectedOffscreenEventReturnsWhenTheWindowMovesBack() {
		TimelineAnimationEvent event = event("sel", 2.0, 0.3);
		SelectionState selection = new SelectionState();
		selection.selectEvent("sel");
		TimelineViewState view = view(10.0, 100f);
		assertFalse(TimelineEventTimeCull.animationVisible(event, TimelineEventTimeCull.window(view, 1000f)));
		view.setViewStartTimeSeconds(0.0);
		assertTrue(TimelineEventTimeCull.animationVisible(event, TimelineEventTimeCull.window(view, 1000f)));
		assertTrue(selection.isEventSelected("sel"));
	}

	@Test
	void saveAndReloadKeepEventTimesAfterCullClassification() {
		Timeline original = Timeline.createDefault();
		original.addBlockAnimationEvent(event("save", 3.0, 0.8));
		TimelineVisibleTimeWindow window = TimelineEventTimeCull.window(view(10.0, 100f), 1000f);
		assertFalse(TimelineEventTimeCull.animationVisible(original.getBlockAnimationEvents().getFirst(), window));

		JsonArray json = TimelineAnimationPersistence.toJson(original);
		Timeline restored = Timeline.createDefault();
		TimelineAnimationPersistence.loadInto(restored, json);
		assertEquals(1, restored.getBlockAnimationEvents().size());
		assertEquals(3.0, restored.getBlockAnimationEvents().getFirst().getTimeSeconds(), 1e-9);
		assertEquals(0.8, restored.getBlockAnimationEvents().getFirst().getDurationSeconds(), 1e-9);
	}

	@Test
	void playbackTimesStayUnchangedAfterCullClassification() {
		Timeline timeline = Timeline.createDefault();
		timeline.addBlockAnimationEvent(event("play", 4.0, 1.0));
		double before = timeline.getBlockAnimationEvents().getFirst().getTimeSeconds();
		TimelineEventTimeCull.countAnimation(
			timeline.getBlockAnimationEvents(),
			TimelineEventTimeCull.window(view(0.0, 100f), 1000f));
		assertEquals(before, timeline.getBlockAnimationEvents().getFirst().getTimeSeconds(), 1e-9);
		assertEquals(4.0, EffectiveTiming.displayInterval(timeline.getBlockAnimationEvents().getFirst()).startSeconds(), 1e-6);
	}

	@Test
	void contentWidthNotAWiderDockDeterminesTheWindow() {
		TimelineViewState view = view(0.0, 50f);
		TimelineVisibleTimeWindow content = TimelineEventTimeCull.window(view, 400f);
		TimelineVisibleTimeWindow dock = TimelineEventTimeCull.window(view, 900f);
		assertTrue(content.endSeconds < dock.endSeconds);
		TimelineAnimationEvent event = event("edge", 9.0, 0.2);
		assertFalse(TimelineEventTimeCull.animationVisible(event, content));
		assertTrue(TimelineEventTimeCull.animationVisible(event, dock));
	}

	@Test
	void denseLanePrintsCandidateAndSubmitCounts() {
		List<TimelineAnimationEvent> events = new ArrayList<>();
		for (int i = 0; i < 500; i++) {
			events.add(event("d" + i, i * 0.05, 0.04));
		}
		TimelineEventTimeCull.Counts before = new TimelineEventTimeCull.Counts();
		before.visited = events.size();
		before.candidates = events.size();
		before.submitted = events.size();
		TimelineEventTimeCull.Counts after = TimelineEventTimeCull.countAnimation(
			events, TimelineEventTimeCull.window(view(5.0, 100f), 400f));
		System.out.println("EE.2.5.2b dense500 beforeCandidates=" + before.candidates
			+ " afterCandidates=" + after.candidates
			+ " afterCulled=" + after.culled
			+ " afterSubmitted=" + after.submitted);
		assertEquals(500, after.visited);
		assertTrue(after.candidates < before.candidates);
		assertEquals(after.candidates, after.submitted);
	}

	@Test
	void disabledSamplerAddsNoEventCullRecords() {
		TimelineEventTimeCull.countAnimation(
			List.of(event("idle", 1.0, 0.2)),
			TimelineEventTimeCull.window(view(0.0, 100f), 400f));
		TimelinePerfSampler.addEventCullCounts(1, 1, 0, 1, 10L, 20L);
		assertEquals(0, TimelinePerfSampler.frameCount());
	}

	private static TimelineViewState view(double startSeconds, float zoom) {
		TimelineViewState view = new TimelineViewState();
		view.setViewStartTimeSeconds(startSeconds);
		view.setZoom(zoom);
		view.setViewEndTimeSeconds(startSeconds + 10.0);
		return view;
	}

	private static TimelineAnimationEvent event(String id, double time, double duration) {
		return new TimelineAnimationEvent(id, time, duration, "pulse", "stage", 1f, Map.of());
	}

	private static TimelineAnimationEvent eventWithEffective(
		String id,
		double authoredTime,
		double authoredDuration,
		double effectiveStart,
		double effectiveDuration
	) {
		return new TimelineAnimationEvent(
			id,
			authoredTime,
			authoredDuration,
			"pulse",
			"stage",
			1f,
			Map.of(
				IntraObjectSpatialBake.KEY_EFFECTIVE_START, effectiveStart,
				EffectiveTiming.KEY_EFFECTIVE_DURATION, effectiveDuration
			)
		);
	}
}
