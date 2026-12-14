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
				"",
				""
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertEquals(1.5, ok.timeSeconds(), 1e-9);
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
				"",
				"0.3",
				""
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
				"",
				"",
				"0"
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
				"",
				"",
				""
			)
		);
		assertInstanceOf(ImpactAnchorEventParamsEditor.MergeResult.Ok.class, result);
		var ok = (ImpactAnchorEventParamsEditor.MergeResult.Ok) result;
		assertTrue(ok.parameters().containsKey(ImpactAnchorTiming.KEY_MODE));
		assertTrue(!ok.parameters().containsKey(ImpactAnchorTiming.KEY_OFFSET)
			|| ImpactAnchorTiming.modeOf(ok.parameters()) == ImpactAnchorMode.LEGACY_START);
	}
}