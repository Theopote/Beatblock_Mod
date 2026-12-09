package com.beatblock.timeline.playback;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.client.export.PresentationFrameProbe;
import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.client.export.VideoExportSyncFixtures;
import com.beatblock.video.VideoExportSettings;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.1 Task F — Expected-state digest foundation.
 * <p>
 * Distinguishes Expected (compiled theory) from Applied (execution confirmation).
 * BB-239 world-write Applied proofs are deferred to Phase 1.6.3.
 */
class PlaybackStateDigestConsistencyTest {

	private static final int FPS = 60;
	private static final int SAMPLE_RATE = 44_100;

	@Test
	void expectedDigestAgreesAcrossPreviewPlaybackAndExportSamplers() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		double time = 5.0;
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/digest-consistency.mp4"), 1920, 1080, FPS, 0.0, 20.0, true);

		PlaybackStateDigest playExpected = PlaybackStateDigest.playTo(program, time);
		PlaybackStateDigest reconstructExpected = PlaybackStateDigest.reconstructAt(program, time);
		assertEquals(playExpected, reconstructExpected, "playTo vs reconstructAt Expected");

		ResolvedStageState resolved = StageStateResolver.resolve(
			program, time, VideoExportSyncFixtures.cameraAnchor(), 0f, 0f);
		assertEquals(playExpected, resolved.toPlaybackDigest());

		int frameIndex = (int) Math.round(time * FPS);
		VideoExportFrameState exportFrame = VideoExportFrameSampler.sample(
			program, settings, frameIndex,
			VideoExportSyncFixtures.cameraAnchor(), 0f, 0f, SAMPLE_RATE);
		PresentationFrameProbe.Frame previewFrame = PresentationFrameProbe.atTime(
			program, time, VideoExportSyncFixtures.cameraAnchor(), 0f, 0f, SAMPLE_RATE);

		assertEquals(playExpected, exportFrame.stageState());
		assertEquals(playExpected, previewFrame.stageState());
		assertCameraEquals(resolved.camera(), exportFrame.camera());
		assertEquals(previewFrame.vfxState(), exportFrame.vfxState());
	}

	@Test
	void expectedBuildProgressIsTheoryNotAppliedWorldState() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		Map<String, BuildProgressDigest> theoryA = BuildProgressDigest.fromProgram(program, 10.0);
		Map<String, BuildProgressDigest> theoryB = BuildProgressDigest.fromProgram(program, 10.0);
		assertEquals(theoryA, theoryB);
		assertFalse(theoryA.isEmpty());

		// Recomputing Expected twice must never be treated as Applied confirmation (BB-239).
		assertEquals(
			theoryA,
			PlaybackStateDigest.reconstructAt(program, 10.0).buildProgress(),
			"digest.buildProgress is still Expected theory"
		);
	}

	@Test
	void midBuildExpectedDiffersFromCompletedExpected() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		PlaybackStateDigest mid = PlaybackStateDigest.reconstructAt(program, 2.0);
		PlaybackStateDigest done = PlaybackStateDigest.reconstructAt(program, 10.0);
		assertNotEquals(mid.buildProgress(), done.buildProgress());
		assertTrue(done.buildProgress().containsKey("stage-main"));
		assertEquals(1, done.buildProgress().get("stage-main").completedBlockCount());
	}

	private static void assertCameraEquals(
		TimelineCameraEvaluator.CameraSample expected,
		TimelineCameraEvaluator.CameraSample actual
	) {
		assertNotNull(expected);
		assertNotNull(actual);
		assertEquals(expected.position().x, actual.position().x, 1e-6);
		assertEquals(expected.position().y, actual.position().y, 1e-6);
		assertEquals(expected.position().z, actual.position().z, 1e-6);
		assertEquals(expected.yawDeg(), actual.yawDeg(), 1e-4f);
		assertEquals(expected.pitchDeg(), actual.pitchDeg(), 1e-4f);
	}
}
