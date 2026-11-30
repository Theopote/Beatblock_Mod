package com.beatblock.client.input;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class BeatBlockInputSystemTest {

	@Test
	void resetInputStateIsSafeWithoutClient() {
		assertDoesNotThrow(BeatBlockInputSystem::resetInputState);
	}
}
