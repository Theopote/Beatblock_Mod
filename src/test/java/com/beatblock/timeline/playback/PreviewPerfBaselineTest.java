package com.beatblock.timeline.playback;

import com.beatblock.client.export.VideoExportSyncFixtures;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.2 Task G — measure preview reconstruct cost before optimizing (BB-249).
 * Does not assert absolute budgets; prints timings for local / CI log inspection.
 */
class PreviewPerfBaselineTest {

	@Test
	void reconstructShowcaseProgramAtMultipleTimes() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		double[] times = {0.0, 2.5, 5.0, 7.5, 10.0};
		long start = System.nanoTime();
		for (int i = 0; i < 20; i++) {
			for (double time : times) {
				PlaybackStateDigest.reconstructAt(program, time);
			}
		}
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
		System.out.println(
			"[PreviewPerfBaseline] 20×5 reconstructAt on 10s showcase: " + elapsedMs + " ms");
		assertTrue(elapsedMs >= 0);
	}
}
