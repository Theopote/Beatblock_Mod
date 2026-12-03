package com.beatblock.client.export;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExportThroughputTrackerTest {

	@Test
	void returnsUnknownBeforeMinimumFramesOrWindow() {
		long start = 1_000_000_000L;
		ExportThroughputTracker tracker = new ExportThroughputTracker(start);

		var oneFrame = tracker.sample(1, 100, start + 1_000_000_000L);
		assertEquals(0.0, oneFrame.renderFps(), 1e-9);
		assertEquals(-1.0, oneFrame.etaSeconds(), 1e-9);

		var tooEarly = tracker.sample(5, 100, start + 100_000_000L);
		assertEquals(0.0, tooEarly.renderFps(), 1e-9);
		assertEquals(-1.0, tooEarly.etaSeconds(), 1e-9);
	}

	@Test
	void computesAccurateFpsAndRemainingEta() {
		long start = 10_000_000_000L;
		ExportThroughputTracker tracker = new ExportThroughputTracker(start);

		// 60 frames in 2.0 seconds => 30 fps; 240 remaining => 8.0s ETA
		var snap = tracker.sample(60, 300, start + 2_000_000_000L);
		assertEquals(30.0, snap.renderFps(), 1e-6);
		assertEquals(8.0, snap.etaSeconds(), 1e-6);
	}

	@Test
	void formatEtaHandlesSecondsMinutesHoursAndInvalidValues() {
		assertEquals("--", ExportThroughputTracker.formatEta(-1.0));
		assertEquals("--", ExportThroughputTracker.formatEta(Double.NaN));
		assertEquals("0s", ExportThroughputTracker.formatEta(0.0));
		assertEquals("45s", ExportThroughputTracker.formatEta(44.8));
		assertEquals("2m 05s", ExportThroughputTracker.formatEta(125.0));
		assertEquals("1h 05m", ExportThroughputTracker.formatEta(3900.0));
	}
}
