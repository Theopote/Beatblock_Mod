package com.beatblock.ui.preferences;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiPreferencesTest {

	@TempDir
	Path tempDir;

	@BeforeEach
	void setUp() {
		System.setProperty("beatblock.test.configDir", tempDir.toString());
		UiPreferences.resetForTests();
	}

	@AfterEach
	void tearDown() {
		UiPreferences.resetForTests();
		System.clearProperty("beatblock.test.configDir");
	}

	@Test
	void themeAndRenderBudgetPersistAcrossReload() {
		assertEquals(UiTheme.DARK, UiPreferences.theme());
		assertTrue(UiPreferences.setTheme(UiTheme.HIGH_CONTRAST));
		assertTrue(UiPreferences.setAnimatedBlockRenderBudget(8192));

		UiPreferences.resetForTests();
		assertEquals(UiTheme.HIGH_CONTRAST, UiPreferences.theme());
		assertEquals(8192, UiPreferences.animatedBlockRenderBudget());
	}

	@Test
	void renderBudgetIsClampedToValidRange() {
		UiPreferences.setAnimatedBlockRenderBudget(10);
		assertEquals(256, UiPreferences.animatedBlockRenderBudget());

		UiPreferences.setAnimatedBlockRenderBudget(100_000);
		assertEquals(16_384, UiPreferences.animatedBlockRenderBudget());
	}

	@Test
	void resetAppearanceAndShortcutsRestoresDefaults() {
		UiPreferences.setTheme(UiTheme.LIGHT);
		assertTrue(UiPreferences.resetAppearanceAndShortcuts());
		assertEquals(UiTheme.DARK, UiPreferences.theme());
		assertEquals(BeatBlockShortcutId.UNDO.defaultChord(), UiPreferences.shortcut(BeatBlockShortcutId.UNDO));
	}
}
