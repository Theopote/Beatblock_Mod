package com.beatblock.timeline.editor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineClockTest {

	private TimelineClock clock;

	@BeforeEach
	void setUp() {
		clock = new TimelineClock();
		clock.setDurationSeconds(10.0);
	}

	@Test
	void seekClampsToDuration() {
		clock.seek(15.0);
		assertEquals(10.0, clock.getCurrentTimeSeconds(), 1e-9);
		clock.seek(-3.0);
		assertEquals(0.0, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void updateStopsAtEndWhenNotLooping() {
		clock.setCurrentTimeSeconds(9.5);
		clock.play();
		clock.update(1.0);
		assertEquals(10.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertFalse(clock.isPlaying());
	}

	@Test
	void updateLoopsWhenEnabled() {
		clock.setCurrentTimeSeconds(9.5);
		clock.play();
		clock.update(1.0, true);
		assertEquals(0.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertTrue(clock.isPlaying());
	}

	@Test
	void playbackSpeedIsClamped() {
		clock.setPlaybackSpeed(99.0);
		assertEquals(4.0, clock.getPlaybackSpeed(), 1e-9);
		clock.setPlaybackSpeed(0.01);
		assertEquals(0.1, clock.getPlaybackSpeed(), 1e-9);
	}

	@Test
	void negativeDurationCannotProduceNegativePlayhead() {
		clock.seek(5.0);
		clock.setDurationSeconds(-2.0);
		assertEquals(0.0, clock.getDurationSeconds(), 1e-12);
		assertEquals(0.0, clock.getCurrentTimeSeconds(), 1e-12);
	}

	@Test
	void nonFiniteTimeCannotPoisonClock() {
		clock.seek(4.0);
		assertThrows(IllegalArgumentException.class, () -> clock.setDurationSeconds(Double.NaN));
		assertEquals(10.0, clock.getDurationSeconds(), 1e-12);
		assertEquals(4.0, clock.getCurrentTimeSeconds(), 1e-12);

		assertThrows(IllegalArgumentException.class, () -> clock.seek(Double.POSITIVE_INFINITY));
		assertEquals(4.0, clock.getCurrentTimeSeconds(), 1e-12);

		clock.play();
		assertThrows(IllegalArgumentException.class, () -> clock.update(Double.NaN));
		assertEquals(4.0, clock.getCurrentTimeSeconds(), 1e-12);

		assertThrows(IllegalArgumentException.class, () -> clock.setPlaybackSpeed(Double.NaN));
		assertEquals(1.0, clock.getPlaybackSpeed(), 1e-12);
	}

		@Test
		void durationShrinkClampsPlayhead() {
			clock.seek(8.0);
			clock.setDurationSeconds(3.0);
			assertEquals(3.0, clock.getDurationSeconds(), 1e-12);
			assertEquals(3.0, clock.getCurrentTimeSeconds(), 1e-12);
		}

		@Test
		void negativeDeltaCannotMoveClockBelowZero() {
			clock.seek(2.0);
			clock.play();
			assertThrows(IllegalArgumentException.class, () -> clock.update(-0.5));
			assertEquals(2.0, clock.getCurrentTimeSeconds(), 1e-12);
			assertTrue(clock.isPlaying());
		}
	}
