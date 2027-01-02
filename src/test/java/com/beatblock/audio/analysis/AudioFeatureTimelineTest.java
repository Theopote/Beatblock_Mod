package com.beatblock.audio.analysis;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AudioFeatureTimelineTest {

	@Test
	void normalizesNonFiniteDurationAndBpmToZero() {
		AudioFeatureTimeline timeline = new AudioFeatureTimeline(
			Double.NaN, List.of(), List.of(), List.of(), null, Float.NaN, null);
		assertEquals(0.0, timeline.getDurationSeconds(), 1e-9);
		assertEquals(0f, timeline.getBpm(), 1e-6f);

		AudioFeatureTimeline infinite = new AudioFeatureTimeline(
			Double.POSITIVE_INFINITY, null, null, null, null, Float.POSITIVE_INFINITY, null);
		assertEquals(0.0, infinite.getDurationSeconds(), 1e-9);
		assertEquals(0f, infinite.getBpm(), 1e-6f);
	}
}
