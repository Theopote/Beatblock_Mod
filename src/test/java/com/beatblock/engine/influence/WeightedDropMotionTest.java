package com.beatblock.engine.influence;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeightedDropMotionTest {

	@Test
	void contactIsBaselineAtImpact() {
		WeightedDropMotion.Sample at = WeightedDropMotion.evaluate(0.4f, 0.4f, 1f, 6f, null);
		assertEquals(0f, at.heightAboveBaseline(), 1e-5f);
		assertTrue(at.scale() <= 1f);
	}

	@Test
	void fallIsAboveBaselineBeforeImpact() {
		WeightedDropMotion.Sample early = WeightedDropMotion.evaluate(0.0f, 0.4f, 1f, 6f, null);
		WeightedDropMotion.Sample mid = WeightedDropMotion.evaluate(0.2f, 0.4f, 1f, 6f, null);
		assertTrue(early.heightAboveBaseline() > mid.heightAboveBaseline());
		assertTrue(mid.heightAboveBaseline() > 0f);
	}

	@Test
	void noPenetrationDuringRelease() {
		for (float u = 0.4f; u <= 1f; u += 0.02f) {
			WeightedDropMotion.Sample s = WeightedDropMotion.evaluate(u, 0.4f, 1f, 6f, null);
			assertTrue(s.heightAboveBaseline() >= 0f, "u=" + u);
		}
	}

	@Test
	void settlesByEnd() {
		WeightedDropMotion.Sample end = WeightedDropMotion.evaluate(1f, 0.4f, 1f, 6f, null);
		assertEquals(0f, end.heightAboveBaseline(), 1e-4f);
		assertEquals(1f, end.scale(), 1e-3f);
	}

	@Test
	void zeroAnticipationStartsAtContactThenReleases() {
		WeightedDropMotion.Sample start = WeightedDropMotion.evaluate(0f, 0f, 1f, 6f, null);
		assertEquals(0f, start.heightAboveBaseline(), 1e-5f);
		WeightedDropMotion.Sample mid = WeightedDropMotion.evaluate(
			0.15f, 0f, 1f, 6f, Map.of(WeightedDropMotion.KEY_BOUNCE, 0.25f));
		assertTrue(mid.heightAboveBaseline() >= 0f);
		WeightedDropMotion.Sample end = WeightedDropMotion.evaluate(1f, 0f, 1f, 6f, null);
		assertEquals(0f, end.heightAboveBaseline(), 1e-4f);
	}

	@Test
	void energyScalesHeightNotImpactTime() {
		WeightedDropMotion.Sample low = WeightedDropMotion.evaluate(0f, 0.5f, 0.4f, 6f, null);
		WeightedDropMotion.Sample high = WeightedDropMotion.evaluate(0f, 0.5f, 1f, 6f, null);
		assertTrue(high.heightAboveBaseline() > low.heightAboveBaseline());
		assertEquals(0f, WeightedDropMotion.evaluate(0.5f, 0.5f, 0.4f, 6f, null).heightAboveBaseline(), 1e-5f);
		assertEquals(0f, WeightedDropMotion.evaluate(0.5f, 0.5f, 1f, 6f, null).heightAboveBaseline(), 1e-5f);
	}

	@Test
	void deterministicAcrossRepeatedSamples() {
		WeightedDropMotion.Sample a = WeightedDropMotion.evaluate(0.55f, 0.4f, 0.85f, 6f, null);
		WeightedDropMotion.Sample b = WeightedDropMotion.evaluate(0.55f, 0.4f, 0.85f, 6f, null);
		assertEquals(a.heightAboveBaseline(), b.heightAboveBaseline(), 0f);
		assertEquals(a.scale(), b.scale(), 0f);
	}
}
