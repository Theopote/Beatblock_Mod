package com.beatblock.timeline.interaction;

import com.beatblock.BeatBlock;
import com.beatblock.audio.MusicPlayer;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.DensityCurve;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class TimelineInteractionHandlersTest {

	@BeforeEach
	void registerStageKick() {
		BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem()
			.register(StageObjectSystem.fromBlocks(
				"stage-kick", "Kick", List.of(new BlockPos(0, 64, 0))));
	}

	private static TimelineLayout sampleLayout() {
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 100f;
		layout.contentWidth = 800f;
		layout.rulerLeft = 100f;
		layout.rulerWidth = 800f;
		layout.rulerTop = 20f;
		layout.rulerHeight = 36f;
		return layout;
	}

	private static TimelineViewState sampleView() {
		TimelineViewState view = new TimelineViewState();
		view.setZoom(20f); // 20 px/sec
		view.setViewStartTimeSeconds(0.0);
		view.setViewEndTimeSeconds(40.0);
		return view;
	}

	@Test
	void loopInAndOutDragClampAndMaintainMinimumSpan() {
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setLoopInSeconds(2.0);
		toolbar.setLoopOutSeconds(5.0);
		InteractionState state = new InteractionState();
		TimelineClock clock = new TimelineClock();
		clock.setDurationSeconds(30.0);

		state.setMode(InteractionMode.LOOP_IN_DRAG);
		PlayheadScrubInteraction.applyLoopInDrag(6.0, 30.0, toolbar, clock, true, state, TimelineClock::setCurrentTimeSeconds);

		assertEquals(6.0, toolbar.getLoopInSeconds(), 1e-6);
		assertEquals(6.1, toolbar.getLoopOutSeconds(), 1e-6);
		assertEquals(6.0, clock.getCurrentTimeSeconds(), 1e-6);
		assertEquals(InteractionMode.NONE, state.getMode());

		state.setMode(InteractionMode.LOOP_OUT_DRAG);
		PlayheadScrubInteraction.applyLoopOutDrag(4.0, 30.0, toolbar, clock, true, state, TimelineClock::setCurrentTimeSeconds);

		assertEquals(6.1, toolbar.getLoopOutSeconds(), 1e-6);
		assertEquals(InteractionMode.NONE, state.getMode());
	}

	@Test
	void playheadScrubClampsToTimelineDuration() {
		TimelineClock clock = new TimelineClock();
		clock.setDurationSeconds(15.0);

		PlayheadScrubInteraction.applyPlayheadScrub(-3.0, 15.0, clock, TimelineClock::setCurrentTimeSeconds);
		assertEquals(0.0, clock.getCurrentTimeSeconds(), 1e-6);

		PlayheadScrubInteraction.applyPlayheadScrub(25.0, 15.0, clock, TimelineClock::setCurrentTimeSeconds);
		assertEquals(15.0, clock.getCurrentTimeSeconds(), 1e-6);
	}

	@Test
	void markerDragCancelRevertsLiveMutationWithoutUndoEntry() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(30.0);
		TimelineMarker marker = new TimelineMarker("m1", 4.0, "Drop", MarkerType.GENERIC);
		timeline.addMarker(marker);
		TimelineEditor editor = new TimelineEditor(timeline, new MusicPlayer());
		InteractionState state = new InteractionState();
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		TimelineViewState view = sampleView();
		TimelineLayout layout = sampleLayout();

		PlayheadScrubInteraction.beginMarkerDrag(state, marker, 180f, 30f);
		assertEquals(InteractionMode.MARKER_DRAG, state.getMode());

		// Live drag to 10.0s (mx = 100 + 10*20 = 300)
		PlayheadScrubInteraction.updateMarkerDrag(
			timeline, editor, view, state, toolbar, editor.getClock(), layout, 30.0,
			300f, false, false, () -> {}, TimelineClock::setCurrentTimeSeconds
		);
		assertEquals(10.0, timeline.getMarkers().getFirst().getTimeSeconds(), 1e-6);

		// Cancel via Esc / lost focus
		AtomicBoolean cancelCalled = new AtomicBoolean(false);
		PlayheadScrubInteraction.updateMarkerDrag(
			timeline, editor, view, state, toolbar, editor.getClock(), layout, 30.0,
			300f, true, false,
			() -> {
				cancelCalled.set(true);
				TimelineGestureLifecycle.cancelLiveDocumentPreview(
					timeline, state, null, null, null, null, null, null
				);
			},
			TimelineClock::setCurrentTimeSeconds
		);

		assertTrue(cancelCalled.get());
		assertEquals(4.0, timeline.getMarkers().getFirst().getTimeSeconds(), 1e-6);
		assertEquals(InteractionMode.NONE, state.getMode());
		assertFalse(editor.getCommandManager().canUndo());
	}

	@Test
	void markerDragReleaseCommitsUndoableMoveCommand() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(30.0);
		TimelineMarker marker = new TimelineMarker("m1", 4.0, "Drop", MarkerType.GENERIC);
		timeline.addMarker(marker);
		TimelineEditor editor = new TimelineEditor(timeline, new MusicPlayer());
		InteractionState state = new InteractionState();
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		TimelineViewState view = sampleView();
		TimelineLayout layout = sampleLayout();

		PlayheadScrubInteraction.beginMarkerDrag(state, marker, 180f, 30f);
		PlayheadScrubInteraction.updateMarkerDrag(
			timeline, editor, view, state, toolbar, editor.getClock(), layout, 30.0,
			300f, false, true, () -> {}, TimelineClock::setCurrentTimeSeconds
		);

		assertEquals(10.0, timeline.getMarkers().getFirst().getTimeSeconds(), 1e-6);
		assertEquals(InteractionMode.NONE, state.getMode());
		assertTrue(editor.getCommandManager().canUndo());

		editor.getCommandManager().undo();
		assertEquals(4.0, timeline.getMarkers().getFirst().getTimeSeconds(), 1e-6);
	}

	private static ChoreographyPlan twoSectionPlan() {
		return new ChoreographyPlan(
			List.of(
				new ChoreographyPlan.SectionPlan(0.0, 12.0, SectionType.INTRO, "intro"),
				new ChoreographyPlan.SectionPlan(12.0, 32.0, SectionType.DROP, "drop")
			),
			List.of(new ChoreographyPlan.StageRoleAssignment("low", "stage-kick")),
			List.of(new ChoreographyPlan.MotionPhrase(
				1.0, "kick", "low", 0.6f, "bounce", 0.5, true, 4f, 0)),
			List.of(),
			List.of(),
			DensityCurve.uniform(1.0)
		);
	}

	private static TimelineMarker requireMarker(Timeline timeline, String id) {
		return timeline.getMarkers().stream()
			.filter(m -> id.equals(m.getId()))
			.findFirst()
			.orElseThrow(() -> new AssertionError("missing marker " + id));
	}

	@Test
	void sectionBoundaryDragCancelRestoresOriginalStartTime() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(32.0);
		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(
				new ChoreographyPlan.SectionPlan(0.0, 12.0, SectionType.INTRO, "intro"),
				new ChoreographyPlan.SectionPlan(12.0, 32.0, SectionType.DROP, "drop")
			),
			List.of(),
			List.of(),
			List.of(),
			List.of(),
			DensityCurve.uniform(1.0)
		);
		ChoreographyPlanStore.save(timeline, plan, null);
		// BB-331: real SECTION marker at the boundary — preview must not move it
		assertTrue(timeline.addMarker(new TimelineMarker("sec-drop", 12.0, "Drop", MarkerType.SECTION)));

		InteractionState state = new InteractionState();
		TimelineViewState view = sampleView();
		TimelineLayout layout = sampleLayout();

		SectionBoundaryInteraction.begin(timeline, state, 1);
		assertEquals(InteractionMode.SECTION_BOUNDARY_DRAG, state.getMode());
		assertTrue(TimelineGestureLifecycle.isLiveDocumentPreview(state.getMode()));

		// BB-328: drag updates preview only — authoritative Plan stays at 12.0s
		SectionBoundaryInteraction.update(timeline, null, view, state, layout, 420f, false, false);
		ChoreographyPlan during = ChoreographyPlanStore.loadPlan(timeline);
		assertNotNull(during);
		assertEquals(12.0, during.sections().get(1).startSeconds(), 1e-6);
		assertEquals(16.0, state.getSectionBoundaryPreviewSeconds(), 1e-6);
		assertEquals(12.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);

		// Cancel via Esc / focus loss -> Plan + markers unchanged, gesture cleared
		SectionBoundaryInteraction.update(timeline, null, view, state, layout, 420f, true, false);
		ChoreographyPlan restored = ChoreographyPlanStore.loadPlan(timeline);
		assertNotNull(restored);
		assertEquals(12.0, restored.sections().get(1).startSeconds(), 1e-6);
		assertEquals(12.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
		assertEquals(InteractionMode.NONE, state.getMode());
	}

	@Test
	void sectionBoundaryCompileFailureRestoresPreCompileDocument() {
		// BB-301 / R3-05 / BB-328: DocumentSnapshotCommand restore via production entry.
		ChoreographyPlan plan = twoSectionPlan();

		Timeline probe = Timeline.createDefault();
		probe.setDurationSeconds(32.0);
		ChoreographyPlanCompiler.armCompileAllFailureAfterAnimationsForTest();
		assertThrows(IllegalStateException.class, () ->
			ChoreographyPlanCompiler.compileAll(probe, plan, ChoreographyCompileOptions.smartAutoMap()));
		assertFalse(probe.getAutoAnimationEvents().isEmpty(),
			"inject point is after animations — partial writes must exist without restore");

		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(32.0);
		ChoreographyPlanStore.save(timeline, plan, null);
		assertTrue(timeline.addMarker(new TimelineMarker("sec-drop", 12.0, "Drop", MarkerType.SECTION)));
		assertTrue(timeline.getAutoAnimationEvents().isEmpty());

		ChoreographyPlanCompiler.armCompileAllFailureAfterAnimationsForTest();
		IllegalStateException failure = assertThrows(IllegalStateException.class, () ->
			SectionBoundaryInteraction.recompileWithDocumentSnapshot(timeline, plan));
		assertEquals("injected compileAll failure after animations", failure.getMessage());
		assertTrue(timeline.getAutoAnimationEvents().isEmpty(),
			"snapshot restore must clear partial compile writes");
		assertEquals(32.0, timeline.getDurationSeconds(), 1e-9);
		assertEquals(12.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
	}

	@Test
	void sectionBoundaryCommitIsOneUndoAndRedoRestores() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(32.0);
		ChoreographyPlan plan = twoSectionPlan();
		ChoreographyPlanStore.save(timeline, plan, null);
		assertTrue(timeline.addMarker(new TimelineMarker("sec-drop", 12.0, "Drop", MarkerType.SECTION)));
		assertTrue(timeline.addMarker(new TimelineMarker("cue-generic", 5.0, "Cue", MarkerType.GENERIC)));
		ChoreographyPlanCompiler.compileAll(timeline, plan, ChoreographyCompileOptions.smartAutoMap());

		TimelineEditor editor = new TimelineEditor(timeline);
		int undoBefore = editor.getCommandManager().undoCount();
		Object beforePlan = timeline.getMetadata(ChoreographyPlanStore.KEY_PLAN);

		SectionBoundaryInteraction.commitBoundaryRecompile(
			timeline, editor, plan, 1, 12.0, 16.0);

		assertEquals(undoBefore + 1, editor.getCommandManager().undoCount());
		ChoreographyPlan after = ChoreographyPlanStore.loadPlan(timeline);
		assertNotNull(after);
		assertEquals(16.0, after.sections().get(1).startSeconds(), 1e-6);
		assertEquals(16.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
		assertEquals(5.0, requireMarker(timeline, "cue-generic").getTimeSeconds(), 1e-6);

		editor.getCommandManager().undo();
		assertEquals(beforePlan, timeline.getMetadata(ChoreographyPlanStore.KEY_PLAN));
		assertEquals(12.0, ChoreographyPlanStore.loadPlan(timeline).sections().get(1).startSeconds(), 1e-6);
		assertEquals(12.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
		assertEquals(5.0, requireMarker(timeline, "cue-generic").getTimeSeconds(), 1e-6);

		editor.getCommandManager().redo();
		assertEquals(16.0, ChoreographyPlanStore.loadPlan(timeline).sections().get(1).startSeconds(), 1e-6);
		assertEquals(16.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
		assertEquals(5.0, requireMarker(timeline, "cue-generic").getTimeSeconds(), 1e-6);
	}

	@Test
	void sectionBoundaryCommitFailureKeepsUndoHistoryClean() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(32.0);
		ChoreographyPlan plan = twoSectionPlan();
		ChoreographyPlanStore.save(timeline, plan, null);
		assertTrue(timeline.addMarker(new TimelineMarker("sec-drop", 12.0, "Drop", MarkerType.SECTION)));
		assertTrue(timeline.addMarker(new TimelineMarker("cue-generic", 5.0, "Cue", MarkerType.GENERIC)));
		TimelineEditor editor = new TimelineEditor(timeline);
		int undoBefore = editor.getCommandManager().undoCount();

		ChoreographyPlanCompiler.armCompileAllFailureAfterAnimationsForTest();
		assertThrows(IllegalStateException.class, () ->
			SectionBoundaryInteraction.commitBoundaryRecompile(
				timeline, editor, plan, 1, 12.0, 16.0));

		assertEquals(12.0, ChoreographyPlanStore.loadPlan(timeline).sections().get(1).startSeconds(), 1e-6);
		assertEquals(12.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
		assertEquals(5.0, requireMarker(timeline, "cue-generic").getTimeSeconds(), 1e-6);
		assertEquals(undoBefore, editor.getCommandManager().undoCount());
		assertFalse(editor.getCommandManager().isHistoryCorrupt());
	}

	@Test
	void sectionBoundaryCommitCollisionUndoRestoresFullMarkerList() {
		// BB-331: projecting 12→16 replaces the SECTION already at 16; Undo must restore both.
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(32.0);
		ChoreographyPlan plan = twoSectionPlan();
		ChoreographyPlanStore.save(timeline, plan, null);
		assertTrue(timeline.addMarker(new TimelineMarker("sec-at-12", 12.0, "Drop", MarkerType.SECTION)));
		assertTrue(timeline.addMarker(new TimelineMarker("sec-at-16", 16.0, "Later", MarkerType.SECTION)));
		assertEquals(2, timeline.getMarkers().stream()
			.filter(m -> m.getType() == MarkerType.SECTION).count());
		ChoreographyPlanCompiler.compileAll(timeline, plan, ChoreographyCompileOptions.smartAutoMap());

		TimelineEditor editor = new TimelineEditor(timeline);
		SectionBoundaryInteraction.commitBoundaryRecompile(
			timeline, editor, plan, 1, 12.0, 16.0);

		assertEquals(16.0, requireMarker(timeline, "sec-at-12").getTimeSeconds(), 1e-6);
		assertTrue(timeline.getMarkers().stream().noneMatch(m -> "sec-at-16".equals(m.getId())),
			"collision replace should drop the occupant SECTION at 16s");

		editor.getCommandManager().undo();
		assertEquals(12.0, requireMarker(timeline, "sec-at-12").getTimeSeconds(), 1e-6);
		assertEquals(16.0, requireMarker(timeline, "sec-at-16").getTimeSeconds(), 1e-6);
		assertEquals(2, timeline.getMarkers().stream()
			.filter(m -> m.getType() == MarkerType.SECTION).count());
		assertEquals(12.0, ChoreographyPlanStore.loadPlan(timeline).sections().get(1).startSeconds(), 1e-6);
	}

	@Test
	void generationDocumentSnapshotSameContentDetectsMarkerOnlyDiff() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(32.0);
		assertTrue(timeline.addMarker(new TimelineMarker("sec-drop", 12.0, "Drop", MarkerType.SECTION)));

		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, null);
		assertTrue(timeline.replaceMarker(
			requireMarker(timeline, "sec-drop").withTimeSeconds(16.0, true)));
		GenerationDocumentSnapshot after = GenerationDocumentSnapshot.capture(timeline, null);

		assertTrue(before.sameDocumentContent(before));
		assertFalse(before.sameDocumentContent(after),
			"marker-only move must fail sameDocumentContent (BB-331)");

		assertTrue(before.restore(timeline, null));
		assertEquals(12.0, requireMarker(timeline, "sec-drop").getTimeSeconds(), 1e-6);
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, null)));
	}

	@Test
	void zoomWheelUpdatesZoomAndViewEndTime() {
		TimelineViewState view = sampleView();
		TimelineLayout layout = sampleLayout();
		float beforeZoom = view.getZoom();

		PlayheadScrubInteraction.applyZoomWheel(view, layout, 300f, 1.0f);

		assertTrue(view.getZoom() > beforeZoom);
		assertEquals(view.screenToTime(layout.contentWidth), view.getViewEndTimeSeconds(), 1e-6);
	}
}
