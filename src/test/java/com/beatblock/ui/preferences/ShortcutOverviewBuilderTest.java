package com.beatblock.ui.preferences;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShortcutOverviewBuilderTest {

	@Test
	void buildIncludesEveryShortcutIdAndFlagsCustomBindings() {
		EnumMap<BeatBlockShortcutId, String> bindings = new EnumMap<>(BeatBlockShortcutId.class);
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			bindings.put(id, id.defaultChord());
		}
		bindings.put(BeatBlockShortcutId.OPEN_PROJECT, "ctrl+alt+o");

		ShortcutOverviewBuilder.Snapshot snapshot = ShortcutOverviewBuilder.build(bindings);
		assertEquals(BeatBlockShortcutId.values().length, snapshot.rows().size());
		assertFalse(snapshot.hasConflicts());
		assertTrue(snapshot.conflictMessages().isEmpty());

		ShortcutOverviewBuilder.Row openRow = snapshot.rows().stream()
			.filter(r -> r.id() == BeatBlockShortcutId.OPEN_PROJECT)
			.findFirst()
			.orElseThrow();
		assertTrue(openRow.customized());
		assertEquals("Ctrl+Alt+O", openRow.currentChord());
		assertEquals(BeatBlockShortcutId.OPEN_PROJECT.defaultChord(), openRow.defaultChord());
	}

	@Test
	void buildReportsConflictsWhenTwoActionsShareChord() {
		EnumMap<BeatBlockShortcutId, String> bindings = new EnumMap<>(BeatBlockShortcutId.class);
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			bindings.put(id, id.defaultChord());
		}
		bindings.put(BeatBlockShortcutId.COPY, BeatBlockShortcutId.CUT.defaultChord());

		ShortcutOverviewBuilder.Snapshot snapshot = ShortcutOverviewBuilder.build(bindings);
		assertTrue(snapshot.hasConflicts());
		assertFalse(snapshot.conflictMessages().isEmpty());
	}
}
