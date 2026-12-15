package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.command.Command;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.interaction.AnimationEventBarHitTest;
import com.beatblock.timeline.interaction.DragController;
import com.beatblock.timeline.interaction.ImpactMarkerDragHandler;
import com.beatblock.timeline.interaction.ImpactMarkerDragSession;
import com.beatblock.timeline.interaction.MusicalAnimationBarTrimHandler;
import com.beatblock.timeline.interaction.TimelineDragCommitSupport;
import com.beatblock.timeline.interaction.TimelineEventDragSession;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AE.1.4 Phase A Hotfix — BB-363–366. */
class Ae14AuthoringHotfixTest {

	@Test
	void moveCommitRefuseLeavesNoResidue() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(1.5, 0.6);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("hf-move", 1.0, 1.5, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		InteractionState interaction = new InteractionState();
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.0);
		TimelineEventDragSession session = TimelineEventDragSession.begin(
			timeline, hit, null, new TimelineTrackListState(), interaction, 100f, 10f);

		TimelineToolbarState toolbar = snapOff();
		DragController.dragEvent(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(),
			3.20, toolbar, new TimelineViewState(), interaction);
		assertEquals(3.20, event.getTimeSeconds(), 1e-6);

		Command blocker = new NoOpCommand();
		assertTrue(editor.getCommandManager().beginPending(blocker, CommandManager.PendingKind.COMMIT));
		boolean applied = TimelineDragCommitSupport.commitEventDrag(timeline, editor, session);
		assertFalse(applied);
		assertFalse(editor.getCommandManager().canUndo());
		assertEquals(1.0, event.getTimeSeconds(), 1e-6);
		assertEquals(1.0, clip.getStartTimeSeconds(), 1e-6);
		assertEquals(2.5, clip.getEndTimeSeconds(), 1e-6);
		assertEquals(60.0, timeline.getDurationSeconds(), 1e-6);
		editor.getCommandManager().clearPending();
	}

	@Test
	void movePreviewDoesNotPolluteProjectDuration() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(1.5, 0.6);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("hf-dur", 1.0, 1.5, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		InteractionState interaction = new InteractionState();
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.0);
		TimelineEventDragSession session = TimelineEventDragSession.begin(
			timeline, hit, null, new TimelineTrackListState(), interaction, 100f, 10f);

		TimelineToolbarState toolbar = snapOff();
		// Preview far past project end, then settle inside original project.
		DragController.dragEvent(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(),
			88.0, toolbar, new TimelineViewState(), interaction);
		DragController.dragEvent(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(),
			2.0, toolbar, new TimelineViewState(), interaction);

		assertTrue(TimelineDragCommitSupport.commitEventDrag(timeline, editor, session));
		assertEquals(2.0, event.getTimeSeconds(), 1e-6);
		assertEquals(3.5, clip.getEndTimeSeconds(), 1e-6);
		assertEquals(60.0, timeline.getDurationSeconds(), 1e-6);
	}

	@Test
	void lockedTrackRefusesTrimCommit() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(2.0, 0.8);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("hf-lock", 1.0, 2.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		TimelineTrackListState trackList = new TimelineTrackListState();
		trackList.setLocked(TimelineTrackMeta.ROW_ANIM_BLOCK, true);
		assertTrue(TimelineInteractiveTrackSlots.isTrackLocked(
			timeline, trackList, Timeline.TRACK_ID_ANIMATION_BLOCK));

		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = snapOff();
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;

		HitResult hit = HitResult.animationTrimRight(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 3.0);
		// Begin while unlocked path: simulate session begun before lock flip.
		trackList.setLocked(TimelineTrackMeta.ROW_ANIM_BLOCK, false);
		MusicalAnimationBarTrimHandler.Session session = MusicalAnimationBarTrimHandler.tryBeginFromHit(
			timeline, hit, interaction, trackList, 300f, 10f);
		assertNotNull(session);
		MusicalAnimationBarTrimHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 400f);
		trackList.setLocked(TimelineTrackMeta.ROW_ANIM_BLOCK, true);

		MusicalAnimationBarTrimHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, trackList, 400f, 10f);
		assertFalse(editor.getCommandManager().canUndo());
		assertEquals(3.0, clip.getEndTimeSeconds(), 1e-6);
	}

	@Test
	void lockedTrackRefusesMarkerCommit() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(2.0, 0.5);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("hf-mk", 1.0, 2.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();
		double originalOffset = ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0);

		TimelineTrackListState trackList = new TimelineTrackListState();
		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = snapOff();
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;

		HitResult hit = HitResult.impactMarker(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.5);
		ImpactMarkerDragSession session = ImpactMarkerDragHandler.tryBeginFromHit(
			timeline, hit, interaction, trackList, 150f, 10f);
		assertNotNull(session);
		ImpactMarkerDragHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 200f);
		trackList.setLocked(TimelineTrackMeta.ROW_ANIM_BLOCK, true);
		ImpactMarkerDragHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, trackList, 200f, 10f);
		assertFalse(editor.getCommandManager().canUndo());
		assertEquals(originalOffset, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0), 0.0);
	}

	@Test
	void narrowBarsPreferEventBodyAtFourEightTwelvePx() {
		assertNarrowHitsEvent(0.04f, 100f); // 4px
		assertNarrowHitsEvent(0.08f, 100f); // 8px
		assertNarrowHitsEvent(0.12f, 100f); // 12px
	}

	@Test
	void widerBarsStillAllowMarkerOrTrim() {
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musicalPulseParams(1.0, 0.5);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("hf-wide", 1.0, 1.0, "Pulse", "obj", 1f, params)
		);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f); // 100px bar
		float x0 = view.timeToScreen(1.0);
		HitResult left = AnimationEventBarHitTest.hit(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, x0, view);
		assertEquals(HitType.ANIMATION_TRIM_LEFT, left.getHitType());

		float xImpact = view.timeToScreen(1.5);
		HitResult marker = AnimationEventBarHitTest.hit(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, xImpact, view);
		assertEquals(HitType.IMPACT_MARKER, marker.getHitType());
	}

	@Test
	void multiSelectMoveSharesFinalProjectDuration() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		TimelineEditor editor = new TimelineEditor(timeline);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("a", 1.0, 1.0, "Pulse", "obj", 1f, musicalPulseParams(1.0, 0.4))
		);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("b", 2.0, 1.0, "Pulse", "obj", 1f, musicalPulseParams(1.0, 0.4))
		);
		Clip clipA = null;
		Clip clipB = null;
		TimelineEvent eventA = null;
		TimelineEvent eventB = null;
		for (Clip c : timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips()) {
			for (TimelineEvent e : c.getEvents()) {
				if ("a".equals(e.getId())) {
					clipA = c;
					eventA = e;
				} else if ("b".equals(e.getId())) {
					clipB = c;
					eventB = e;
				}
			}
		}
		assertNotNull(clipA);
		assertNotNull(clipB);

		InteractionState interaction = new InteractionState();
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clipA.getId(), eventA.getId(), 1.0);
		var selection = new com.beatblock.timeline.editor.SelectionState();
		selection.selectEvent(eventA.getId());
		selection.selectEvent(eventB.getId());
		TimelineEventDragSession session = TimelineEventDragSession.begin(
			timeline, hit, selection, new TimelineTrackListState(), interaction, 100f, 10f);

		TimelineToolbarState toolbar = snapOff();
		// Move A to end ~90, B to end ~70 (relative group delta from primary).
		com.beatblock.timeline.interaction.DragController.dragEventGroup(
			timeline, session, 89.0, toolbar, new TimelineViewState(), interaction);

		assertTrue(TimelineDragCommitSupport.commitEventDrag(timeline, editor, session));
		// Primary 1.0→89 → A ends 90; B 2.0→90 → B ends 91.
		assertEquals(91.0, timeline.getDurationSeconds(), 1e-3);
		editor.getCommandManager().undo();
		assertEquals(60.0, timeline.getDurationSeconds(), 1e-3);
	}

	@Test
	void markerRefuseWhenExternalEnergyChanged() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(2.0, 0.5);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("stale", 1.0, 2.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = snapOff();
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;
		TimelineTrackListState trackList = new TimelineTrackListState();

		HitResult hit = HitResult.impactMarker(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.5);
		ImpactMarkerDragSession session = ImpactMarkerDragHandler.tryBeginFromHit(
			timeline, hit, interaction, trackList, 150f, 10f);
		assertNotNull(session);
		ImpactMarkerDragHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 200f);

		Map<String, Object> mutated = new HashMap<>(event.getParameters());
		mutated.put("energy", 0.2);
		event.setParameters(mutated);

		ImpactMarkerDragHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, trackList, 200f, 10f);
		assertFalse(editor.getCommandManager().canUndo());
		assertEquals(0.2, ((Number) event.getParameters().get("energy")).doubleValue(), 1e-9);
		assertEquals(0.5, ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), 2.0), 1e-9);
	}

	@Test
	void moveRefuseKeepsExternalEnergy() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		TimelineEditor editor = new TimelineEditor(timeline);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("mv", 1.0, 1.5, "Pulse", "obj", 1f, musicalPulseParams(1.5, 0.6))
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		InteractionState interaction = new InteractionState();
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 1.0);
		TimelineEventDragSession session = TimelineEventDragSession.begin(
			timeline, hit, null, new TimelineTrackListState(), interaction, 100f, 10f);

		DragController.dragEvent(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(),
			3.20, snapOff(), new TimelineViewState(), interaction);
		assertEquals(3.20, event.getTimeSeconds(), 1e-6);

		Map<String, Object> mutated = new HashMap<>(event.getParameters());
		mutated.put("energy", 0.2);
		event.setParameters(mutated);

		assertFalse(TimelineDragCommitSupport.commitEventDrag(timeline, editor, session));
		assertEquals(1.0, event.getTimeSeconds(), 1e-6);
		assertEquals(0.2, ((Number) event.getParameters().get("energy")).doubleValue(), 1e-9);
		assertFalse(editor.getCommandManager().canUndo());
	}

	@Test
	void trimRefuseKeepsExternalEnergy() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Map<String, Object> params = musicalPulseParams(2.0, 0.5);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("tr", 1.0, 2.0, "Pulse", "obj", 1f, params)
		);
		Clip clip = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK).getClips().getFirst();
		TimelineEvent event = clip.getEvents().getFirst();

		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = snapOff();
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;

		HitResult hit = HitResult.animationTrimRight(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), event.getId(), 3.0);
		MusicalAnimationBarTrimHandler.Session session = MusicalAnimationBarTrimHandler.tryBeginFromHit(
			timeline, hit, interaction, new TimelineTrackListState(), 300f, 10f);
		assertNotNull(session);
		MusicalAnimationBarTrimHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 250f);

		Map<String, Object> mutated = new HashMap<>(event.getParameters());
		mutated.put("energy", 0.2);
		event.setParameters(mutated);

		// Next preview frame must not clobber Energy.
		MusicalAnimationBarTrimHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 240f);
		assertEquals(0.2, ((Number) event.getParameters().get("energy")).doubleValue(), 1e-9);

		MusicalAnimationBarTrimHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, new TimelineTrackListState(), 240f, 10f);
		assertFalse(editor.getCommandManager().canUndo());
		assertEquals(0.2, ((Number) event.getParameters().get("energy")).doubleValue(), 1e-9);
		assertEquals(2.0, ((Number) event.getParameters().get("durationSeconds")).doubleValue(), 1e-9);
		assertEquals(1.0, event.getTimeSeconds(), 1e-9);
	}

	@Test
	void multiEventParentTrimKeepsSiblingEndInsideClip() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		var track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		Clip clip = TimelineOperations.addClip(track, 0.0, 10.0);
		Map<String, Object> p1 = musicalPulseParams(2.0, 0.5);
		Map<String, Object> p2 = musicalPulseParams(2.0, 0.5);
		TimelineEvent e1 = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, p1);
		TimelineEvent e2 = TimelineOperations.addEvent(clip, 5.0, EventType.ANIMATION, p2);
		assertFalse(TimelineEventMovePolicy.isSingleAnimationOwnedClip(clip));

		InteractionState interaction = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = snapOff();
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;

		HitResult hit = HitResult.animationTrimRight(
			Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), e1.getId(), 3.0);
		MusicalAnimationBarTrimHandler.Session session = MusicalAnimationBarTrimHandler.tryBeginFromHit(
			timeline, hit, interaction, new TimelineTrackListState(), 300f, 10f);
		assertNotNull(session);
		// Shrink e1 right edge; sibling e2 end (~7s) must remain covered by clip union.
		MusicalAnimationBarTrimHandler.applyDuringDrag(
			timeline, session, view, layout, toolbar, interaction, 250f);
		assertTrue(clip.getEndTimeSeconds() >= 7.0 - 1e-6,
			"clip end=" + clip.getEndTimeSeconds());
		MusicalAnimationBarTrimHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, new TimelineTrackListState(), 250f, 10f);
		assertTrue(clip.getEndTimeSeconds() >= MusicalAnimationBarTrimHandler.eventEndSeconds(e2) - 1e-6);
	}

	private static void assertNarrowHitsEvent(float durationSeconds, float zoom) {
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musicalPulseParams(durationSeconds, durationSeconds * 0.4);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("n", 1.0, durationSeconds, "Pulse", "obj", 1f, params)
		);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(zoom);
		float mid = view.timeToScreen(1.0 + durationSeconds * 0.5);
		HitResult hit = AnimationEventBarHitTest.hit(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, mid, view);
		assertEquals(HitType.EVENT, hit.getHitType(), "bar=" + (durationSeconds * zoom) + "px");
	}

	private static TimelineToolbarState snapOff() {
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		return toolbar;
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

	private static final class NoOpCommand implements Command {
		@Override
		public void execute() {
		}

		@Override
		public void undo() {
		}
	}
}
