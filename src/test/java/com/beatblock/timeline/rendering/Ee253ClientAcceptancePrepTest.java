package com.beatblock.timeline.rendering;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.project.ProjectRuntimeResetService;
import com.beatblock.timeline.project.ProjectSessionController;
import com.beatblock.timeline.project.ProjectSessionState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.3 leftover lifecycle and typed-session scope checks.
 * Minecraft client frames remain NOT MEASURED.
 */
@WithBeatBlockContext
class Ee253ClientAcceptancePrepTest {

	@BeforeEach
	void resetSession() {
		ProjectSessionState.resetForTests();
	}

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
		ProjectSessionState.resetForTests();
	}

	@Test
	void prepareFrameNullReleasesCameraCache() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		TimelineRenderer renderer = new TimelineRenderer();
		renderer.prepareFrame(timeline);
		renderer.cachedCameraKeyframes(clip);
		assertEquals(1, renderer.cameraKeyframeCacheSize());
		renderer.prepareFrame(null);
		assertEquals(0, renderer.cameraKeyframeCacheSize());
	}

	@Test
	void openProjectAndCloseUiUseTheRealSessionPath(@TempDir Path tempDir) throws Exception {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		ProjectSessionController controller = new ProjectSessionController(
			() -> timeline,
			() -> editor,
			() -> null,
			() -> null,
			() -> null
		);
		ProjectSessionState.get().bindFromTimeline(timeline);

		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		editor.prepareRenderCaches();
		editor.cachedCameraKeyframes(clip);
		assertEquals(1, editor.cameraKeyframeCacheSize());

		Path opened = tempDir.resolve("camera-vfx.osc");
		java.nio.file.Files.copy(
			Path.of("src/test/resources/projects/camera-vfx.osc"),
			opened);
		assertTrue(controller.openProject(opened.toString()).ok());
		assertEquals(0, editor.cameraKeyframeCacheSize());

		editor.prepareRenderCaches();
		Clip live = timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().get(0);
		editor.cachedCameraKeyframes(live);
		assertEquals(1, editor.cameraKeyframeCacheSize());

		CommandManager commands = editor.getCommandManager();
		com.beatblock.timeline.TimelineEvent key = null;
		for (com.beatblock.timeline.TimelineEvent event : live.getEvents()) {
			if (event.getType() == EventType.CAMERA_KEYFRAME) {
				key = event;
				break;
			}
		}
		assertTrue(key != null);
		assertTrue(commands.execute(new com.beatblock.timeline.command.MoveEventCommand(
			timeline,
			Timeline.TRACK_ID_CAMERA,
			live.getId(),
			key.getId(),
			key.getTimeSeconds(),
			key.getTimeSeconds() + 0.25)));
		assertEquals(1, commands.undoCount());

		controller.closeBeatBlock(() -> {});
		assertEquals(0, editor.cameraKeyframeCacheSize());
		assertEquals(1, commands.undoCount());
		editor.shutdown();
	}

	@Test
	void typedSessionCountsUndrawnFramesAsZeroAndReportsDrawnFrames() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);

		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.CAMERA_CLIP, 3, 3, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();

		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 10, 4, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();

		String report = TimelinePerfSampler.exportReport();
		assertTrue(report.contains("typedSessionScope=all sampled frames, including undrawn rows counted as zero"));
		assertTrue(report.contains("totalFrames=2"));
		assertTrue(report.contains("cameraClipDrawnFrames=1"));
		assertTrue(report.contains("featureDrawnFrames=1"));
		assertTrue(report.contains("animationDrawnFrames=0"));
		assertTrue(report.contains(
			"cameraClipCandidateCount.session.samples=2 min=0 mean=1.0"));
		assertTrue(report.contains("cameraClipDrawn.last=false"));
	}

	@Test
	void closeUiKeepsUndoHistory() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		assertTrue(commands.execute(new com.beatblock.timeline.command.AddCameraKeyframeCommand(
			timeline, clip.getId(), 1.0, Map.of())));
		assertEquals(1, commands.undoCount());

		new ProjectRuntimeResetService(() -> editor).reset(ProjectRuntimeResetService.Mode.CLOSE_UI);
		assertEquals(1, commands.undoCount());
		editor.shutdown();
	}
}
