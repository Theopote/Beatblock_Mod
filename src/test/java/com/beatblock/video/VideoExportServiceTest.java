package com.beatblock.video;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportServiceTest {

	private static VideoExportSettings sampleSettings() {
		return new VideoExportSettings(
			Path.of("out/service-test.mp4"),
			1920,
			1080,
			60,
			0.0,
			5.0,
			true
		);
	}

	@Test
	void createForClientRejectsNullExecutor() {
		assertThrows(IllegalArgumentException.class, () -> VideoExportService.createForClient(null));
	}

	@Test
	void createForTestingStartsIdle() {
		VideoExportService service = VideoExportService.createForTesting();

		assertFalse(service.isExporting());
		assertNull(service.activeProgress());
		assertNull(service.lastResult());
	}

	@Test
	void startExportRejectsNullAndPreventsConcurrentStarts() {
		List<Runnable> queued = new ArrayList<>();
		VideoExportService service = VideoExportService.createForClient(queued::add);
		List<VideoExportProgress> progressEvents = new ArrayList<>();
		service.setProgressListener(progressEvents::add);

		assertFalse(service.startExport(null));
		assertTrue(queued.isEmpty());

		VideoExportSettings settings = sampleSettings();
		assertTrue(service.startExport(settings));
		assertTrue(service.isExporting());
		assertNotNull(service.activeProgress());
		assertEquals(VideoExportProgress.State.STARTING, service.activeProgress().state());
		assertEquals(300, service.activeProgress().totalFrames());
		assertEquals(1, queued.size());
		assertEquals(1, progressEvents.size());

		// Second start while exporting is rejected and does not enqueue another coordinator call.
		assertFalse(service.startExport(settings));
		assertEquals(1, queued.size());
	}

	@Test
	void cancelExportOnlyDispatchesWhileExporting() {
		List<Runnable> queued = new ArrayList<>();
		VideoExportService service = VideoExportService.createForClient(queued::add);

		service.cancelExport();
		assertTrue(queued.isEmpty(), "cancelExport while idle should be a no-op");

		assertTrue(service.startExport(sampleSettings()));
		assertEquals(1, queued.size());

		service.cancelExport();
		assertEquals(2, queued.size(), "cancelExport while active should dispatch to clientExecutor");
	}

	@Test
	void progressAndCompletionLifecycleNotifiesListenersAndClearsActiveState() {
		List<Runnable> queued = new ArrayList<>();
		VideoExportService service = VideoExportService.createForClient(queued::add);
		List<VideoExportProgress> progressEvents = new ArrayList<>();
		List<VideoExportService.VideoExportResult> completions = new ArrayList<>();
		service.setProgressListener(progressEvents::add);
		service.setCompletionListener(completions::add);

		VideoExportSettings settings = sampleSettings();
		assertTrue(service.startExport(settings));

		VideoExportProgress running = new VideoExportProgress(
			VideoExportProgress.State.RUNNING, settings, 50, "frame 150/300", 150, 300, 32.5, 4.6
		);
		service.onProgressUpdated(running);
		assertTrue(service.isExporting());
		assertEquals(running, service.activeProgress());

		VideoExportProgress finalizing = running.withState(VideoExportProgress.State.FINALIZING, "finalizing", 99);
		service.onProgressUpdated(finalizing);
		assertTrue(service.isExporting());
		assertEquals(VideoExportProgress.State.FINALIZING, service.activeProgress().state());

		VideoExportProgress done = finalizing.withState(VideoExportProgress.State.SUCCEEDED, "done", 100);
		VideoExportService.VideoExportResult result = new VideoExportService.VideoExportResult(
			true, settings.outputPath(), "done", done
		);
		service.onCompleted(result);

		assertFalse(service.isExporting());
		assertNull(service.activeProgress());
		assertEquals(result, service.lastResult());
		assertEquals(4, progressEvents.size());
		assertEquals(VideoExportProgress.State.SUCCEEDED, progressEvents.getLast().state());
		assertEquals(1, completions.size());
		assertEquals(result, completions.getFirst());

		service.clearLastResult();
		assertNull(service.lastResult());
	}
}
