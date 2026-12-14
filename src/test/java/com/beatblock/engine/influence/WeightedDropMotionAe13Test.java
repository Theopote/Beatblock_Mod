package com.beatblock.engine.influence;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AE.1.3 Phase A — BB-349 / BB-350. */
class WeightedDropMotionAe13Test {

	@Test
	void nearDurationOffsetKeepsPositiveReleaseInDoublePath() {
		double duration = 1.0;
		double offset = 0.99999999;
		double ui = offset / duration;
		assertTrue(ui < 1.0);
		WeightedDropMotion.Sample contact = WeightedDropMotion.evaluate(
			ui, ui, 1f, 6f, null);
		assertEquals(0f, contact.heightAboveBaseline(), 1e-4f);
		assertEquals(1f, contact.scale(), 1e-4f);
		WeightedDropMotion.Sample midRelease = WeightedDropMotion.evaluate(
			(ui + 1.0) * 0.5, ui, 1f, 6f, null);
		assertTrue(Float.isFinite(midRelease.heightAboveBaseline()));
		assertTrue(Float.isFinite(midRelease.scale()));
	}

	@Test
	void compressionParamMeansPeakFraction() {
		float peakComp = 0f;
		for (float u = 0.4f; u <= 1f; u += 0.002f) {
			float scale = WeightedDropMotion.evaluate(u, 0.4f, 1f, 6f, Map.of(
				WeightedDropMotion.KEY_BOUNCE, 0f,
				WeightedDropMotion.KEY_COMPRESSION, 0.12f)).scale();
			float comp = 1f - scale;
			if (comp > peakComp) peakComp = comp;
		}
		assertEquals(0.12f, peakComp, 0.015f, "dropContactCompression is peak compression fraction");
	}

	@Test
	void extremeDampingDoesNotExplodeBounce() {
		float height = 6f;
		float bounce = 0.18f;
		float peak = 0f;
		for (float u = 0.4f; u <= 1f; u += 0.001f) {
			float h = WeightedDropMotion.evaluate(
				u, 0.4f, 1f, height,
				Map.of(
					WeightedDropMotion.KEY_BOUNCE, bounce,
					WeightedDropMotion.KEY_DAMPING, 500f))
				.heightAboveBaseline();
			if (h > peak) peak = h;
		}
		assertTrue(peak <= bounce * height + 1e-3f, "bounce capped at declared fraction");
		assertTrue(peak < height, "extreme damping must not explode");
	}

	@Test
	void dampingClampedToLegalRange() {
		assertEquals(0.5f, WeightedDropMotion.clampDamping(0.1f), 1e-5f);
		assertEquals(20f, WeightedDropMotion.clampDamping(200f), 1e-5f);
		assertEquals(5f, WeightedDropMotion.clampDamping(Float.NaN), 1e-5f);
	}
}
