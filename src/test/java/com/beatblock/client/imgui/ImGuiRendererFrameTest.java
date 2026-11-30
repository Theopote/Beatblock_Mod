package com.beatblock.client.imgui;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ImGuiRendererFrameTest {

	@Test
	void uninitializedBeginFrameRejectsAndClearsStaleDrawData() throws Exception {
		ImGuiRenderer renderer = ImGuiRenderer.getInstance();
		Field initialized = ImGuiRenderer.class.getDeclaredField("initialized");
		Field frameInProgress = ImGuiRenderer.class.getDeclaredField("frameInProgress");
		Field drawDataReady = ImGuiRenderer.class.getDeclaredField("drawDataReady");
		initialized.setAccessible(true);
		frameInProgress.setAccessible(true);
		drawDataReady.setAccessible(true);

		boolean oldInitialized = initialized.getBoolean(renderer);
		boolean oldFrameInProgress = frameInProgress.getBoolean(renderer);
		boolean oldDrawDataReady = drawDataReady.getBoolean(renderer);
		try {
			initialized.setBoolean(renderer, false);
			frameInProgress.setBoolean(renderer, false);
			drawDataReady.setBoolean(renderer, true);

			assertFalse(renderer.beginFrame());
			assertFalse(renderer.hasPendingDrawData());
			assertDoesNotThrow(renderer::resetInputState);
		} finally {
			initialized.setBoolean(renderer, oldInitialized);
			frameInProgress.setBoolean(renderer, oldFrameInProgress);
			drawDataReady.setBoolean(renderer, oldDrawDataReady);
		}
	}
}
