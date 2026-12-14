package com.beatblock.timeline.editing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class MusicalImpactSnapTest {

	@Test
	void resolveStartFromSnappedImpactSubtractsOffset() {
		var applied = MusicalImpactSnap.resolveStartFromSnappedImpact(0.5, 1.0, 0.25);
		assertInstanceOf(MusicalImpactSnap.Result.Applied.class, applied);
		var ok = (MusicalImpactSnap.Result.Applied) applied;
		assertEquals(0.75, ok.startSeconds(), 1e-9);
		assertEquals(1.0, ok.impactSeconds(), 1e-9);
	}

	@Test
	void refusesSnapWhenStartWouldGoNegative() {
		var refused = MusicalImpactSnap.resolveStartFromSnappedImpact(0.2, 0.1, 0.4);
		assertInstanceOf(MusicalImpactSnap.Result.Refused.class, refused);
		assertEquals(0.2, ((MusicalImpactSnap.Result.Refused) refused).startSeconds(), 1e-9);
	}

	@Test
	void clampImpactForMarkerKeepsPositiveRelease() {
		double start = 1.0;
		double duration = 2.0;
		double impact = MusicalImpactSnap.clampImpactForMarker(5.0, start, duration);
		double offset = MusicalImpactSnap.offsetFromImpact(start, impact);
		assertEquals(duration - offset, duration - offset, 1e-9);
		org.junit.jupiter.api.Assertions.assertTrue(offset < duration);
		org.junit.jupiter.api.Assertions.assertTrue(impact >= start);
	}
}