package com.beatblock.engine.influence;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PulseMotionStyleTest {

	@Test
	void peakAlignsAtImpactForAllStyles() {
		float ui = 0.35f;
		for (PulseMotionStyle style : PulseMotionStyle.values()) {
			float at = PulseMotionStyle.scale(ui, ui, 1f, 1.3f, style);
			float before = PulseMotionStyle.scale(ui * 0.5f, ui, 1f, 1.3f, style);
			float after = PulseMotionStyle.scale(ui + (1f - ui) * 0.15f, ui, 1f, 1.3f, style);
			assertTrue(at > before, style + " peak > before");
			assertTrue(at >= after - 1e-4f, style + " peak >= early after");
			assertEquals(1.3f, at, 1e-3f, style + " peak amplitude");
		}
	}

	@Test
	void endpointsReturnNearBaseline() {
		for (PulseMotionStyle style : PulseMotionStyle.values()) {
			float start = PulseMotionStyle.scale(0f, 0.4f, 1f, 1.3f, style);
			float end = PulseMotionStyle.scale(1f, 0.4f, 1f, 1.3f, style);
			assertEquals(1f, start, 1e-3f, style + " start");
			assertEquals(1f, end, 1e-3f, style + " end");
		}
	}

	@Test
	void energyChangesAmplitudeNotImpactTime() {
		float ui = 0.3f;
		float low = PulseMotionStyle.scale(ui, ui, 0.5f, 1.3f, PulseMotionStyle.PUNCH);
		float high = PulseMotionStyle.scale(ui, ui, 1f, 1.3f, PulseMotionStyle.PUNCH);
		assertTrue(high > low);
		assertEquals(1f, PulseMotionStyle.scale(0f, ui, 0.5f, 1.3f, PulseMotionStyle.PUNCH), 1e-3f);
		assertEquals(1f, PulseMotionStyle.scale(0f, ui, 1f, 1.3f, PulseMotionStyle.PUNCH), 1e-3f);
	}

	@Test
	void softIsGentlerAttackThanPunch() {
		float ui = 0.4f;
		float softMid = PulseMotionStyle.scale(0.15f, ui, 1f, 1.3f, PulseMotionStyle.SOFT);
		float punchMid = PulseMotionStyle.scale(0.15f, ui, 1f, 1.3f, PulseMotionStyle.PUNCH);
		assertTrue(punchMid > softMid, "Punch rises faster early in attack");
	}

	@Test
	void elasticHasSecondaryLocalPeakBelowPrimary() {
		float ui = 0.3f;
		float primary = PulseMotionStyle.scale(ui, ui, 1f, 1.3f, PulseMotionStyle.ELASTIC);
		List<Float> release = new ArrayList<>();
		int n = 2000;
		for (int i = 1; i < n; i++) {
			float r = i / (float) n;
			float u = ui + (1f - ui) * r;
			release.add(PulseMotionStyle.scale(u, ui, 1f, 1.3f, PulseMotionStyle.ELASTIC));
		}
		float secondary = Float.NEGATIVE_INFINITY;
		boolean foundLocalMax = false;
		for (int i = 1; i < release.size() - 1; i++) {
			float a = release.get(i - 1);
			float b = release.get(i);
			float c = release.get(i + 1);
			if (b > a && b > c) {
				foundLocalMax = true;
				if (b > secondary) secondary = b;
			}
		}
		assertTrue(foundLocalMax, "Elastic release must have a local maximum");
		assertTrue(secondary > 1.02f, "secondary peak must be visually above baseline");
		assertTrue(secondary < primary - 0.02f, "secondary peak must be below Impact primary");
		assertEquals(1f, PulseMotionStyle.scale(1f, ui, 1f, 1.3f, PulseMotionStyle.ELASTIC), 1e-3f);
	}

	@Test
	void nanEnergyFallsBackToFiniteScale() {
		float s = PulseMotionStyle.scale(0.5f, 0.3f, Float.NaN, Float.POSITIVE_INFINITY, PulseMotionStyle.ELASTIC);
		assertTrue(Float.isFinite(s));
	}

	@Test
	void fromParamsDefaultsToPunch() {
		assertEquals(PulseMotionStyle.PUNCH, PulseMotionStyle.fromParams(null));
		assertEquals(PulseMotionStyle.SOFT, PulseMotionStyle.fromParams(Map.of(
			PulseMotionStyle.KEY, "soft")));
		assertEquals(PulseMotionStyle.ELASTIC, PulseMotionStyle.fromParams(Map.of(
			PulseMotionStyle.KEY, "ELASTIC")));
	}

	@Test
	void shortNonZeroAnticipationStillAttacks() {
		float ui = 1e-5f;
		float mid = PulseMotionStyle.scale(ui * 0.5f, ui, 1f, 1.3f, PulseMotionStyle.PUNCH);
		float at = PulseMotionStyle.scale(ui, ui, 1f, 1.3f, PulseMotionStyle.PUNCH);
		assertTrue(at > mid);
		assertFalse(Float.isNaN(mid));
	}
}
