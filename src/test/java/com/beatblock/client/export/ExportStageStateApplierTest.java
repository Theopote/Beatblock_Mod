package com.beatblock.client.export;

import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.StageStateResolver;
import com.beatblock.video.VideoExportSettings;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportStageStateApplierTest {

	@Test
	void planReusesResolvedStageFromFrameSamplerWithoutReResolving() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/applier-reuse.mp4"), 1920, 1080, 60, 0.0, 20.0, true
		);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(
			program, settings, 600, VideoExportSyncFixtures.cameraAnchor(), 0f, 0f, 44_100
		);

		ExportStageStateApplier.ApplyPlan plan = ExportStageStateApplier.plan(program, frame);

		assertTrue(plan.reusedResolvedStage());
		assertEquals(10.0, plan.timelineTimeSeconds(), 1e-9);
		assertEquals(frame.stageState(), plan.expectedDigest());
		assertEquals(frame.requiredBuildBlockPositions(), plan.requiredBuildBlockPositions());
		assertEquals(frame.vfxState(), plan.vfxState());
	}

	@Test
	void planFallsBackWhenLegacyFrameStateOmitsResolvedStage() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/applier-legacy.mp4"), 1920, 1080, 60, 0.0, 20.0, false
		);
		VideoExportFrameState sampled = VideoExportFrameSampler.sample(program, settings, 600);
		VideoExportFrameState legacy = new VideoExportFrameState(
			sampled.frameIndex(),
			sampled.timelineTimeSeconds(),
			sampled.audioSampleIndex(),
			sampled.audioSourceTimeSeconds(),
			sampled.camera(),
			sampled.stageState(),
			sampled.vfxState()
		);

		ExportStageStateApplier.ApplyPlan plan = ExportStageStateApplier.plan(program, legacy);

		assertFalse(plan.reusedResolvedStage());
		assertEquals(
			StageStateResolver.resolve(program, sampled.timelineTimeSeconds()).requiredBuildBlockPositions(),
			plan.requiredBuildBlockPositions()
		);
	}

	@Test
	void verifyDigestAlignmentSucceedsForMatchingReconstruction() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/applier-ok.mp4"), 1920, 1080, 60, 0.0, 20.0, true
		);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);

		ExportStageStateApplier.ApplyVerification verification = ExportStageStateApplier.verifyDigestAlignment(
			program,
			frame,
			frame.stageState().stageStates(),
			frame.requiredBuildBlockPositions().size()
		);

		boolean expectsBuild = !frame.stageState().buildProgress().isEmpty();
		if (expectsBuild) {
			assertFalse(verification.aligned(), "Expected BUILD without Applied digests must be UNVERIFIED (BB-250)");
			assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, verification.buildAlignment());
		} else {
			assertTrue(verification.aligned());
			assertNull(verification.mismatchDetail());
		}
		assertFalse(verification.buildProgressAppliedVerified(),
			"labels-only path must not claim Applied BUILD proof (BB-239/250)");
		assertEquals(frame.stageState().stageStates(), verification.appliedStageLabels());
		assertEquals(frame.requiredBuildBlockPositions().size(), verification.preloadedBlockCount());
	}

	@Test
	void verifyDigestAlignmentDetectsStageLabelDrift() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/applier-label-drift.mp4"), 1920, 1080, 60, 0.0, 20.0, false
		);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);

		ExportStageStateApplier.ApplyVerification verification = ExportStageStateApplier.verifyDigestAlignment(
			program,
			frame,
			Map.of("stage-main", "ANIMATE:WrongEffect"),
			0
		);

		assertFalse(verification.aligned());
		assertNotNull(verification.mismatchDetail());
		assertTrue(verification.mismatchDetail().contains("stage labels mismatch"));
	}

	@Test
	void verifyDigestAlignmentDetectsBuildProgressDrift() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/applier-build-drift.mp4"), 1920, 1080, 60, 0.0, 20.0, false
		);
		VideoExportFrameState sampled = VideoExportFrameSampler.sample(program, settings, 600);
		Map<String, BuildProgressDigest> expectedProgress = sampled.stageState().buildProgress();
		Map<String, BuildProgressDigest> driftedApplied = Map.of(
			"stage-main", new BuildProgressDigest("stage-main", "ev-stale", 999, 1000, "deadbeef")
		);

		ExportStageStateApplier.ApplyVerification verification = ExportStageStateApplier.verifyDigestAlignment(
			program,
			sampled,
			sampled.stageState().stageStates(),
			0,
			driftedApplied,
			null
		);

		assertFalse(verification.aligned());
		assertTrue(verification.buildProgressAppliedVerified());
		assertNotNull(verification.mismatchDetail());
		assertTrue(verification.mismatchDetail().contains("build progress mismatch"));
		assertFalse(expectedProgress.isEmpty());
	}

	@Test
	void verifyDigestAlignmentRejectsFailedMutationReceipt() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/applier-receipt-fail.mp4"), 1920, 1080, 60, 0.0, 20.0, false
		);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);
		com.beatblock.client.MutationReceipt failed =
			com.beatblock.client.MutationReceipt.fromCounts(4, 0, 0, 0, 4);

		ExportStageStateApplier.ApplyVerification verification = ExportStageStateApplier.verifyDigestAlignment(
			program,
			frame,
			frame.stageState().stageStates(),
			0,
			null,
			failed
		);

		assertFalse(verification.aligned());
		assertEquals(ExportStageStateApplier.BuildAlignment.MISMATCH, verification.buildAlignment());
		assertFalse(verification.buildProgressAppliedVerified(),
			"failed receipt is batch gate only — not Applied BUILD proof (BB-250)");
		assertNotNull(verification.mismatchDetail());
		assertTrue(verification.mismatchDetail().contains("mutation receipt"));
	}

	@Test
	void synthesizeFrameStateMatchesStageStateResolver() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportFrameState synthesized = ExportStageStateApplier.synthesizeFrameState(program, 10.0);
		var resolved = StageStateResolver.resolve(program, 10.0);

		assertEquals(10.0, synthesized.timelineTimeSeconds(), 1e-9);
		assertEquals(resolved.toPlaybackDigest(), synthesized.stageState());
		assertEquals(resolved.vfxState(), synthesized.vfxState());
		assertEquals(resolved.requiredBuildBlockPositions(), synthesized.requiredBuildBlockPositions());
		assertNotNull(synthesized.resolvedStage());
	}
}
