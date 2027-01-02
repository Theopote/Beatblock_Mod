package com.beatblock.video;

import com.beatblock.client.export.VideoExportFrameClock;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportSettingsAndProgressTest {

	@Test
	void settingsRejectsNonPositiveFpsAndClampsRangeBounds() {
		assertThrows(IllegalArgumentException.class, () -> new VideoExportSettings(
			Path.of("out/clamped.mp4"),
			1920,
			1080,
			0,
			-5.0,
			-2.0,
			false
		));
		assertThrows(IllegalArgumentException.class, () -> new VideoExportSettings(
			Path.of("out/neg-fps.mp4"),
			1920,
			1080,
			-30,
			0.0,
			1.0,
			false
		));

		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/clamped-range.mp4"),
			1920,
			1080,
			30,
			-5.0,
			-2.0,
			false
		);
		assertEquals(30, settings.fps());
		assertEquals(0.0, settings.startTimeSeconds(), 1e-9);
		assertEquals(0.01, settings.endTimeSeconds(), 1e-9);
		assertEquals(0.01, settings.durationSeconds(), 1e-9);
		assertEquals(1, settings.totalFrames());
		assertEquals(1.0 / 30.0, settings.encodedDurationSeconds(), 1e-9);
	}

	@Test
	void settingsRejectsNullOutputPathAndNonPositiveDimensions() {
		assertThrows(NullPointerException.class, () -> new VideoExportSettings(
			null, 1920, 1080, 30, 0.0, 1.0, false));
		assertThrows(IllegalArgumentException.class, () -> new VideoExportSettings(
			Path.of("out/zero-width.mp4"), 0, 1080, 30, 0.0, 1.0, false));
		assertThrows(IllegalArgumentException.class, () -> new VideoExportSettings(
			Path.of("out/negative-height.mp4"), 1920, -1, 30, 0.0, 1.0, false));
	}

	@Test
	void settingsComputesHalfOpenFrameCountAndAlignedDuration() {
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/half-open.mp4"),
			1280,
			720,
			60,
			2.0,
			3.0,
			true
		);

		assertEquals(1.0, settings.durationSeconds(), 1e-9);
		assertEquals(60, settings.totalFrames());
		assertEquals(1.0, settings.encodedDurationSeconds(), 1e-9);

		VideoExportSettings fractional = new VideoExportSettings(
			Path.of("out/fractional.mp4"),
			1280,
			720,
			30,
			0.0,
			1.01,
			true
		);
		assertEquals(31, fractional.totalFrames());
		assertEquals(31.0 / 30.0, fractional.encodedDurationSeconds(), 1e-9);
	}

	@Test
	void exportNonZeroStartDoesNotAddExtraFrame() {
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/noise.mp4"), 1280, 720, 30, 0.1, 0.4, true);
		assertEquals(9, settings.totalFrames());
		double last = VideoExportFrameClock.timelineTimeSeconds(settings, settings.totalFrames() - 1);
		assertTrue(last < settings.endTimeSeconds());
	}

	@Test
	void exportRangeWithFractionalFrameCountDoesNotLoseFrame() {
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/frac.mp4"), 1280, 720, 30, 0.0, 1.01, true);
		assertEquals(31, settings.totalFrames());
	}

	@Test
	void lastExportFramePrecedesEnd() {
		for (int fps : new int[] {24, 30, 60, 120}) {
			VideoExportSettings settings = new VideoExportSettings(
				Path.of("out/fps-" + fps + ".mp4"), 1280, 720, fps, 0.0, 1.0, true);
			int last = settings.totalFrames() - 1;
			double lastTime = VideoExportFrameClock.timelineTimeSeconds(settings, last);
			assertTrue(lastTime < settings.endTimeSeconds(), "fps=" + fps);
		}
	}

	@Test
	void invalidExportTimeIsRejected() {
		assertThrows(IllegalArgumentException.class, () -> new VideoExportSettings(
			Path.of("out/bad.mp4"), 1280, 720, 30, Double.NaN, 1.0, false));
		assertThrows(IllegalArgumentException.class, () -> new VideoExportSettings(
			Path.of("out/bad.mp4"), 1280, 720, 30, 0.0, Double.POSITIVE_INFINITY, false));
	}

	@Test
	void progressCompatConstructorAndTransitionsPreserveThroughputFields() {
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/progress.mp4"),
			1920,
			1080,
			60,
			0.0,
			2.0,
			true
		);

		VideoExportProgress compat = new VideoExportProgress(
			VideoExportProgress.State.RUNNING, settings, 25, "working", 30, 120
		);
		assertEquals(0.0, compat.renderFps(), 1e-9);
		assertEquals(-1.0, compat.etaSeconds(), 1e-9);

		VideoExportProgress starting = VideoExportProgress.starting(settings);
		assertEquals(VideoExportProgress.State.STARTING, starting.state());
		assertEquals(120, starting.totalFrames());
		assertEquals(0, starting.percent());

		VideoExportProgress tracked = new VideoExportProgress(
			VideoExportProgress.State.RUNNING, settings, 50, "half", 60, 120, 24.5, 2.45
		);
		VideoExportProgress nextFrame = tracked.withFrameProgress(61, "next", 51);
		assertEquals(VideoExportProgress.State.RUNNING, nextFrame.state());
		assertEquals(61, nextFrame.currentFrame());
		assertEquals(24.5, nextFrame.renderFps(), 1e-9);
		assertEquals(2.45, nextFrame.etaSeconds(), 1e-9);

		VideoExportProgress finalizing = nextFrame.withState(VideoExportProgress.State.FINALIZING, "mux", 99);
		assertEquals(VideoExportProgress.State.FINALIZING, finalizing.state());
		assertEquals(99, finalizing.percent());
		assertEquals(61, finalizing.currentFrame());
		assertTrue(finalizing.renderFps() > 0.0);
	}
}
