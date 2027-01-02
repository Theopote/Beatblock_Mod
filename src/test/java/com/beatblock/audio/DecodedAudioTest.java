package com.beatblock.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DecodedAudioTest {

	@Test
	void normalizesNonFiniteDurationToZero() {
		assertEquals(0.0, new DecodedAudio(new float[0], 44100, Double.NaN).getDurationSeconds(), 1e-9);
		assertEquals(0.0, new DecodedAudio(new float[0], 44100, Double.POSITIVE_INFINITY).getDurationSeconds(), 1e-9);
		assertEquals(0.0, new DecodedAudio(new float[0], 44100, -1.0).getDurationSeconds(), 1e-9);
		assertEquals(2.5, new DecodedAudio(new float[0], 44100, 2.5).getDurationSeconds(), 1e-9);
	}
}
