package com.beatblock.timeline.playback;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CreateCameraClipCommand;
import com.beatblock.timeline.editing.CameraClipEditPolicy;
import com.beatblock.timeline.interaction.DragController;
import com.beatblock.timeline.interaction.TimelineCameraClipResizeHandler;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ee253aCameraOverlapTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@TempDir
	Path tempDir;

	@Test
	void touchingClipsAreLegalAndHandOffAtBoundary() {
		Timeline timeline = Timeline.createDefault();
		var camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip first = TimelineOperations.addClip(camera, 0.0, 5.0);
		Clip second = TimelineOperations.addClip(camera, 5.0, 10.0);
		TimelineOperations.addEvent(first, 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 1.0, "y", 2.0, "z", 3.0));
		TimelineOperations.addEvent(second, 5.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 9.0, "y", 8.0, "z", 7.0));

		TimelineValidationReport report = TimelineValidator.validate(timeline);
		assertTrue(report.problems().stream().noneMatch(d ->
			TimelineValidator.RULE_CAMERA_CLIP_OVERLAP.equals(d.ruleId())));

		var before = TimelineCameraEvaluator.evaluate(timeline, 4.999, Vec3d.ZERO, 0f, 0f);
		var at = TimelineCameraEvaluator.evaluate(timeline, 5.0, Vec3d.ZERO, 0f, 0f);
		assertNotNull(before);
		assertNotNull(at);
		assertEquals(1.0, before.position().x, 1e-6);
		assertEquals(9.0, at.position().x, 1e-6);

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
		var compiled = TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 5.0, Vec3d.ZERO, 0f, 0f);
		assertNotNull(compiled);
		assertEquals(9.0, compiled.position().x, 1e-6);
	}

	@Test
	void overlapIsFatalAndBlocksCompileWithoutRewritingClips() {
		Timeline timeline = overlappingTimeline();
		TimelineValidationReport report = TimelineValidator.validate(timeline);
		assertTrue(report.problems().stream().anyMatch(d ->
			TimelineValidator.RULE_CAMERA_CLIP_OVERLAP.equals(d.ruleId()) && d.isFatal()));
		assertEquals(2, timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().size());
		org.junit.jupiter.api.Assertions.assertThrows(
			TimelineCompilationException.class, () -> TimelineCompiler.compile(timeline));
	}

	@Test
	void dragPreviewMayCrossNeighborAndMarksOverlapIllegalForCommit() {
		Timeline timeline = Timeline.createDefault();
		var camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip parked = TimelineOperations.addClip(camera, 8.0, 12.0);
		Clip moving = TimelineOperations.addClip(camera, 0.0, 3.0);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		// Preview into the parked clip. Commit path must refuse this; parked stays put.
		DragController.dragClip(
			timeline, Timeline.TRACK_ID_CAMERA, moving.getId(),
			6.0, 0.0, 0.0, 3.0, toolbar, view, null);
		assertEquals(6.0, moving.getStartTimeSeconds(), 1e-6);
		assertEquals(9.0, moving.getEndTimeSeconds(), 1e-6);
		assertFalse(CameraClipEditPolicy.isProposedBoundsLegal(
			camera, moving.getId(), moving.getStartTimeSeconds(), moving.getEndTimeSeconds()));
		assertEquals(8.0, parked.getStartTimeSeconds(), 1e-9);
		assertEquals(12.0, parked.getEndTimeSeconds(), 1e-9);
	}

	@Test
	void dragPreviewCanJumpIntoLegalGapPastNeighbor() {
		Timeline timeline = Timeline.createDefault();
		var camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip parked = TimelineOperations.addClip(camera, 4.0, 7.0);
		Clip moving = TimelineOperations.addClip(camera, 0.0, 2.0);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		DragController.dragClip(
			timeline, Timeline.TRACK_ID_CAMERA, moving.getId(),
			8.0, 0.0, 0.0, 2.0, toolbar, view, null);
		assertEquals(8.0, moving.getStartTimeSeconds(), 1e-6);
		assertEquals(10.0, moving.getEndTimeSeconds(), 1e-6);
		assertTrue(CameraClipEditPolicy.isProposedBoundsLegal(
			camera, moving.getId(), moving.getStartTimeSeconds(), moving.getEndTimeSeconds()));
		assertEquals(4.0, parked.getStartTimeSeconds(), 1e-9);
		assertEquals(7.0, parked.getEndTimeSeconds(), 1e-9);
	}

	@Test
	void resizeStopsAtNeighbor() {
		Timeline timeline = Timeline.createDefault();
		var camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip left = TimelineOperations.addClip(camera, 0.0, 4.0);
		TimelineOperations.addClip(camera, 6.0, 10.0);
		var session = TimelineCameraClipResizeHandler.beginSession(timeline, left, left.getId());
		InteractionState state = new InteractionState();
		state.setActiveClipId(left.getId());
		state.setResizeLeft(false);
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;
		layout.contentWidth = 2000f;
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = view.timeToScreen(9.0);
		TimelineCameraClipResizeHandler.applyDuringDrag(timeline, session, state, view, toolbar, layout, mx);
		assertEquals(6.0, left.getEndTimeSeconds(), 1e-6);
	}

	@Test
	void createCommandRefusesOverlapAndLeavesNoClip() {
		Timeline timeline = Timeline.createDefault();
		TimelineOperations.addClip(timeline.getTrack(Timeline.TRACK_ID_CAMERA), 0.0, 4.0);
		CreateCameraClipCommand command = new CreateCameraClipCommand(timeline, tl ->
			TimelineOperations.addClip(tl.getTrack(Timeline.TRACK_ID_CAMERA), 2.0, 6.0));
		assertFalse(new CommandManager().execute(command));
		assertFalse(command.wasApplied());
		assertEquals(1, timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().size());
	}

	@Test
	void overlappingLegacyProjectSurvivesOscRoundTrip() throws Exception {
		Timeline timeline = overlappingTimeline();
		Path file = tempDir.resolve("overlap.osc");
		OscProjectStore.save(file, timeline);
		Timeline restored = Timeline.createDefault();
		OscProjectStore.load(file, null, restored);
		var clips = restored.getTrack(Timeline.TRACK_ID_CAMERA).getClips();
		assertEquals(2, clips.size());
		assertTrue(clips.stream().anyMatch(c -> c.getStartTimeSeconds() == 0.0 && c.getEndTimeSeconds() == 6.0));
		assertTrue(clips.stream().anyMatch(c -> c.getStartTimeSeconds() == 4.0 && c.getEndTimeSeconds() == 8.0));
		TimelineValidationReport report = TimelineValidator.validate(restored);
		assertTrue(report.problems().stream().anyMatch(d ->
			TimelineValidator.RULE_CAMERA_CLIP_OVERLAP.equals(d.ruleId())));
	}

	@Test
	void gapSamplingStaysEmpty() {
		Timeline timeline = Timeline.createDefault();
		var camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip first = TimelineOperations.addClip(camera, 0.0, 2.0);
		Clip second = TimelineOperations.addClip(camera, 4.0, 6.0);
		TimelineOperations.addEvent(first, 0.0, EventType.CAMERA_KEYFRAME, Map.of("x", 1.0, "y", 1.0, "z", 1.0));
		TimelineOperations.addEvent(second, 4.0, EventType.CAMERA_KEYFRAME, Map.of("x", 2.0, "y", 2.0, "z", 2.0));
		assertNull(TimelineCameraEvaluator.evaluate(timeline, 3.0, Vec3d.ZERO, 0f, 0f));
	}

	private static Timeline overlappingTimeline() {
		Timeline timeline = Timeline.createDefault();
		var camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip a = TimelineOperations.addClip(camera, 0.0, 6.0);
		Clip b = TimelineOperations.addClip(camera, 4.0, 8.0);
		TimelineOperations.addEvent(a, 0.0, EventType.CAMERA_KEYFRAME, Map.of("x", 1.0, "y", 1.0, "z", 1.0));
		TimelineOperations.addEvent(b, 4.0, EventType.CAMERA_KEYFRAME, Map.of("x", 2.0, "y", 2.0, "z", 2.0));
		return timeline;
	}

}
