package com.beatblock.timeline.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimeUtilsTest {

	@Test
	void containsHalfOpenExcludesExclusiveEnd() {
		assertTrue(TimeUtils.containsHalfOpen(0, 5, 0));
		assertTrue(TimeUtils.containsHalfOpen(0, 5, 4.999));
		assertFalse(TimeUtils.containsHalfOpen(0, 5, 5));
		assertTrue(TimeUtils.containsHalfOpen(5, 10, 5));
	}

	@Test
	void halfOpenFrameCountCorrectsNearIntegerFloatNoise() {
		assertEquals(9, TimeUtils.halfOpenFrameCount(0.1, 0.4, 30));
		assertEquals(60, TimeUtils.halfOpenFrameCount(2.0, 3.0, 60));
		assertEquals(31, TimeUtils.halfOpenFrameCount(0.0, 1.01, 30));
		assertEquals(24, TimeUtils.halfOpenFrameCount(0.0, 1.0, 24));
		assertEquals(120, TimeUtils.halfOpenFrameCount(0.0, 1.0, 120));
		// Long span: relative eps must not swallow the fractional tail.
		assertEquals(60_001, TimeUtils.halfOpenFrameCount(0.0, 1000.0000005, 60));
	}

	@Test
	void requireFiniteNonNegativeRejectsNegative() {
		assertThrows(IllegalArgumentException.class,
			() -> TimeUtils.requireFiniteNonNegative(-0.1, "delta"));
		assertEquals(0.0, TimeUtils.requireFiniteNonNegative(0.0, "delta"), 1e-12);
	}

	@Test
	void clampPlayheadEnforcesInclusiveDuration() {
		assertEquals(0.0, TimeUtils.clampPlayhead(-1, 10), 1e-12);
		assertEquals(10.0, TimeUtils.clampPlayhead(99, 10), 1e-12);
		assertEquals(5.0, TimeUtils.clampPlayhead(5, 10), 1e-12);
	}

	@Test
	void requireFiniteRejectsNaNAndInfinity() {
		assertThrows(IllegalArgumentException.class, () -> TimeUtils.requireFinite(Double.NaN, "t"));
		assertThrows(IllegalArgumentException.class,
			() -> TimeUtils.requireFinite(Double.POSITIVE_INFINITY, "t"));
	}
}
