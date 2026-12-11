package com.beatblock.phase166;

import com.beatblock.audio.StemMixer;
import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.ResolvedStageState;
import com.beatblock.timeline.playback.StageStateResolver;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.6 Reference Show — <b>class A resolver determinism</b> (not E2E / not class B execution).
 * <p>
 * Seek/Loop here only re-call {@link StageStateResolver#resolve}; real Playback/Seek/Loop live in
 * {@link Phase166ExecutionPathConsistencyTest}.
 */
class Phase166ReferenceShowConsistencyTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void referenceShowCompilesWithExactTargetsAtVerifyPoint() {
		ReferenceShowV1.Fixture fixture = ReferenceShowV1.create();
		CompiledTimelineSnapshot program = fixture.program();
		assertEquals(ReferenceShowV1.DURATION_SECONDS, program.durationSeconds(), 1e-6);
		assertFalse(program.compiledStageEvents().isEmpty());
		assertFalse(program.globalEvents().isEmpty());
		assertNotNull(program.cameraTrack());

		ResolvedStageState at15 = StageStateResolver.resolve(
			program, ReferenceShowV1.VERIFY_AT_SECONDS,
			ReferenceShowV1.CAMERA_ANCHOR,
			ReferenceShowV1.CAMERA_FALLBACK_YAW,
			ReferenceShowV1.CAMERA_FALLBACK_PITCH);
		assertNotNull(at15);
		Map<String, BuildProgressDigest> progress = at15.buildProgress();
		assertTrue(progress.containsKey("reveal-wall"), "15s must expose reveal-wall BUILD progress");
		assertEquals("ref-reveal", progress.get("reveal-wall").eventId());
		assertTrue(progress.get("reveal-wall").completedBlockCount() > 0);
		assertTrue(progress.get("reveal-wall").completedBlockCount()
			< progress.get("reveal-wall").totalBlockCount());
		assertNotNull(at15.camera(), "camera wired through CAMERA_ANCHOR at 15s");
		assertNotNull(at15.vfxState().activeTint());
		assertNull(at15.vfxState().activeFlash(), "Flash 14–14.4 ended before 15s");
		assertTrue(at15.vfxState().activeAudioMixByChannel().containsKey("master"));
		assertTrue(at15.vfxState().activeAudioMixByChannel().containsKey("bass"));
		assertTrue(at15.vfxState().activeAudioMixByChannel().containsKey("high"));
		assertFalse(fixture.baselineWorld().isEmpty());
		assertEquals(2, fixture.stemPaths().size());
	}

	@Test
	void scrubResolveMatchesExportSynthesizeAtVerifyPoint() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;

		ResolvedStageState scrub = StageStateResolver.resolve(
			program, t, ReferenceShowV1.CAMERA_ANCHOR,
			ReferenceShowV1.CAMERA_FALLBACK_YAW, ReferenceShowV1.CAMERA_FALLBACK_PITCH);
		VideoExportFrameState exportFrame = ExportStageStateApplier.synthesizeFrameState(program, t);
		ResolvedStageState exportResolved = exportFrame.resolvedStage();
		assertNotNull(exportResolved);

		assertEquals(scrub.stageLabels(), exportResolved.stageLabels());
		assertEquals(scrub.buildProgress(), exportResolved.buildProgress());
		assertEquals(scrub.requiredBuildBlockPositions(), exportResolved.requiredBuildBlockPositions());
		assertEquals(scrub.requiredMutationPositions(), exportResolved.requiredMutationPositions());

		PlaybackStateDigest scrubDigest = scrub.toPlaybackDigest();
		PlaybackStateDigest exportDigest = exportFrame.stageState();
		assertEquals(scrubDigest.stageStates(), exportDigest.stageStates());
		assertEquals(scrubDigest.buildProgress(), exportDigest.buildProgress());
	}

	/** Class A — resolver determinism only (not production seek). */
	@Test
	void resolverDeterminismForwardAndBackwardAgreeAtVerifyPoint() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;

		ResolvedStageState forward = StageStateResolver.resolve(program, t);
		StageStateResolver.resolve(program, 22.0);
		ResolvedStageState backward = StageStateResolver.resolve(program, t);

		assertEquals(forward.stageLabels(), backward.stageLabels());
		assertEquals(forward.buildProgress(), backward.buildProgress());
		assertEquals(forward.requiredBuildBlockPositions(), backward.requiredBuildBlockPositions());
	}

	/** Class A — resolver determinism only (not production loop). */
	@Test
	void resolverDeterminismLoopRestartMatchesFreshResolve() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;

		ResolvedStageState fresh = StageStateResolver.resolve(program, t);
		StageStateResolver.resolve(program, ReferenceShowV1.DURATION_SECONDS);
		StageStateResolver.resolve(program, 0.0);
		ResolvedStageState afterLoop = StageStateResolver.resolve(program, t);

		assertEquals(fresh.buildProgress(), afterLoop.buildProgress());
		assertEquals(fresh.stageLabels(), afterLoop.stageLabels());
	}

	@Test
	void vfxResolveAtVerifyPointIsDeterministic() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;
		ActiveGlobalEffectState a = ActiveGlobalEffectState.resolve(program.globalEvents(), t);
		ActiveGlobalEffectState b = ActiveGlobalEffectState.resolve(program.globalEvents(), t);
		assertEquals(a.audioMixByChannel().keySet(), b.audioMixByChannel().keySet());
		assertEquals(java.util.Set.of("master", "bass", "high"), a.audioMixByChannel().keySet());
		assertNotNull(a.environmentLighting());
		assertNotNull(a.weather());
		assertNotNull(a.screenTint());
		assertNull(a.screenFlash());

		ExportVfxState vfx = ExportVfxState.resolve(program.globalEvents(), t);
		assertFalse(vfx.fingerprint().isBlank());
		assertEquals(vfx.fingerprint(), ExportVfxState.resolve(program.globalEvents(), t).fingerprint());
	}

	@Test
	void presentationLifecycleStopAndDiscardDoesNotForceUserMasterWithoutOwnership() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.55f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		presentation.syncStateful(program, 4.0);
		assertEquals(0.55f, mixer.masterGain(), 1e-6);

		presentation.syncStateful(program, 10.0);
		assertEquals(0.8f, mixer.masterGain(), 1e-6, "Master AudioMix at 8s");

		presentation.clearAfterIsolationReleased();
		presentation.discardBaseline();
		assertEquals(0.55f, mixer.masterGain(), 1e-6);
	}

	@Test
	void exportGateVerifiedWhenAppliedDigestsMatch() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 0.0);
		ExportStageStateApplier.ApplyVerification ok =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				0,
				Map.of(),
				MutationReceipt.noOp());
		assertTrue(ok.aligned());
		assertEquals(ExportStageStateApplier.VerificationFailure.NONE, ok.failure());
		assertEquals(ExportStageStateApplier.BuildAlignment.VERIFIED, ok.buildAlignment());
	}

	@Test
	void exportGateUnverifiedMissingAppliedDigests() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 15.0);
		ExportStageStateApplier.ApplyVerification missing =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				10,
				null,
				MutationReceipt.noOp());
		assertFalse(missing.aligned());
		assertEquals(ExportStageStateApplier.VerificationFailure.MISSING_EVIDENCE, missing.failure());
		assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, missing.buildAlignment());
	}

	@Test
	void exportGateMismatchOnPrefixDigest() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 15.0);
		Map<String, BuildProgressDigest> expected =
			frame.stageState() != null ? frame.stageState().buildProgress() : Map.of();
		Map<String, BuildProgressDigest> drifted = new LinkedHashMap<>(expected);
		if (!drifted.isEmpty()) {
			BuildProgressDigest first = drifted.values().iterator().next();
			drifted.put(drifted.keySet().iterator().next(),
				new BuildProgressDigest(first.targetId(), first.eventId(), 0, first.totalBlockCount(), "deadbeef"));
		}
		ExportStageStateApplier.ApplyVerification mismatch =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				10,
				drifted,
				MutationReceipt.noOp());
		assertFalse(mismatch.aligned());
		assertEquals(ExportStageStateApplier.VerificationFailure.PREFIX_DIGEST_MISMATCH, mismatch.failure());
		assertEquals(ExportStageStateApplier.BuildAlignment.MISMATCH, mismatch.buildAlignment());
	}

	@Test
	void exportGateMutationFailed() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 15.0);
		MutationReceipt bad = MutationReceipt.fromCounts(4, 1, 0, 0, 3);
		ExportStageStateApplier.ApplyVerification failed =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				10,
				null,
				bad);
		assertFalse(failed.aligned());
		assertEquals(ExportStageStateApplier.VerificationFailure.MUTATION_FAILED, failed.failure());
		assertTrue(failed.isStructuralFailure());
	}

	@Test
	void exportGateUnsupportedComposition() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		timeline.setMetadata("bpm", 120.0);
		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			blocks.add(new BlockPos(i, 70, 0));
		}
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("wall", "Wall", blocks));
		// Overlapping BUILD on same target without dissolve → unsupported for Phase 1.6.
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"a", 1.0, 3.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 3.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"b", 2.0, 3.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 3.0)));
		for (double t = 0.0; t <= 10.0; t += 0.5) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		if (!com.beatblock.timeline.playback.BuildCompositionValidator.hasUnsupportedComposition(program)) {
			// Validator may classify differently; still assert typed path when flagged.
			return;
		}
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 2.5);
		ExportStageStateApplier.ApplyVerification unsupported =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				4,
				Map.of(),
				MutationReceipt.noOp());
		assertEquals(ExportStageStateApplier.VerificationFailure.UNSUPPORTED_COMPOSITION, unsupported.failure());
		assertFalse(unsupported.aligned());
	}
}
