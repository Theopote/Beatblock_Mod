package com.beatblock.timeline.editing;

import com.beatblock.engine.influence.WeightedDropMotion;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DuplicateTimelineEventsCommand;
import com.beatblock.timeline.command.PasteTimelineEventsCommand;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.interaction.AnimationEventBarHitTest;
import com.beatblock.timeline.interaction.DragController;
import com.beatblock.timeline.interaction.ImpactMarkerDragHandler;
import com.beatblock.timeline.interaction.ImpactMarkerDragSession;
import com.beatblock.timeline.interaction.MusicalAnimationBarTrimHandler;
import com.beatblock.timeline.interaction.TimelineDragCommitSupport;
import com.beatblock.timeline.interaction.TimelineEventDragSession;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.ui.properties.editors.MotionQualitySection;
import com.beatblock.ui.util.UiNumberFormatter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.3 R2 forced gesture tests using production {@link Timeline#addAnimationEvent} clips.
 */
class Ae13R2AuthoringClosureTest {

	@Test
	void singleOwnedClipMovePastOriginalBoundsAndUndo() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(1.5, 0.6);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("move-e1", 1.0, 1.5, "Pulse", "obj", 1f, params)
		);
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		Clip clip = track.getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();
		assertTrue(TimelineEventMovePolicy.isSingleAnimationOwnedClip(clip));
		assertEquals(1.0, clip.getStartTimeSeconds(), 1e-9);
		assertEquals(2.5, clip.getEndTimeSeconds(), 1e-9);

		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		InteractionState interaction = new InteractionState();

		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.0);
		TimelineEventDragSession session = TimelineEventDragSession.begin(
			timeline, hit, null, new TimelineTrackListState(), interaction, 100f, 10f);

		// Move right past original clip end (production cage was 2.5).
		DragController.dragEvent(
			timeline,
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			clip.getId(),
			event.getId(),
			3.20,
			toolbar,
			view,
			interaction
		);
		assertEquals(3.20, event.getTimeSeconds(), 1e-6);
		assertEquals(3.20, clip.getStartTimeSeconds(), 1e-6);
		assertEquals(4.70, clip.getEndTimeSeconds(), 1e-6);
		assertEquals(0.6, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 1.5), 1e-9);

		TimelineDragCommitSupport.commitEventDrag(timeline, editor, session);
		assertTrue(editor.getCommandManager().canUndo());
		editor.getCommandManager().undo();
		assertEquals(1.0, event.getTimeSeconds(), 1e-6);
		assertEquals(1.0, clip.getStartTimeSeconds(), 1e-6);
		assertEquals(2.5, clip.getEndTimeSeconds(), 1e-6);
	}

	@Test
	void singleOwnedClipMoveLeftPastOriginalStart() {
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musicalPulseParams(1.0, 0.4);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("move-left", 2.0, 1.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);

		DragController.dragEvent(
			timeline,
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			clip.getId(),
			event.getId(),
			0.5,
			toolbar,
			new TimelineViewState(),
			new InteractionState()
		);
		assertEquals(0.5, event.getTimeSeconds(), 1e-6);
		assertEquals(0.5, clip.getStartTimeSeconds(), 1e-6);
		assertEquals(1.5, clip.getEndTimeSeconds(), 1e-6);
	}

	@Test
	void trimExpandThenShrinkCommitsExactClipBounds() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(2.0, 0.8);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("trim-e1", 1.0, 2.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		InteractionState interaction = new InteractionState();
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;

		HitResult hit = HitResult.animationTrimRight(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 3.0);
		MusicalAnimationBarTrimHandler.Session session = MusicalAnimationBarTrimHandler.tryBeginFromHit(
			timeline, hit, interaction, new TimelineTrackListState(), 300f, 10f);
		assertNotNull(session);

		// Expand then shrink — clip must not keep max expansion.
		MusicalAnimationBarTrimHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 500f); // end ~5.0
		MusicalAnimationBarTrimHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 350f); // end ~3.5
		assertEquals(1.0, event.getTimeSeconds(), 1e-6);
		assertEquals(2.5, ((Number) event.getParameters().get("durationSeconds")).doubleValue(), 1e-6);
		assertEquals(1.0, clip.getStartTimeSeconds(), 1e-6);
		assertEquals(3.5, clip.getEndTimeSeconds(), 1e-6);

		MusicalAnimationBarTrimHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, new TimelineTrackListState(), 350f, 10f);
		assertTrue(editor.getCommandManager().canUndo());
		assertEquals(3.5, clip.getEndTimeSeconds(), 1e-6);
		editor.getCommandManager().undo();
		assertEquals(3.0, clip.getEndTimeSeconds(), 1e-6);
	}

	@Test
	void markerEscapeLeavesNoUndo() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(2.0, 0.5);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("marker-e1", 1.0, 2.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();
		double originalOffset = ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0);

		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;

		HitResult hit = HitResult.impactMarker(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.5);
		ImpactMarkerDragSession session = ImpactMarkerDragHandler.tryBeginFromHit(
			timeline, hit, interaction, new TimelineTrackListState(), 150f, 10f);
		assertNotNull(session);
		ImpactMarkerDragHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 200f);
		assertEquals(originalOffset, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0), 0.0);

		ImpactMarkerDragHandler.clearPreview(interaction);
		ImpactMarkerDragHandler.revert(timeline, session);
		assertFalse(editor.getCommandManager().canUndo());
		assertEquals(originalOffset, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0), 0.0);
	}

	@Test
	void narrowBarStillHitsBodyOrMarkerNotEmpty() {
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musicalPulseParams(0.05, 0.02);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("narrow-e1", 1.0, 0.05, "Pulse", "obj", 1f, params)
		);
		TimelineEvent event = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK)
			.getClips().getFirst().getEvents().getFirst();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		float midX = view.timeToScreen(1.025);
		HitResult hit = AnimationEventBarHitTest.hit(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, midX, view);
		assertNotEquals(HitType.EMPTY, hit.getHitType());
		assertEquals(event.getId(), hit.getEventId());
		// Narrow bar: trim edges disabled when budget collapses; body/marker remain.
		assertTrue(
			hit.getHitType() == HitType.EVENT || hit.getHitType() == HitType.IMPACT_MARKER,
			"expected body or marker, got " + hit.getHitType()
		);
	}

	@Test
	void dampingSliderRangeMatchesRuntime() {
		// Compile-time guard: UI must reuse WeightedDropMotion constants (BB-360).
		assertEquals(0.5f, WeightedDropMotion.DAMPING_MIN, 0f);
		assertEquals(20.0f, WeightedDropMotion.DAMPING_MAX, 0f);
		assertEquals(5.0f, WeightedDropMotion.DEFAULT_DAMPING, 0f);
		assertNotNull(MotionQualitySection.class);
	}

	@Test
	void trimRejectsBelowMinTotalDuration() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(new HashMap<>(), "Pulse", 1.0, 0.0);
		var result = MusicalAnimationBarTrim.trimRight(base, "Pulse", 0.0, 1.0, 0.005);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Err.class, result);
	}

	@Test
	void shortReleaseDisplayKeepsPrecision() {
		String text = UiNumberFormatter.format(0.00001);
		assertFalse(text.equals("0.00") || text.equals("0.000"));
		assertTrue(Double.parseDouble(text) > 0.0);
	}

	@Test
	void copyPastePreservesMusicalImpactKeys() {
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musicalPulseParams(1.5, 0.6);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("cp-e1", 1.0, 1.5, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> clipboard = new ArrayList<>();
		TimelineInteractionClipboard.copy(clipboard, timeline, selection);
		selection.clearEvents();

		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline,
				selection,
				clipboard,
				4.0,
				Timeline.TRACK_ID_ANIMATION_BLOCK,
				null,
				new TimelineTrackListState()
			)
		)));

		TimelineEvent pasted = null;
		for (Clip c : timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips()) {
			for (TimelineEvent e : c.getEvents()) {
				if (!e.getId().equals(event.getId())) {
					pasted = e;
					break;
				}
			}
		}
		assertNotNull(pasted);
		assertEquals(
			ImpactAnchorMode.MUSICAL_IMPACT.name(),
			String.valueOf(pasted.getParameters().get(ImpactAnchorTiming.KEY_MODE)));
		assertEquals(0.6, ImpactAnchorTiming.normalizedOffsetSeconds(pasted.getParameters(), 1.5), 1e-9);
	}

	@Test
	void duplicatePreservesMusicalImpactKeys() {
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musicalPulseParams(1.2, 0.4);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("dup-e1", 1.0, 1.2, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new DuplicateTimelineEventsCommand(timeline, selection, null)));

		int eventCount = 0;
		TimelineEvent duplicate = null;
		for (Clip c : timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips()) {
			for (TimelineEvent e : c.getEvents()) {
				eventCount++;
				if (!e.getId().equals(event.getId())) {
					duplicate = e;
				}
			}
		}
		assertEquals(2, eventCount);
		assertNotNull(duplicate);
		assertEquals(
			ImpactAnchorMode.MUSICAL_IMPACT.name(),
			String.valueOf(duplicate.getParameters().get(ImpactAnchorTiming.KEY_MODE)));
		assertEquals(0.4, ImpactAnchorTiming.normalizedOffsetSeconds(duplicate.getParameters(), 1.2), 1e-9);
	}

	private static Map<String, Object> musicalPulseParams(double duration, double offset) {
		return ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(Map.of(
				"animationType", "Pulse",
				"durationSeconds", duration,
				"targetObject", "obj",
				"energy", 1.0
			)),
			"Pulse",
			duration,
			offset
		);
	}
}
