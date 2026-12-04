package com.beatblock.ui.preferences;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShortcutValidationTest {

	@Test
	void defaultsValidateAndNormalizeCleanly() {
		EnumMap<BeatBlockShortcutId, String> drafts = defaults();
		ShortcutValidation.Result result = ShortcutValidation.validate(drafts);
		assertTrue(result.ok());
		assertEquals("", result.firstErrorOrEmpty());

		drafts.put(BeatBlockShortcutId.SAVE_PROJECT, "ctrl+alt+s");
		Map<BeatBlockShortcutId, String> normalized = ShortcutValidation.normalizeDraft(drafts);
		assertEquals("Ctrl+Alt+S", normalized.get(BeatBlockShortcutId.SAVE_PROJECT));
	}

	@Test
	void validateReportsSyntaxErrorsAndDuplicateBindings() {
		EnumMap<BeatBlockShortcutId, String> invalid = defaults();
		invalid.put(BeatBlockShortcutId.UNDO, "NotAKey");
		ShortcutValidation.Result invalidResult = ShortcutValidation.validate(invalid);
		assertFalse(invalidResult.ok());
		assertFalse(invalidResult.firstErrorOrEmpty().isBlank());

		EnumMap<BeatBlockShortcutId, String> conflict = defaults();
		conflict.put(BeatBlockShortcutId.COPY, conflict.get(BeatBlockShortcutId.CUT));
		ShortcutValidation.Result conflictResult = ShortcutValidation.validate(conflict);
		assertFalse(conflictResult.ok());
		assertFalse(conflictResult.firstErrorOrEmpty().isBlank());
	}

	private static EnumMap<BeatBlockShortcutId, String> defaults() {
		EnumMap<BeatBlockShortcutId, String> map = new EnumMap<>(BeatBlockShortcutId.class);
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			map.put(id, id.defaultChord());
		}
		return map;
	}
}
