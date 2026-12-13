package com.beatblock.engine.influence;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeightedDropMotionTest {

	@Test
	void contactIsBaselineScaleOneAtImpact() {
		WeightedDropMotion.Sample at = WeightedDropMotion.evaluate(0.4f, 0.4f, 1f, 6f, null);
		assertEquals(0f, at.heightAboveBaseline(), 1e-5f);
		assertEquals(1f, at.scale(), 1e-5f);
	}

	@Test
	void zeroAnticipationMatchesContactContractAtStart() {
		WeightedDropMotion.Sample start = WeightedDropMotion.evaluate(0f, 0f, 1f, 6f, null);
		assertEquals(0f, start.heightAboveBaseline(), 1e-5f);
		assertEquals(1f, start.scale(), 1e-5f);
	}

	@Test
	void compressionFormsAfterContactContinuously() {
		float at = WeightedDropMotion.evaluate(0.4f, 0.4f, 1f, 6f, null).scale();
		float after = WeightedDropMotion.evaluate(0.42f, 0.4f, 1f, 6f, null).scale();
		float mid = WeightedDropMotion.evaluate(0.55f, 0.4f, 1f, 6f, null).scale();
		assertEquals(1f, at, 1e-5f);
		assertTrue(after < 1f, "compression forms after contact");
		assertTrue(Math.abs(at - after) < 0.15f, "no discontinuous jump from contact");
		assertTrue(mid < 1f);
	}

	@Test
	void bottomAnchorKeepsRenderedBottomOnBaseline() {
		double baseline = 64.0;
		WeightedDropMotion.Sample contact = WeightedDropMotion.evaluate(0.4f, 0.4f, 1f, 6f, null);
		assertEquals(1f, contact.scale(), 1e-5f);
		assertEquals(0f, contact.bottomAnchorYOffset(), 1e-5f);

		// Center-scale lifts bottom by 0.5*(1-s); bottomAnchor cancels it → rendered bottom = baseline + height.
		for (float u = 0.4f; u <= 0.95f; u += 0.05f) {
			WeightedDropMotion.Sample s = WeightedDropMotion.evaluate(
				u, 0.4f, 1f, 6f, Map.of(WeightedDropMotion.KEY_BOUNCE, 0f));
			double poseY = baseline + s.heightAboveBaseline() + s.bottomAnchorYOffset();
			double renderedBottom = poseY + 0.5 * (1.0 - s.scale());
			assertEquals(baseline + s.heightAboveBaseline(), renderedBottom, 1e-5,
				"rendered bottom tracks bounce height at u=" + u);
			assertTrue(renderedBottom >= baseline - 1e-5);
		}
	}

	@Test
	void bounceAmountIsPeakFractionOfFallHeight() {
		float height = 6f;
		float bounceFrac = 0.18f;
		float peak = 0f;
		for (float u = 0.4f; u <= 1f; u += 0.005f) {
			float h = WeightedDropMotion.evaluate(
				u, 0.4f, 1f, height, Map.of(WeightedDropMotion.KEY_BOUNCE, bounceFrac))
				.heightAboveBaseline();
			if (h > peak) peak = h;
		}
		assertEquals(bounceFrac * height, peak, 0.05f * height,
			"dropBounceAmount ≈ actual peak / fallHeight");
	}

	@Test
	void energyScalesBounceAndCompressionNotImpactTime() {
		WeightedDropMotion.Sample lowH = WeightedDropMotion.evaluate(0f, 0.5f, 0.4f, 6f, null);
		WeightedDropMotion.Sample highH = WeightedDropMotion.evaluate(0f, 0.5f, 1f, 6f, null);
		assertTrue(highH.heightAboveBaseline() > lowH.heightAboveBaseline());

		float lowComp = WeightedDropMotion.evaluate(0.55f, 0.4f, 0.4f, 6f, null).scale();
		float highComp = WeightedDropMotion.evaluate(0.55f, 0.4f, 1f, 6f, null).scale();
		assertTrue(highComp < lowComp, "higher energy → stronger compression");

		assertEquals(0f, WeightedDropMotion.evaluate(0.5f, 0.5f, 0.4f, 6f, null).heightAboveBaseline(), 1e-5f);
		assertEquals(0f, WeightedDropMotion.evaluate(0.5f, 0.5f, 1f, 6f, null).heightAboveBaseline(), 1e-5f);
	}

	@Test
	void noPenetrationAndSettlesByEnd() {
		for (float u = 0.4f; u <= 1f; u += 0.02f) {
			WeightedDropMotion.Sample s = WeightedDropMotion.evaluate(u, 0.4f, 1f, 6f, null);
			assertTrue(s.heightAboveBaseline() >= 0f, "u=" + u);
			assertTrue(Float.isFinite(s.scale()));
		}
		WeightedDropMotion.Sample end = WeightedDropMotion.evaluate(1f, 0.4f, 1f, 6f, null);
		assertEquals(0f, end.heightAboveBaseline(), 1e-4f);
		assertEquals(1f, end.scale(), 1e-3f);
	}

	@Test
	void shortNonZeroAnticipationIsNotCollapsedToZero() {
		float ui = 1e-5f;
		WeightedDropMotion.Sample early = WeightedDropMotion.evaluate(ui * 0.5f, ui, 1f, 6f, null);
		assertTrue(early.heightAboveBaseline() > 0f, "short anticipation still falls");
		WeightedDropMotion.Sample at = WeightedDropMotion.evaluate(ui, ui, 1f, 6f, null);
		assertEquals(0f, at.heightAboveBaseline(), 1e-4f);
		assertEquals(1f, at.scale(), 1e-4f);
	}

	@Test
	void nanInfinityParamsFallBackSafely() {
		WeightedDropMotion.Sample s = WeightedDropMotion.evaluate(
			0.5f, 0.4f, Float.NaN, 6f,
			Map.of(
				WeightedDropMotion.KEY_BOUNCE, Float.POSITIVE_INFINITY,
				WeightedDropMotion.KEY_DAMPING, Float.NaN,
				WeightedDropMotion.KEY_COMPRESSION, Float.NEGATIVE_INFINITY));
		assertTrue(Float.isFinite(s.heightAboveBaseline()));
		assertTrue(Float.isFinite(s.scale()));
	}

	@Test
	void fallIsAboveBaselineBeforeImpact() {
		WeightedDropMotion.Sample early = WeightedDropMotion.evaluate(0.0f, 0.4f, 1f, 6f, null);
		WeightedDropMotion.Sample mid = WeightedDropMotion.evaluate(0.2f, 0.4f, 1f, 6f, null);
		assertTrue(early.heightAboveBaseline() > mid.heightAboveBaseline());
		assertTrue(mid.heightAboveBaseline() > 0f);
	}
}
