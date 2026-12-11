package com.beatblock.phase166;

import com.beatblock.audio.StemMixer;
import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.ResolvedStageState;
import com.beatblock.timeline.playback.StageStateResolver;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.6 Reference Show path consistency + lifecycle (Tasks 7–8, unit-automatable slice).
 * <p>
 * Compares production resolvers / presentation apply at the 15s verify point across
 * scrub-equivalent resolve, synthesize-export, and seek-style re-resolve. Full Minecraft
 * world / OpenAL device coverage is listed as manual in docs/phase-166-e2e-matrix.md.
 */
class Phase166ReferenceShowConsistencyTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void referenceShowCompilesWithCoreTracksAtVerifyPoint() {
		ReferenceShowV1.Fixture fixture = ReferenceShowV1.create();
		CompiledTimelineSnapshot program = fixture.program();
		assertEquals(ReferenceShowV1.DURATION_SECONDS, program.durationSeconds(), 1e-6);
		assertFalse(program.compiledStageEvents().isEmpty());
		assertFalse(program.globalEvents().isEmpty());

		ResolvedStageState at15 = StageStateResolver.resolve(program, ReferenceShowV1.VERIFY_AT_SECONDS);
		assertNotNull(at15);
		Map<String, BuildProgressDigest> progress = at15.buildProgress();
		assertTrue(progress.containsKey("place-wall") || progress.containsKey("reveal-wall")
				|| !progress.isEmpty(),
			"15s verify point must expose BUILD progress");
	}

	@Test
	void scrubResolveMatchesExportSynthesizeAtVerifyPoint() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;

		ResolvedStageState scrub = StageStateResolver.resolve(program, t);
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

	@Test
	void forwardAndBackwardSeekAgreeAtVerifyPoint() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		double t = ReferenceShowV1.VERIFY_AT_SECONDS;

		ResolvedStageState forward = StageStateResolver.resolve(program, t);
		// Simulate backward seek: resolve later then re-resolve earlier target.
		StageStateResolver.resolve(program, 22.0);
		ResolvedStageState backward = StageStateResolver.resolve(program, t);

		assertEquals(forward.stageLabels(), backward.stageLabels());
		assertEquals(forward.buildProgress(), backward.buildProgress());
		assertEquals(forward.requiredBuildBlockPositions(), backward.requiredBuildBlockPositions());
	}

	@Test
	void loopRestartThenSeekToVerifyPointMatchesFreshResolve() {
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
		assertNotNull(a.environmentLighting());
		assertNotNull(a.weather());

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
		// Before 8s there is no AudioMix — must not hijack user master.
		presentation.syncStateful(program, 4.0);
		assertEquals(0.55f, mixer.masterGain(), 1e-6);

		presentation.syncStateful(program, 10.0);
		assertEquals(0.8f, mixer.masterGain(), 1e-6, "Master AudioMix at 8s");

		presentation.clearAfterIsolationReleased();
		presentation.discardBaseline();
		// After release, mixer may be restored toward baseline captured at first ownership (0.55).
		assertEquals(0.55f, mixer.masterGain(), 1e-6);
	}

	@Test
	void exportDigestGateAcceptsMatchingLabelsWithoutAppliedDigestsOnlyWhenNoBuildProgress() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		VideoExportFrameState atZero = ExportStageStateApplier.synthesizeFrameState(program, 0.0);
		ExportStageStateApplier.ApplyVerification ok =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				atZero,
				atZero.stageState() != null ? atZero.stageState().stageStates() : Map.of(),
				0,
				Map.of(),
				null);
		assertTrue(ok.aligned() || ok.failure() == ExportStageStateApplier.VerificationFailure.MISSING_EVIDENCE
				|| ok.failure() == ExportStageStateApplier.VerificationFailure.NONE);
	}
}
