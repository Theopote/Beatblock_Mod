package com.beatblock.timeline;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TimelineAnimationEventTimeContractTest {

	@Test
	void nonFiniteEventTimeIsRejected() {
		assertThrows(IllegalArgumentException.class, () -> new TimelineAnimationEvent(
			"e", Double.NaN, 1.0, "step", "t", 1f, Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new TimelineAnimationEvent(
			"e", 1.0, Double.POSITIVE_INFINITY, "step", "t", 1f, Map.of()));
	}

	@Test
	void negativeEventTimeClampsToZero() {
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"e", -2.0, 1.0, "step", "t", 1f, Map.of());
		assertEquals(0.0, event.getTimeSeconds(), 1e-12);
	}
}
