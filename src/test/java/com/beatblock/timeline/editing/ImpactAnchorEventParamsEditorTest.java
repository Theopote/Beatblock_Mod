package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImpactAnchorEventParamsEditorTest {

	@Test
	void impactTimeTranslatesStartKeepsOffset() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.5, 0.5);
		var result = ImpactAnchorEventParamsEditor.merge(
			base,
			"Pulse",
			1.0,
			1.5,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.MUSICAL_IMPACT.name(),
				"2.0",
				"0.50",
				"1.00",
				ImpactAnchorEventParamsEditor.EditIntent.MOVE_IMPACT_TIME
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertEquals(1.5, ok.timeSeconds(), 1e-9);
		assertEquals(1.5, ok.durationSeconds(), 1e-9);
		assertEquals(0.5, ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), 1.5), 1e-9);
	}

	@Test
	void anticipationMovesStartKeepsImpactAndEnd() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "RhythmDrop", 2.0, 0.8);
		double start = 1.0;
		double duration = 2.0;
		double impact = start + 0.8;
		double end = start + duration;
		var result = ImpactAnchorEventParamsEditor.merge(
			base,
			"RhythmDrop",
			start,
			duration,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.MUSICAL_IMPACT.name(),
				"1.80",
				"0.3",
				"1.20",
				ImpactAnchorEventParamsEditor.EditIntent.CHANGE_ANTICIPATION
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertEquals(impact - 0.3, ok.timeSeconds(), 1e-9);
		assertEquals(end, ok.timeSeconds() + ok.durationSeconds(), 1e-9);
		assertEquals(impact, ok.timeSeconds() + 0.3, 1e-9);
	}

	@Test
	void releaseRejectsTrueZero() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.5, 0.5);
		var result = ImpactAnchorEventParamsEditor.merge(
			base,
			"Pulse",
			0.0,
			1.0,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.MUSICAL_IMPACT.name(),
				"0.50",
				"0.50",
				"0",
				ImpactAnchorEventParamsEditor.EditIntent.CHANGE_RELEASE
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Err.class, result);
	}

	@Test
	void legacyModeClearsOffset() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.0, 0.4);
		var result = ImpactAnchorEventParamsEditor.merge(
			base,
			"Pulse",
			0.0,
			1.0,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.LEGACY_START.name(),
				"0.40",
				"0.40",
				"0.60",
				ImpactAnchorEventParamsEditor.EditIntent.CHANGE_ANCHOR_MODE
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertTrue(ok.parameters().containsKey(ImpactAnchorTiming.KEY_MODE));
		assertTrue(!ok.parameters().containsKey(ImpactAnchorTiming.KEY_OFFSET)
			|| ImpactAnchorTiming.modeOf(ok.parameters()) == ImpactAnchorMode.LEGACY_START);
	}

	@Test
	void noneIntentPreservesHighPrecisionTimes() {
		Map<String, Object> base = ImpactAnchorConfig.withMusicalImpact(
			new HashMap<>(), "Pulse", 1.23456789, 0.123456789);
		double start = 2.34567891;
		double duration = 1.23456789;
		var result = ImpactAnchorEventParamsEditor.merge(
			base,
			"Pulse",
			start,
			duration,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.MUSICAL_IMPACT.name(),
				"2.47",
				"0.12",
				"1.11",
				ImpactAnchorEventParamsEditor.EditIntent.NONE
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertEquals(start, ok.timeSeconds(), 0.0);
		assertEquals(duration, ok.durationSeconds(), 0.0);
		assertEquals(
			0.123456789,
			ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), duration),
			0.0);
	}

	@Test
	void legacyToMusicalAppliesDefaultOffset() {
		Map<String, Object> base = ImpactAnchorConfig.withLegacyStart(new HashMap<>());
		base.put("animationType", "Pulse");
		var result = ImpactAnchorEventParamsEditor.merge(
			base,
			"Pulse",
			1.0,
			2.0,
			new ImpactAnchorEventParamsEditor.FormInput(
				ImpactAnchorMode.MUSICAL_IMPACT.name(),
				"1.00",
				"0.00",
				"2.00",
				ImpactAnchorEventParamsEditor.EditIntent.CHANGE_ANCHOR_MODE
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT, ImpactAnchorTiming.modeOf(ok.parameters()));
		assertEquals(1.0, ImpactAnchorTiming.normalizedOffsetSeconds(ok.parameters(), 2.0), 1e-9);
	}

	@Test
	void detectIntentPrefersModeThenImpact() {
		assertEquals(
			ImpactAnchorEventParamsEditor.EditIntent.CHANGE_ANCHOR_MODE,
			ImpactAnchorEventParamsEditor.detectIntent(
				ImpactAnchorMode.LEGACY_START, 1.0, 0.0, 1.0,
				ImpactAnchorMode.MUSICAL_IMPACT, "1.00", "0.00", "1.00"));
		assertEquals(
			ImpactAnchorEventParamsEditor.EditIntent.MOVE_IMPACT_TIME,
			ImpactAnchorEventParamsEditor.detectIntent(
				ImpactAnchorMode.MUSICAL_IMPACT, 1.5, 0.5, 1.0,
				ImpactAnchorMode.MUSICAL_IMPACT, "2.00", "0.50", "1.00"));
		assertEquals(
			ImpactAnchorEventParamsEditor.EditIntent.NONE,
			ImpactAnchorEventParamsEditor.detectIntent(
				ImpactAnchorMode.MUSICAL_IMPACT, 1.5, 0.5, 1.0,
				ImpactAnchorMode.MUSICAL_IMPACT, "1.50", "0.50", "1.00"));
	}
}
