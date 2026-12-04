package com.beatblock.ui.preferences;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiThemeColorsTest {

	@Test
	void everyThemeProvidesValidRgbaTuplesAndNullFallsBackToDark() {
		for (UiTheme theme : UiTheme.values()) {
			UiThemeColors colors = UiThemeColors.forTheme(theme);
			assertValidRgba(colors.windowBg());
			assertValidRgba(colors.text());
			assertValidRgba(colors.titleBg());
			assertValidRgba(colors.titleBgActive());
			assertValidRgba(colors.titleBgCollapsed());
		}

		UiThemeColors dark = UiThemeColors.forTheme(UiTheme.DARK);
		UiThemeColors fallback = UiThemeColors.forTheme(null);
		assertArrayEquals(dark.windowBg(), fallback.windowBg());
		assertArrayEquals(dark.text(), fallback.text());
	}

	@Test
	void lightThemeHasBrightBackgroundAndDarkText() {
		UiThemeColors light = UiThemeColors.forTheme(UiTheme.LIGHT);
		assertTrue(light.windowBg()[0] > 0.8f);
		assertTrue(light.text()[0] < 0.3f);
	}

	private static void assertValidRgba(float[] rgba) {
		assertEquals(4, rgba.length);
		for (float c : rgba) {
			assertTrue(c >= 0.0f && c <= 1.0f);
		}
	}
}
