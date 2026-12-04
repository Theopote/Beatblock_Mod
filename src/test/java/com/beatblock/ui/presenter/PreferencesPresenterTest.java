package com.beatblock.ui.presenter;

import com.beatblock.ui.preferences.BeatBlockShortcutId;
import com.beatblock.ui.preferences.UiPreferences;
import com.beatblock.ui.preferences.UiTheme;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreferencesPresenterTest {

	@TempDir
	Path tempDir;

	private PreferencesPresenter presenter;

	@BeforeEach
	void setUp() {
		System.setProperty("beatblock.test.configDir", tempDir.toString());
		UiPreferences.resetForTests();
		presenter = new PreferencesPresenter();
	}

	@AfterEach
	void tearDown() {
		UiPreferences.resetForTests();
		System.clearProperty("beatblock.test.configDir");
	}

	@Test
	void applyThemePersistsAndHandlesNullFallbackToDark() {
		PresenterResult light = presenter.applyTheme(UiTheme.LIGHT);
		assertTrue(light.ok());
		assertEquals(UiTheme.LIGHT, presenter.theme());

		PresenterResult fallback = presenter.applyTheme(null);
		assertTrue(fallback.ok());
		assertEquals(UiTheme.DARK, presenter.theme());
	}

	@Test
	void applyAnimatedBlockRenderBudgetClampsAndPersists() {
		PresenterResult normal = presenter.applyAnimatedBlockRenderBudget(4096);
		assertTrue(normal.ok());
		assertEquals(4096, presenter.animatedBlockRenderBudget());

		PresenterResult tooLow = presenter.applyAnimatedBlockRenderBudget(1);
		assertTrue(tooLow.ok());
		assertTrue(presenter.animatedBlockRenderBudget() >= 256);

		PresenterResult tooHigh = presenter.applyAnimatedBlockRenderBudget(999_999);
		assertTrue(tooHigh.ok());
		assertTrue(presenter.animatedBlockRenderBudget() <= 16_384);
	}

	@Test
	void saveAndResetShortcutsRoundTrip() {
		EnumMap<BeatBlockShortcutId, String> drafts = new EnumMap<>(BeatBlockShortcutId.class);
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			drafts.put(id, id.defaultChord());
		}
		drafts.put(BeatBlockShortcutId.OPEN_PROJECT, "ctrl+shift+o");

		PresenterResult saved = presenter.saveShortcuts(drafts);
		assertTrue(saved.ok());
		Map<BeatBlockShortcutId, String> all = presenter.allShortcuts();
		assertEquals("Ctrl+Shift+O", all.get(BeatBlockShortcutId.OPEN_PROJECT));

		PresenterResult reset = presenter.resetShortcuts();
		assertTrue(reset.ok());
		assertEquals(BeatBlockShortcutId.OPEN_PROJECT.defaultChord(), presenter.allShortcuts().get(BeatBlockShortcutId.OPEN_PROJECT));
	}

	@Test
	void saveShortcutsRejectsConflictingChords() {
		EnumMap<BeatBlockShortcutId, String> drafts = new EnumMap<>(BeatBlockShortcutId.class);
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			drafts.put(id, id.defaultChord());
		}
		drafts.put(BeatBlockShortcutId.OPEN_PROJECT, BeatBlockShortcutId.SAVE_PROJECT.defaultChord());

		PresenterResult res = presenter.saveShortcuts(drafts);
		assertFalse(res.ok());
		assertFalse(res.messageOrEmpty().isBlank());
	}

	@Test
	void resetAppearanceAndShortcutsRestoresThemeAndDefaults() {
		presenter.applyTheme(UiTheme.LIGHT);
		PresenterResult res = presenter.resetAppearanceAndShortcuts();
		assertTrue(res.ok());
		assertEquals(UiTheme.DARK, presenter.theme());
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			assertEquals(id.defaultChord(), presenter.allShortcuts().get(id));
		}
	}
}
