package com.beatblock.client.export;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.CameraKeyframe;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.TimelineDiagnostic;
import com.beatblock.timeline.playback.TimelineDiagnosticSeverity;
import com.beatblock.timeline.playback.TimelineValidator;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportPreflightTest {

	@TempDir
	Path tempDir;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	private static VideoExportPreflight.Status evaluateTimeline(Timeline timeline, BlockAnimationEngine engine) {
		return VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, engine, null,
			true, null, 0.0, 1.0, 1920, 1080, 60,
			false, true
		));
	}

	@Test
	void defaultTimelineIsReadyForStrictExport() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		var status = evaluateTimeline(timeline, null);
		assertTrue(status.readyForStrictExport());
		assertTrue(status.canExport());
		assertEquals(0, status.errorCount());
		assertTrue(status.compiledSnapshot() != null);
		assertTrue(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
	}

	@Test
	void missingAnimationPresetBlocksExportPreflight() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		timeline.addAutoAnimationEvent(event("x", 1.0, "NoSuchPreset", "t"));

		var status = evaluateTimeline(timeline, engine);
		assertFalse(status.readyForStrictExport());
		assertFalse(status.canExport());
		assertTrue(status.errorCount() >= 1);
		assertTrue(status.compiledSnapshot() == null);
		assertTrue(TimelineValidator.validate(timeline, engine).hasErrors());
	}

	@Test
	void missingStageObjectIsElevatedToCannotExport() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		String animId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		timeline.addAutoAnimationEvent(event("ev", 1.0, animId, "tower"));

		Path out = tempDir.resolve("out.mp4");
		var status = VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, engine, null,
			true, out.toString(), 0, 5, 1920, 1080, 60,
			false, true
		));
		assertFalse(status.canExport());
		assertTrue(status.compiledSnapshot() == null);
		assertTrue(status.blockerMessages().stream().anyMatch(m -> m.contains("tower")));
	}

	@Test
	void readyStatusUsesStrictCompileGateNotValidatorOnly() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		Path out = tempDir.resolve("ok.mp4");
		var status = VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, null, null,
			true, out.toString(), 0, 5, 1920, 1080, 60,
			false, true
		));
		assertTrue(status.canExport());
		assertNotNull(status.compiledSnapshot());
		assertEquals(timeline.getDocumentGeneration(), status.compiledSnapshot().sourceDocumentGeneration());
	}

	@Test
	void cameraEditInvalidatesPreflightSnapshotWithoutStageGenerationChange() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		var status = evaluateTimeline(timeline, null);
		assertNotNull(status.compiledSnapshot());
		int stageGeneration = timeline.getStageEventsGeneration();
		long documentGeneration = timeline.getDocumentGeneration();
		assertTrue(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));

		timeline.addCameraKeyframe(new CameraKeyframe(2.0));

		assertEquals(stageGeneration, timeline.getStageEventsGeneration());
		assertTrue(timeline.getDocumentGeneration() > documentGeneration);
		assertFalse(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
	}

	@Test
	void snapshotFreshnessIncludesProjectIdentity() {
		Timeline projectA = Timeline.createDefault();
		projectA.setMetadata("projectId", "project-a");
		projectA.setDurationSeconds(10);
		Timeline projectB = Timeline.createDefault();
		projectB.setMetadata("projectId", "project-b");
		projectB.setDurationSeconds(10);
		assertEquals(projectA.getDocumentGeneration(), projectB.getDocumentGeneration());

		var snapshot = evaluateTimeline(projectA, null).compiledSnapshot();

		assertNotNull(snapshot);
		assertTrue(VideoExportPreflight.isSnapshotCurrent(snapshot, projectA));
		assertFalse(VideoExportPreflight.isSnapshotCurrent(snapshot, projectB));
	}

	@Test
	void requestCacheKeyTracksIdentityAndDocumentGeneration() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("projectId", "project-a");
		var request = new VideoExportPreflight.Request(
			timeline, null, null, true, null, 0, 5, 1920, 1080, 60, false, true
		);
		String initial = request.cacheKey();

		timeline.setMetadata("projectId", "project-b");
		String changedIdentity = request.cacheKey();
		timeline.bumpDocumentGeneration();
		String changedGeneration = request.cacheKey();

		assertFalse(initial.equals(changedIdentity));
		assertFalse(changedIdentity.equals(changedGeneration));
	}

	@Test
	void exactExportTimeRangeHasDistinctCacheKey() {
		Timeline timeline = Timeline.createDefault();
		var a = new VideoExportPreflight.Request(
			timeline, null, null, true, null, 1.000, 2.0, 1920, 1080, 60, false, true);
		var b = new VideoExportPreflight.Request(
			timeline, null, null, true, null, 1.0005, 2.0, 1920, 1080, 60, false, true);
		assertFalse(a.cacheKey().equals(b.cacheKey()));
	}

	@Test
	void runtimeMetadataDoesNotInvalidateCompiledProgram() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		var status = evaluateTimeline(timeline, null);
		assertNotNull(status.compiledSnapshot());
		assertTrue(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
		timeline.setMetadata("activeAudioClipId", "clip-runtime");
		assertTrue(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
	}

	@Test
	void actualBuildLayerCaptureInvalidatesSnapshot() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var layers = engine.getBuildLayerManager();
		var layer = layers.createFromSelection("Capture", List.of(new BlockPos(0, 64, 0)));
		var status = VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, engine, layers, true, null, 0, 5, 1920, 1080, 60, false, true));
		assertNotNull(status.compiledSnapshot());
		assertTrue(VideoExportPreflight.isSnapshotCurrent(
			status.compiledSnapshot(), timeline, engine, layers));
		layers.applyCaptureMutationForTests(layer, Map.of(
			new BlockPos(0, 64, 0), Blocks.STONE.getDefaultState()));
		assertFalse(VideoExportPreflight.isSnapshotCurrent(
			status.compiledSnapshot(), timeline, engine, layers));
	}

	@Test
	void preflightCacheInvalidatesOnStageObjectChange() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var layers = engine.getBuildLayerManager();
		var request = new VideoExportPreflight.Request(
			timeline, engine, layers, true, null, 0, 5, 1920, 1080, 60, false, true);
		String before = request.cacheKey();
		engine.getStageObjectSystem().register(
			StageObjectSystem.fromBlocks("s1", "Stage", List.of(new BlockPos(1, 64, 0))));
		assertFalse(before.equals(request.cacheKey()));
	}

	@Test
	void trackRemovalInvalidatesCompiledSnapshot() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		var status = evaluateTimeline(timeline, null);
		assertNotNull(status.compiledSnapshot());
		assertTrue(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
		assertTrue(timeline.removeTrack(Timeline.TRACK_ID_CAMERA));
		assertFalse(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
	}

	@Test
	void cameraEditInvalidatesCompiledSnapshot() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		var status = evaluateTimeline(timeline, null);
		assertTrue(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
		timeline.addCameraKeyframe(new CameraKeyframe(1.5));
		assertFalse(VideoExportPreflight.isSnapshotCurrent(status.compiledSnapshot(), timeline));
	}

	@Test
	void projectSwitchCannotReusePreviousSnapshot() {
		Timeline projectA = Timeline.createDefault();
		projectA.setMetadata("projectId", "a");
		projectA.setDurationSeconds(8);
		Timeline projectB = Timeline.createDefault();
		projectB.setMetadata("projectId", "b");
		projectB.setDurationSeconds(8);
		var snapshot = evaluateTimeline(projectA, null).compiledSnapshot();
		assertNotNull(snapshot);
		assertFalse(VideoExportPreflight.isSnapshotCurrent(snapshot, projectB));
	}

	@Test
	void ffmpegMissingAndInvalidRangeBlock() throws Exception {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		Path out = tempDir.resolve("clip.mp4");
		var status = VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, null, null,
			false, out.toString(), 5, 1, 1920, 1080, 60,
			false, true
		));
		assertFalse(status.canExport());
		assertTrue(status.blockers().stream().anyMatch(f -> "ffmpeg_missing".equals(f.id())));
		assertTrue(status.blockers().stream().anyMatch(f -> "invalid_range".equals(f.id())));
	}

	@Test
	void outputCollisionIsNoticeNotBlocker() throws Exception {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		Path out = tempDir.resolve("exists.mp4");
		Files.writeString(out, "old");
		var status = VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, null, null,
			true, out.toString(), 0, 2, 1280, 720, 30,
			false, true
		));
		assertTrue(status.canExport());
		assertTrue(status.notices().stream().anyMatch(f -> "output_collision".equals(f.id())));
		assertTrue(status.notices().stream().anyMatch(f -> "disk_estimate".equals(f.id())));
	}

	@Test
	void formatMissingStageObjectLabel() {
		String label = VideoExportPreflight.formatTimelineFinding(new TimelineDiagnostic(
			TimelineValidator.RULE_MISSING_STAGE_OBJECT,
			TimelineDiagnosticSeverity.WARNING,
			"Event ev targets missing RuntimeStageObject \"tower\"",
			"ev",
			1.0,
			null
		));
		assertTrue(label.contains("tower"));
	}

	@Test
	void audioExportCannotSilentlyIgnoreEditedSourceRange() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		var clip = com.beatblock.timeline.TimelineOperations.addClip(
			timeline, Timeline.TRACK_ID_AUDIO, 0.0, 5.0);
		timeline.setMetadata("clipAudioPath_" + clip.getId(), "C:/music/song.wav");
		com.beatblock.timeline.rendering.TimelineAudioBindingSupport.setSourceStartSeconds(
			timeline, clip.getId(), 2.0);

		Path out = tempDir.resolve("edited-audio.mp4");
		var status = VideoExportPreflight.evaluate(new VideoExportPreflight.Request(
			timeline, null, null,
			true, out.toString(), 0, 5, 1920, 1080, 60,
			true, true
		));
		assertFalse(status.canExport());
		assertTrue(status.blockers().stream().anyMatch(f -> "edited_audio_unsupported".equals(f.id())));
		assertTrue(VideoExportPreflight.hasUnsupportedEditedAudio(timeline));
	}

	private static TimelineAnimationEvent event(String id, double time, String animId, String target) {
		return new TimelineAnimationEvent(
			id, time, 1.0, animId, target, 1f,
			Map.of("animationType", animId, "targetObject", target, "durationSeconds", 1.0));
	}
}
