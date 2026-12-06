package com.beatblock.client.export;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.video.VideoExportSettings;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportFrameClockTest {

	@Test
	void frame600At60FpsMapsToTenSeconds() {
		VideoExportSettings settings = settings(0.0, 20.0, 60);
		assertEquals(10.0, VideoExportFrameClock.timelineTimeSeconds(settings, 600), 1e-9);
	}

	@Test
	void audioSamplePositionMatchesTimelineAtTenSeconds() {
		VideoExportSettings settings = settings(0.0, 20.0, 60);
		long sampleIndex = VideoExportFrameClock.audioSampleIndex(settings, 600, 44_100);
		assertEquals(441_000L, sampleIndex);
		assertEquals(10.0, VideoExportFrameClock.audioTimeFromSampleIndex(sampleIndex, 44_100), 1e-9);
	}

	@Test
	void exportOffsetPreservesAudioAlignmentAtLaterFrames() {
		VideoExportSettings settings = settings(5.0, 25.0, 60);
		assertEquals(10.0, VideoExportFrameClock.timelineTimeSeconds(settings, 300), 1e-9);
		assertEquals(10.0, VideoExportFrameClock.audioSourceTimeSeconds(settings, 300), 1e-9);
		assertEquals(5.0, VideoExportFrameClock.audioSourceTimeSeconds(settings, 0), 1e-9);
	}

	@Test
	void halfOpenRangeLastFrameIsBeforeEnd() {
		VideoExportSettings settings = settings(0.0, 1.0, 60);
		assertEquals(60, settings.totalFrames());
		assertEquals(1.0, settings.encodedDurationSeconds(), 1e-9);
		int last = settings.totalFrames() - 1;
		double lastTime = VideoExportFrameClock.timelineTimeSeconds(settings, last);
		assertEquals(59.0 / 60.0, lastTime, 1e-9);
		assertTrue(lastTime < settings.endTimeSeconds());
	}

	@Test
	void frameCountAndFrameClockAgreeAtExactBoundary() {
		assertAgree(5.0 / 24.0, 24);
		assertAgree(23.0 / 30.0, 30);
		assertAgree(23.0 / 60.0, 60);
		assertAgree(23.0 / 120.0, 120);
	}

	private static void assertAgree(double end, int fps) {
		VideoExportSettings settings = settings(0.0, end, fps);
		int frames = settings.totalFrames();
		double last = VideoExportFrameClock.timelineTimeSeconds(settings, frames - 1);
		double next = VideoExportFrameClock.timelineTimeSeconds(0.0, frames, fps);
		assertTrue(last < end);
		assertTrue(next >= end);
		assertEquals(last, com.beatblock.timeline.util.TimeUtils.exportFrameTimeSeconds(0.0, frames - 1, fps), 0.0);
	}

	@Test
	void exportFrameIndexOutsideRangeIsRejected() {
		VideoExportSettings settings = settings(0.0, 1.0, 60);
		assertThrows(IllegalArgumentException.class,
			() -> VideoExportFrameClock.timelineTimeSeconds(settings, 60));
		assertThrows(IllegalArgumentException.class,
			() -> VideoExportFrameClock.timelineTimeSeconds(settings, 61));
		assertThrows(IllegalArgumentException.class,
			() -> VideoExportFrameClock.audioSampleIndex(settings, 60, 44_100));
		// Unbounded overload still allows frame indices without export end.
		assertEquals(1.0, VideoExportFrameClock.timelineTimeSeconds(0.0, 60, 60), 1e-9);
	}

	@Test
	void unboundedTimelineTimeRejectsNonFiniteStartAndNonPositiveFps() {
		assertThrows(IllegalArgumentException.class,
			() -> VideoExportFrameClock.timelineTimeSeconds(Double.NaN, 0, 60));
		assertThrows(IllegalArgumentException.class,
			() -> VideoExportFrameClock.timelineTimeSeconds(0.0, 0, 0));
		assertThrows(IllegalArgumentException.class,
			() -> VideoExportFrameClock.timelineTimeSeconds(0.0, -1, 60));
	}

	private static VideoExportSettings settings(double start, double end, int fps) {
		return new VideoExportSettings(Path.of("out/export.mp4"), 1920, 1080, fps, start, end, true);
	}
}
