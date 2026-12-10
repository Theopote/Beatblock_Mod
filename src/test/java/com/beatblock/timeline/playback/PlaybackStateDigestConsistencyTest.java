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

	@Test
	void differentAnimationParametersProduceDifferentDigests() {
		var low = new com.beatblock.timeline.TimelineAnimationEvent(
			"evt-a", 1.0, 0.5, "pulse", "stage-a", 0.2f, Map.of("amplitude", 1));
		var high = new com.beatblock.timeline.TimelineAnimationEvent(
			"evt-b", 1.0, 2.0, "pulse", "stage-a", 0.9f, Map.of("amplitude", 5));
		assertNotEquals(
			PlaybackStateDigest.stageStateLabel(low),
			PlaybackStateDigest.stageStateLabel(high));
		assertTrue(PlaybackStateDigest.stageStateLabel(low).contains("evt-a"));
		assertTrue(PlaybackStateDigest.stageStateLabel(high).contains("#"));
	}

	@Test
	void animationSeekMatchesContinuousPlayback() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		for (double time : new double[] {0.0, 1.25, 3.75, 8.0}) {
			assertEquals(
				PlaybackStateDigest.playTo(program, time),
				PlaybackStateDigest.reconstructAt(program, time),
				"advance vs seek Expected at t=" + time);
		}
	}

	@Test
	void energyGatedEventIsExcludedFromExpectedState() {
		var gated = new com.beatblock.timeline.TimelineAnimationEvent(
			"evt-gated",
			1.0,
			0.5,
			"pulse",
			"stage-gated",
			0.1f,
			Map.of(
				"actionMode", "ANIMATE",
				"energyThreshold", 0.9f,
				"playbackSemantics", "STATEFUL"
			));
		assertFalse(StageEventEligibility.isEligible(gated));
		assertTrue(StageEventEligibility.isEligible(
			new com.beatblock.timeline.TimelineAnimationEvent(
				"evt-ok", 1.0, 0.5, "pulse", "stage-ok", 1.0f, Map.of())));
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
