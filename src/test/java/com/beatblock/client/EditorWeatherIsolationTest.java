package com.beatblock.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorWeatherIsolationTest {

	@AfterEach
	void reset() {
		EditorWeatherIsolation.resetForTest();
	}

	@Test
	void acquireDefaultsToClearAndKeepsNativeBaseline() {
		EditorWeatherIsolation.acquireForTest(7, 0.8f, 0.4f);
		assertTrue(EditorWeatherIsolation.isActive());
		assertEquals(0f, EditorWeatherIsolation.visualRain(), 1e-6f);
		assertEquals(0f, EditorWeatherIsolation.visualThunder(), 1e-6f);
		assertEquals(0.8f, EditorWeatherIsolation.nativeRain(), 1e-6f);
		assertEquals(0.4f, EditorWeatherIsolation.nativeThunder(), 1e-6f);
	}

	@Test
	void timelineWeatherDoesNotReplaceNativeBaseline() {
		EditorWeatherIsolation.acquireForTest(7, 1f, 1f);
		EditorWeatherIsolation.setPresentation(1f, 0f);
		assertEquals(1f, EditorWeatherIsolation.visualRain(), 1e-6f);
		assertEquals(0f, EditorWeatherIsolation.visualThunder(), 1e-6f);
		assertEquals(1f, EditorWeatherIsolation.nativeRain(), 1e-6f);
		EditorWeatherIsolation.setPresentationClear();
		assertEquals(0f, EditorWeatherIsolation.visualRain(), 1e-6f);
		assertTrue(EditorWeatherIsolation.suppressNativeLightning());
	}

	@Test
	void stormPresentationAllowsLightningVisuals() {
		EditorWeatherIsolation.acquireForTest(3, 0f, 0f);
		EditorWeatherIsolation.setPresentation(1f, 1f);
		assertFalse(EditorWeatherIsolation.suppressNativeLightning());
	}

	@Test
	void releaseTargetsAreTheLatestNativeValues() {
		EditorWeatherIsolation.acquireForTest(9, 0.5f, 0f);
		assertTrue(EditorWeatherIsolation.captureNativeRain(null, 0.1f) == false);
		EditorWeatherIsolation.resetForTest();
		EditorWeatherIsolation.acquireForTest(9, 0.5f, 0.2f);
		assertEquals(0.5f, EditorWeatherIsolation.nativeRain(), 1e-6f);
		assertEquals(0.2f, EditorWeatherIsolation.nativeThunder(), 1e-6f);
	}
}
