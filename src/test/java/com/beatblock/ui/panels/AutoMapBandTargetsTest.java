package com.beatblock.ui.panels;

import com.beatblock.ui.presenter.StageTargetOption;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AutoMapBandTargetsTest {
	private final StageTargetOption a = new StageTargetOption("a", "Alpha");
	private final StageTargetOption b = new StageTargetOption("b", "Beta");

	@Test
	void defaultsFillAllBandsOnlyWhenTargetsExist() {
		assertEquals(List.of(), AutoMapSettingsPanel.bandTargets(List.of(), List.of()));
		assertEquals(List.of("a", "a", "a"), AutoMapSettingsPanel.bandTargets(List.of(), List.of(a)));
		assertEquals(List.of("a", "b", "a"), AutoMapSettingsPanel.bandTargets(List.of(), List.of(a, b)));
	}

	@Test
	void renamedTargetRetainsItsBandAfterSorting() {
		var targets = List.of(b, new StageTargetOption("a", "Zulu"));
		var saved = List.of("a", "b", "b");
		var ids = AutoMapSettingsPanel.bandTargets(saved, targets);
		assertEquals(saved, ids);
		assertFalse(AutoMapSettingsPanel.hasMissingTarget(ids, targets));
	}

	@Test
	void deletedTargetNeedsExplicitReplacement() {
		var saved = List.of("a", "b", "a");
		var ids = AutoMapSettingsPanel.bandTargets(saved, List.of(a));
		assertEquals(saved, ids);
		assertTrue(AutoMapSettingsPanel.hasMissingTarget(ids, List.of(a)));
		assertTrue(AutoMapSettingsPanel.hasMissingTarget(ids, List.of()));
		ids.set(1, "a");
		assertFalse(AutoMapSettingsPanel.hasMissingTarget(ids, List.of(a)));
		assertEquals("b", saved.get(1));
	}
}
