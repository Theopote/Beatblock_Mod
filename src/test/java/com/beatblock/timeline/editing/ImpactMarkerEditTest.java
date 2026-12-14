package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ImpactMarkerEditTest {

	@Test
	void markerDragKeepsStartAndEndChangesOffset() {
		double start = 1.0;
		double duration = 2.0;
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "RhythmDrop", duration, 0.6);
		var result = ImpactMarkerEdit.applyOffset(base, "RhythmDrop", start, duration, 2.2);
		assertInstanceOf(ImpactMarkerEdit.Result.Ok.class, result);
		var ok = (ImpactMarkerEdit.Result.Ok) result;
		assertEquals(1.2, ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), duration), 1e-9);
		assertEquals(start + 1.2, ok.impactTimeSeconds(), 1e-9);
	}

	@Test
	void markerCannotReachTrueZeroRelease() {
		double start = 0.0;
		double duration = 1.0;
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", duration, 0.4);
		var result = ImpactMarkerEdit.applyOffset(base, "Pulse", start, duration, 10.0);
		assertInstanceOf(ImpactMarkerEdit.Result.Ok.class, result);
		var ok = (ImpactMarkerEdit.Result.Ok) result;
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), duration);
		org.junit.jupiter.api.Assertions.assertTrue(offset < duration);
	}
}