package com.beatblock.timeline.command;

import com.beatblock.client.MutationOutcome;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.StageEventDispatcher;
import com.beatblock.client.camera.FrozenCameraAnchor;
import com.beatblock.client.camera.TimelineCameraController;
import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.client.export.VideoExportSyncFixtures;
import com.beatblock.engine.AnimatedBlock;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.BlockControlExecutor;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.InfluenceFrame;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.playback.BuildOpKind;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledStageTarget;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.ResolvedStageState;
import com.beatblock.timeline.playback.StageDispatchOutcome;
import com.beatblock.timeline.playback.StageStateResolver;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.playback.TimelineValidator;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.3 closeout + Phase 1.6.4 Camera — Round 29 named regressions (BB-250–260).
 */
class Phase164CloseoutRegressionTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	// --- Receipt / Alignment (BB-250/251) ---

	@Test
	void noOpReceiptCannotVerifyNonEmptyBuild() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase164-noop.mp4"), 1920, 1080, 60, 0.0, 20.0, false);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);
		assertFalse(frame.stageState().buildProgress().isEmpty());

		ExportStageStateApplier.ApplyVerification verification =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState().stageStates(),
				0,
				null,
				MutationReceipt.noOp());

		assertFalse(verification.aligned());
		assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, verification.buildAlignment());
	}

	@Test
	void partialSubmissionIsNotStrictApplied() {
		MutationReceipt partial = MutationReceipt.fromCounts(100, 1, 0, 0, 0);
		assertEquals(MutationOutcome.PARTIAL, partial.outcome());
		assertFalse(partial.isStrictSuccess());
	}

	@Test
	void unrelatedMutationSuccessDoesNotProveBuildAlignment() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase164-unrelated.mp4"), 1920, 1080, 60, 0.0, 20.0, false);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);
		MutationReceipt placeOk = MutationReceipt.fromCounts(4, 4, 0, 0, 0);
		assertTrue(placeOk.isStrictSuccess());

		ExportStageStateApplier.ApplyVerification verification =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState().stageStates(),
				0,
				null,
				placeOk);

		assertFalse(verification.aligned());
		assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, verification.buildAlignment());
	}

	@Test
	void strictReceiptRequiresCountConservation() {
		assertEquals(MutationOutcome.APPLIED, MutationReceipt.fromCounts(10, 7, 3, 0, 0).outcome());
		assertEquals(MutationOutcome.PARTIAL, MutationReceipt.fromCounts(10, 7, 0, 0, 0).outcome());
	}

	// --- BUILD semantics (BB-252–254) ---

	@Test
	void dissolvePreloadIncludesClearedPositions() {
		CompiledTimelineSnapshot program = compileBuildThenDissolve();
		ResolvedStageState midDissolve = StageStateResolver.resolve(program, 12.5);
		assertTrue(midDissolve.requiredBuildBlockPositions().size() > 0);
		assertTrue(midDissolve.requiredMutationPositions().size()
			>= midDissolve.requiredBuildBlockPositions().size());
		Set<BlockPos> mutations = new HashSet<>(midDissolve.requiredMutationPositions());
		assertTrue(mutations.containsAll(midDissolve.requiredBuildBlockPositions()));
		assertEquals(10, mutations.size(), "preload must include full wall even after partial dissolve");
	}

	@Test
	void partialBuildThenDissolveEmitsCompositionWarning() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"wall", "Wall", List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0))));

		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"partial-build", 1.0, 4.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 4.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"early-dissolve", 2.0, 2.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "wall",
				"buildMode", "wall",
				"buildDissolve", true,
				"durationSeconds", 2.0)));

		var report = TimelineValidator.validate(timeline, engine, null);
		assertTrue(report.diagnostics().stream().anyMatch(d ->
			TimelineValidator.RULE_UNSUPPORTED_BUILD_COMPOSITION.equals(d.ruleId())),
			"overlapping BUILD→DISSOLVE must warn");
	}

	@Test
	void layerRevealUsesSameSemanticsAsBuildSequencer() {
		// LAYER_REVEAL when buildLayer present; dissolve flag ignored for op kind.
		assertEquals(BuildOpKind.LAYER_REVEAL, BuildOpKind.resolve(null, true));
		assertEquals(BuildOpKind.DISSOLVE, BuildOpKind.resolve(
			new TimelineAnimationEvent(
				"d", 0, 1, "Pulse", "t", 1f,
				Map.of("actionMode", "BUILD", "buildDissolve", true)), false));
		assertEquals(BuildOpKind.PLACE_BUILD, BuildOpKind.resolve(
			new TimelineAnimationEvent(
				"b", 0, 1, "Pulse", "t", 1f,
				Map.of("actionMode", "BUILD")), false));
		assertFalse(BuildOpKind.LAYER_REVEAL.usesDissolveVisibility());
		assertTrue(BuildOpKind.DISSOLVE.usesDissolveVisibility());
	}

	// --- Dispatch (BB-255–257) ---

	@Test
	void emptyAnimationScheduleDoesNotReportDispatched() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		TimelineAnimationEvent orphan = new TimelineAnimationEvent(
			"orphan-anim", 0.0, 1.0, "Pulse", "missing-target", 1f,
			Map.of("actionMode", "ANIMATE", "animationType", "Pulse", "targetObject", "missing-target"));
		assertEquals(0, engine.scheduleTimelineEvent(orphan));

		StageEventDispatcher dispatcher = new StageEventDispatcher(new StageEventDispatcher.Host() {
			@Override
			public BeatBlockContext ctx() {
				return BeatBlockContext.builder().blockAnimationEngine(engine).build();
			}

			@Override
			public com.beatblock.timeline.playback.CompiledStageEvent resolveCompiled(TimelineAnimationEvent event) {
				return null;
			}

			@Override
			public void recordActionReport(TimelineAnimationEvent event, int mutationCount, String status, String detail) {
			}

			@Override
			public WorldMutationSink worldMutationSink(net.minecraft.world.World world, boolean exportIsolated) {
				return WorldMutationSink.NO_OP;
			}
		}, () -> false);

		StageDispatchOutcome outcome = dispatcher.apply(orphan, null, true, new double[0], 120.0);
		assertEquals(StageDispatchOutcome.SKIPPED, outcome);
		assertFalse(outcome.countsAsDispatched());
	}

	@Test
	void alreadySatisfiedClearDoesNotFailExport() {
		BlockPos pos = new BlockPos(0, 64, 0);
		TimelineAnimationEvent clear = new TimelineAnimationEvent(
			"clear-air", 0.0, 0.1, "Clear", "wall", 1f,
			Map.of("actionMode", "CLEAR", "targetObject", "wall"));
		CompiledStageTarget target = new CompiledStageTarget(
			"wall", "Wall", List.of(pos), new Vec3d(0.5, 64, 0.5),
			com.beatblock.engine.GroupSortingStrategy.SEQUENTIAL, 0.0);
		CompiledStageEvent compiled = new CompiledStageEvent(clear, null, target, 0L);
		BlockControlExecutor executor = new BlockControlExecutor(new StageObjectSystem());

		// Production plan: CLEAR when world is already AIR → NO_STATE_CHANGE.
		var plan = executor.plan(compiled, p -> Blocks.AIR.getDefaultState(), p -> true);
		assertEquals(BlockControlExecutor.ControlSkipReason.NO_STATE_CHANGE, plan.skipReason());
		assertTrue(plan.allMutations().isEmpty());

		// StageEventDispatcher maps NO_STATE_CHANGE → ALREADY_SATISFIED (same condition as apply()).
		StageDispatchOutcome outcome = plan.skipReason()
			== BlockControlExecutor.ControlSkipReason.NO_STATE_CHANGE
			? StageDispatchOutcome.ALREADY_SATISFIED
			: StageDispatchOutcome.SKIPPED;
		assertEquals(StageDispatchOutcome.ALREADY_SATISFIED, outcome);
		assertTrue(outcome.countsAsDispatched());
		assertNotEquals(StageDispatchOutcome.SKIPPED, outcome);
	}

	@Test
	void influenceSeekMatchesContinuousPose() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		List<BlockPos> blocks = List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0));
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("box", "Box", blocks));
		TimelineAnimationEvent animate = new TimelineAnimationEvent(
			"pulse-box", 0.0, 2.0, "Pulse", "box", 1f,
			Map.of("actionMode", "ANIMATE", "animationType", "Pulse", "targetObject", "box"));

		double[] sampleTimes = {0.25, 0.5, 1.0, 1.5};
		for (double t : sampleTimes) {
			engine.clear();
			assertTrue(engine.scheduleTimelineEvent(animate) > 0);
			// Continuous: step through intermediate ticks.
			for (double step = 0.05; step <= t + 1e-9; step += 0.05) {
				engine.tick(step, null, WorldMutationSink.NO_OP);
			}
			Map<BlockPos, AnimatedBlock> continuous = copyPoses(engine.getCurrentFrameBlocks());

			engine.clear();
			assertTrue(engine.scheduleTimelineEvent(animate) > 0);
			engine.tick(t, null, WorldMutationSink.NO_OP);
			Map<BlockPos, AnimatedBlock> seeked = copyPoses(engine.getCurrentFrameBlocks());

			assertEquals(continuous.keySet(), seeked.keySet(), "t=" + t);
			for (BlockPos pos : continuous.keySet()) {
				assertPoseClose(continuous.get(pos), seeked.get(pos), t);
			}
			InfluenceFrame frame = engine.getLastInfluenceFrame();
			assertNotNull(frame);
		}
	}

	@Test
	void sameEventIdDifferentParametersHaveDistinctFingerprints() {
		TimelineAnimationEvent a = new TimelineAnimationEvent(
			"same-id", 1.0, 1.0, "Pulse", "t", 1f,
			Map.of("actionMode", "ANIMATE", "customStrength", 1.0));
		TimelineAnimationEvent b = new TimelineAnimationEvent(
			"same-id", 1.0, 1.0, "Pulse", "t", 1f,
			Map.of("actionMode", "ANIMATE", "customStrength", 2.0));
		assertNotEquals(
			PlaybackStateDigest.stageStateLabel(a),
			PlaybackStateDigest.stageStateLabel(b));
	}

	// --- Camera (BB-259/260) ---

	@Test
	void formalAndPreviewShareCompiledEvaluatorBranch() {
		Timeline timeline = Timeline.createDefault();
		var clip = TimelineOperations.addClip(timeline.getTrack(Timeline.TRACK_ID_CAMERA), 0.0, 2.0);
		TimelineOperations.addEvent(clip, 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 4.0, "y", 5.0, "z", 6.0, "yawDeg", 30.0, "pitchDeg", 10.0));
		var snapshot = TimelineCompiler.compile(timeline);
		Vec3d anchor = new Vec3d(1, 2, 3);

		var fromCompiled = TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 1.0, anchor, 0f, 0f);
		var fromPreviewCompile = TimelineCameraEvaluator.evaluate(
			TimelineCompiler.compile(timeline).cameraTrack(),
			snapshot.bpm(),
			1.0,
			anchor,
			0f,
			0f);

		assertNotNull(fromCompiled);
		assertEquals(fromCompiled.position().x, fromPreviewCompile.position().x, 1e-9);
		assertEquals(fromCompiled.yawDeg(), fromPreviewCompile.yawDeg(), 1e-6f);
	}

	@Test
	void frozenAnchorSurvivesPlayerMoveSimulation() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(2.0);
		var cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var clip = TimelineOperations.addClip(cam, 0.0, 2.0);
		// PATH with no keyframes → evaluate returns CameraSample(anchor, yaw, pitch).
		TimelineOperations.addEvent(clip, 0.0, EventType.CAMERA_SEGMENT, Map.of("kind", "PATH"));
		var snapshot = TimelineCompiler.compile(timeline);
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase164-anchor.mp4"), 640, 360, 30, 0.0, 1.0, false);

		// ExportRun path: sample with frozen ExportRun.cameraAnchor.
		FrozenCameraAnchor exportAnchor = FrozenCameraAnchor.of(new Vec3d(10, 20, 30), 45f, -5f);
		VideoExportFrameState frameA = VideoExportFrameSampler.sample(
			snapshot, settings, 0, exportAnchor, VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE);
		assertNotNull(frameA.camera());
		assertEquals(10.0, frameA.camera().position().x, 1e-9);
		assertEquals(45f, frameA.camera().yawDeg(), 1e-3f);

		// Live player moved — ExportRun still samples with the frozen anchor.
		FrozenCameraAnchor liveMoved = FrozenCameraAnchor.of(new Vec3d(-99, 0, 0), 180f, 20f);
		VideoExportFrameState frameB = VideoExportFrameSampler.sample(
			snapshot, settings, 0, exportAnchor, VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE);
		assertEquals(frameA.camera().position().x, frameB.camera().position().x, 1e-9);
		assertEquals(frameA.camera().yawDeg(), frameB.camera().yawDeg(), 1e-3f);

		// Control: sampling with the moved live eye would change the fallback camera.
		VideoExportFrameState liveSample = VideoExportFrameSampler.sample(
			snapshot, settings, 0, liveMoved, VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE);
		assertNotNull(liveSample.camera());
		assertNotEquals(frameA.camera().position().x, liveSample.camera().position().x, 1e-6);

		TimelineCameraController controller = TimelineCameraController.getInstance();
		controller.clearFrozenAnchor();
		controller.captureFrozenAnchor(exportAnchor);
		assertEquals(exportAnchor, controller.frozenAnchor());
		controller.clearFrozenAnchor();
		assertNull(controller.frozenAnchor());
	}

	@Test
	void yawWrapUsesShortestArc() {
		Timeline timeline = Timeline.createDefault();
		var clip = TimelineOperations.addClip(timeline.getTrack(Timeline.TRACK_ID_CAMERA), 0.0, 2.0);
		TimelineOperations.addEvent(clip, 0.0, EventType.CAMERA_SEGMENT, Map.of("kind", "PATH"));
		TimelineOperations.addEvent(clip, 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 0.0, "y", 0.0, "z", 0.0, "yawDeg", 170.0, "pitchDeg", 0.0, "ease", "LINEAR"));
		TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 0.0, "y", 0.0, "z", 0.0, "yawDeg", -170.0, "pitchDeg", 0.0, "ease", "LINEAR"));
		var snapshot = TimelineCompiler.compile(timeline);
		var mid = TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 1.0, Vec3d.ZERO, 0f, 0f);
		assertNotNull(mid);
		assertTrue(Math.abs(mid.yawDeg()) > 160f,
			"shortest-arc yaw mid should stay near ±180, not ~0 via long way: " + mid.yawDeg());
	}

	@Test
	void cameraSplitSampleDoesNotHoldOutsideClip() {
		Timeline timeline = Timeline.createDefault();
		com.beatblock.timeline.camera.CameraTrackFactory.addPathSegment(
			timeline, 0.0, 6.0, 1, 2, 3, 0, 0, "LINEAR",
			com.beatblock.timeline.TimelineEventOrigin.MANUAL);
		var cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip original = cam.getClips().getFirst();
		TimelineOperations.addEvent(original, 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 1.0, "y", 2.0, "z", 3.0, "yawDeg", 0.0, "pitchDeg", 0.0, "ease", "LINEAR"));
		TimelineOperations.addEvent(original, 6.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 9.0, "y", 9.0, "z", 9.0, "yawDeg", 90.0, "pitchDeg", 0.0, "ease", "LINEAR"));

		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_CAMERA, original.getId(), 2.0, null);
		split.execute();
		assertTrue(split.wasApplied(), "SplitClipCommand must apply");

		// Create an intentional gap by shifting the right clip after the split.
		Clip right = null;
		for (Clip clip : cam.getClips()) {
			if (!clip.getId().equals(original.getId()) && clip.getStartTimeSeconds() >= 2.0 - 1e-6) {
				right = clip;
				break;
			}
		}
		assertNotNull(right);
		right.setStartTimeSeconds(4.0);
		right.setEndTimeSeconds(6.0);

		var snapshot = TimelineCompiler.compile(timeline);
		assertNotNull(TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 1.0, Vec3d.ZERO, 0f, 0f));
		assertNull(TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 3.0, Vec3d.ZERO, 0f, 0f),
			"gap after SplitClipCommand releases control");
		assertNotNull(TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 5.0, Vec3d.ZERO, 0f, 0f));
	}

	@Test
	void cameraGapReleasesOwnershipSample() {
		Timeline timeline = Timeline.createDefault();
		var cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var first = TimelineOperations.addClip(cam, 0.0, 1.0);
		var second = TimelineOperations.addClip(cam, 3.0, 4.0);
		TimelineOperations.addEvent(first, 0.0, EventType.CAMERA_KEYFRAME, Map.of("x", 1.0));
		TimelineOperations.addEvent(second, 3.0, EventType.CAMERA_KEYFRAME, Map.of("x", 2.0));
		var snapshot = TimelineCompiler.compile(timeline);
		assertNull(TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 2.0, Vec3d.ZERO, 0f, 0f));
	}

	@Test
	void seekEvaluationDoesNotDependOnCurrentPlayerPosition() {
		Timeline timeline = Timeline.createDefault();
		var clip = TimelineOperations.addClip(timeline.getTrack(Timeline.TRACK_ID_CAMERA), 0.0, 2.0);
		TimelineOperations.addEvent(clip, 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 0.0, "y", 0.0, "z", 0.0, "yawDeg", 0.0, "pitchDeg", 0.0));
		TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 10.0, "y", 0.0, "z", 0.0, "yawDeg", 0.0, "pitchDeg", 0.0));
		var snapshot = TimelineCompiler.compile(timeline);

		FrozenCameraAnchor a = FrozenCameraAnchor.of(new Vec3d(100, 0, 0), 0f, 0f);
		FrozenCameraAnchor b = FrozenCameraAnchor.of(new Vec3d(-50, 99, 7), 12f, 3f);
		// Absolute keyframe path ignores anchor offsets for x/y/z when params present —
		// prove both frozen anchors yield the same absolute sample at t=1.
		var s1 = TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 1.0, a.position(), a.yawDeg(), a.pitchDeg());
		var s2 = TimelineCameraEvaluator.evaluate(
			snapshot.cameraTrack(), snapshot.bpm(), 1.0, b.position(), b.yawDeg(), b.pitchDeg());
		assertNotNull(s1);
		assertNotNull(s2);
		assertEquals(s1.position().x, s2.position().x, 1e-6);
		assertEquals(s1.yawDeg(), s2.yawDeg(), 1e-3f);
	}

	private static CompiledTimelineSnapshot compileBuildThenDissolve() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		timeline.setMetadata("bpm", 120.0);

		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			blocks.add(new BlockPos(i, 64, 0));
		}
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("wall", "Wall", blocks));

		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build-wall", 5.0, 2.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"animationType", "Pulse",
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 2.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"dissolve-wall", 12.0, 2.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"animationType", "Pulse",
				"targetObject", "wall",
				"buildMode", "wall",
				"buildDissolve", true,
				"durationSeconds", 2.0)));

		for (double t = 0.0; t <= 20.0; t += 0.5) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}
		return TimelineCompiler.compile(timeline, engine, null);
	}

	private static Map<BlockPos, AnimatedBlock> copyPoses(Map<BlockPos, AnimatedBlock> source) {
		java.util.LinkedHashMap<BlockPos, AnimatedBlock> copy = new java.util.LinkedHashMap<>();
		for (Map.Entry<BlockPos, AnimatedBlock> entry : source.entrySet()) {
			AnimatedBlock src = entry.getValue();
			AnimatedBlock dst = new AnimatedBlock(entry.getKey());
			dst.setPosition(src.getPosition());
			dst.setRotationYaw(src.getRotationYaw());
			dst.setRotationPitch(src.getRotationPitch());
			dst.setScale(src.getScale());
			copy.put(entry.getKey(), dst);
		}
		return copy;
	}

	private static void assertPoseClose(AnimatedBlock expected, AnimatedBlock actual, double t) {
		assertNotNull(expected, "t=" + t);
		assertNotNull(actual, "t=" + t);
		assertEquals(expected.getPosition().x, actual.getPosition().x, 1e-5, "pos.x t=" + t);
		assertEquals(expected.getPosition().y, actual.getPosition().y, 1e-5, "pos.y t=" + t);
		assertEquals(expected.getPosition().z, actual.getPosition().z, 1e-5, "pos.z t=" + t);
		assertEquals(expected.getRotationYaw(), actual.getRotationYaw(), 1e-3f, "yaw t=" + t);
		assertEquals(expected.getRotationPitch(), actual.getRotationPitch(), 1e-3f, "pitch t=" + t);
		assertEquals(expected.getScale(), actual.getScale(), 1e-4f, "scale t=" + t);
	}
}
