package com.beatblock.timeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClipTimeContractTest {

	@Test
	void nonFiniteClipBoundsAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> new Clip("x", Double.NaN, 1.0));
		assertThrows(IllegalArgumentException.class, () -> new Clip("x", 0.0, Double.POSITIVE_INFINITY));
		Clip clip = new Clip("ok", 0.0, 2.0);
		assertThrows(IllegalArgumentException.class, () -> clip.setStartTimeSeconds(Double.NaN));
		assertThrows(IllegalArgumentException.class, () -> clip.setEndTimeSeconds(Double.NEGATIVE_INFINITY));
		assertEquals(0.0, clip.getStartTimeSeconds(), 1e-12);
		assertEquals(2.0, clip.getEndTimeSeconds(), 1e-12);
	}

	@Test
	void containsTimeUsesHalfOpenInterval() {
		Clip clip = new Clip("a", 0.0, 5.0);
		assertTrue(clip.containsTime(0.0));
		assertTrue(clip.containsTime(4.999));
		assertFalse(clip.containsTime(5.0));
	}
}
