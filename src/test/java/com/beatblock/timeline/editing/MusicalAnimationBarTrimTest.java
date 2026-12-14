package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MusicalAnimationBarTrimTest {

	@Test
	void leftTrimAllowsZeroAnticipationKeepsImpactAndEnd() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 2.0, 0.8);
		double start = 1.0;
		double duration = 2.0;
		double impact = start + 0.8;
		double end = start + duration;
		var result = MusicalAnimationBarTrim.trimLeft(base, "Pulse", start, duration, impact);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Ok.class, result);
		var ok = (MusicalAnimationBarTrim.Result.Ok) result;
		assertEquals(impact, ok.timeSeconds(), 1e-9);
		assertEquals(0.0, ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), ok.durationSeconds()), 1e-9);
		assertEquals(end, ok.timeSeconds() + ok.durationSeconds(), 1e-9);
		assertEquals(ok.durationSeconds(), ((Number) ok.parameters().get("durationSeconds")).doubleValue(), 1e-9);
	}

	@Test
	void rightTrimRejectsCrossingImpact() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "RhythmDrop", 2.0, 0.8);
		var result = MusicalAnimationBarTrim.trimRight(base, "RhythmDrop", 1.0, 2.0, 1.8);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Err.class, result);
	}

	@Test
	void rightTrimExtendsReleaseKeepsStartAndImpact() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.0, 0.4);
		double start = 2.0;
		double duration = 1.0;
		double impact = start + 0.4;
		var result = MusicalAnimationBarTrim.trimRight(base, "Pulse", start, duration, 4.0);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Ok.class, result);
		var ok = (MusicalAnimationBarTrim.Result.Ok) result;
		assertEquals(start, ok.timeSeconds(), 1e-9);
		assertEquals(0.4, ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), ok.durationSeconds()), 1e-9);
		assertEquals(impact, ok.timeSeconds() + 0.4, 1e-9);
		assertEquals(2.0, ok.durationSeconds(), 1e-9);
	}

	@Test
	void leftTrimRejectsPastImpact() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.0, 0.4);
		var result = MusicalAnimationBarTrim.trimLeft(base, "Pulse", 1.0, 1.0, 1.5);
		assertInstanceOf(MusicalAnimationBarTrim.Result.Err.class, result);
		assertTrue(((MusicalAnimationBarTrim.Result.Err) result).message().contains("Impact"));
	}
}
