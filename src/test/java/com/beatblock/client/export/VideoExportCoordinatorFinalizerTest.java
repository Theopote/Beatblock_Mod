package com.beatblock.client.export;

import com.beatblock.audio.ffmpeg.FfmpegTranscodeOutcome;
import com.beatblock.ui.notification.ToastNotificationSystem;
import com.beatblock.video.VideoExportProgress;
import com.beatblock.video.VideoExportService;
import com.beatblock.video.VideoExportSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportCoordinatorFinalizerTest {

	@TempDir
	Path tempDir;

	@Test
	void lateCancelledFinalizerCannotTouchRestartedExport() throws Exception {
		ToastNotificationSystem.clear();
		try {
			VideoExportCoordinator.ExportFinalizer finalizer = new VideoExportCoordinator.ExportFinalizer();
			Recording cancelled = new Recording();
			FakeEncoder cancelledEncoder = new FakeEncoder();
			Path cancelledTemp = Files.writeString(tempDir.resolve("cancelled.tmp"), "cancelled");
			Path cancelledOutput = tempDir.resolve("cancelled.mp4");
			AtomicInteger cancelledCleanups = new AtomicInteger();
			VideoExportCoordinator.ExportFinalizer.Context cancelledContext = context(
				1,
				new Object(),
				cancelledEncoder,
				cancelledTemp,
				cancelledOutput,
				cancelled,
				cancelledCleanups
			);
			finalizer.activate(cancelledContext);

			CountDownLatch cancelledWorkerStarted = new CountDownLatch(1);
			CountDownLatch releaseCancelledWorker = new CountDownLatch(1);
			CountDownLatch cancelledCallbackQueued = new CountDownLatch(1);
			AtomicReference<Runnable> cancelledClientCallback = new AtomicReference<>();
			AtomicInteger cancelledFinishes = new AtomicInteger();
			finalizer.start(cancelledContext, () -> {
				cancelledFinishes.incrementAndGet();
				cancelledWorkerStarted.countDown();
				try {
					if (!releaseCancelledWorker.await(5, TimeUnit.SECONDS)) {
						return new FfmpegTranscodeOutcome.Failure("test timeout");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return new FfmpegTranscodeOutcome.Failure("test interrupted");
				}
				return new FfmpegTranscodeOutcome.Success(cancelledTemp);
			}, capture(cancelledClientCallback, cancelledCallbackQueued));
			await(cancelledWorkerStarted);

			finalizer.abort(cancelledContext, "cancelled");
			assertEquals(1, cancelled.completions.get());
			assertFalse(cancelled.service.lastResult().success());
			assertEquals(1, cancelledCleanups.get());
			assertEquals(1, cancelledEncoder.closeCalls.get(), "cancelled encoder must be closed exactly once");
			assertFalse(Files.exists(cancelledTemp));
			int cancelledProgressAfterAbort = cancelled.progressUpdates.get();

			Recording restarted = new Recording();
			FakeEncoder restartedEncoder = new FakeEncoder();
			Path restartedTemp = Files.writeString(tempDir.resolve("restarted.tmp"), "encoded");
			Path restartedOutput = cancelledOutput;
			Files.writeString(restartedOutput, "old", StandardCharsets.UTF_8);
			AtomicInteger restartedCleanups = new AtomicInteger();
			VideoExportCoordinator.ExportFinalizer.Context restartedContext = context(
				2,
				new Object(),
				restartedEncoder,
				restartedTemp,
				restartedOutput,
				restarted,
				restartedCleanups
			);
			finalizer.activate(restartedContext);
			finalizer.progress(restartedContext, VideoExportProgress.State.FINALIZING, "restarting", 99);
			finalizer.progress(cancelledContext, VideoExportProgress.State.RUNNING, "late cancelled progress", 50);
			int restartedProgressBeforeLateCallback = restarted.progressUpdates.get();

			releaseCancelledWorker.countDown();
			await(cancelledCallbackQueued);
			Runnable lateCallback = cancelledClientCallback.get();
			assertNotNull(lateCallback);
			lateCallback.run();

			assertEquals(1, cancelledFinishes.get());
			assertEquals(1, cancelled.completions.get(), "late A finalizer must not complete A twice");
			assertEquals(cancelledProgressAfterAbort, cancelled.progressUpdates.get());
			assertEquals(0, restarted.completions.get(), "late A finalizer must not complete B");
			assertEquals(restartedProgressBeforeLateCallback, restarted.progressUpdates.get());
			assertEquals(0, restartedCleanups.get());
			assertEquals(0, restartedEncoder.closeCalls.get(), "late A finalizer must not close B's encoder");
			assertEquals("encoded", Files.readString(restartedTemp));
			assertEquals("old", Files.readString(restartedOutput));
			assertTrue(finalizer.isCurrent(restartedContext));

			CountDownLatch restartedCallbackQueued = new CountDownLatch(1);
			AtomicReference<Runnable> restartedClientCallback = new AtomicReference<>();
			AtomicInteger restartedFinishes = new AtomicInteger();
			finalizer.start(restartedContext, () -> {
				restartedFinishes.incrementAndGet();
				return new FfmpegTranscodeOutcome.Success(restartedTemp);
			}, capture(restartedClientCallback, restartedCallbackQueued));
			await(restartedCallbackQueued);
			Runnable restartedCallback = restartedClientCallback.get();
			assertNotNull(restartedCallback);
			restartedCallback.run();

			assertEquals(1, restartedFinishes.get());
			assertEquals(1, restarted.completions.get());
			assertTrue(restarted.service.lastResult().success());
			assertEquals(restartedOutput, restarted.service.lastResult().outputPath());
			assertEquals("encoded", Files.readString(restartedOutput));
			assertFalse(Files.exists(restartedTemp));
			assertEquals(1, restartedCleanups.get());
			assertEquals(1, restartedEncoder.closeCalls.get());

			finalizer.onFinalized(restartedContext, new FfmpegTranscodeOutcome.Success(restartedTemp));
			assertEquals(1, restarted.completions.get(), "terminal result must be latched");
		} finally {
			ToastNotificationSystem.clear();
		}
	}

	private static VideoExportCoordinator.ExportFinalizer.Context context(
		long generation,
		Object token,
		FakeEncoder encoder,
		Path tempOutput,
		Path output,
		Recording recording,
		AtomicInteger cleanups
	) {
		VideoExportSettings settings = new VideoExportSettings(output, 16, 16, 1, 0.0, 1.0, false);
		return new VideoExportCoordinator.ExportFinalizer.Context(
			generation,
			token,
			encoder,
			tempOutput,
			output,
			recording.service,
			settings,
			recording.service::onProgressUpdated,
			1,
			new AtomicBoolean(),
			() -> {
				cleanups.incrementAndGet();
				encoder.close();
				VideoExportAtomicOutput.deleteQuietly(tempOutput);
			}
		);
	}

	private static Consumer<Runnable> capture(AtomicReference<Runnable> callback, CountDownLatch queued) {
		return task -> {
			callback.set(task);
			queued.countDown();
		};
	}

	private static void await(CountDownLatch latch) throws InterruptedException {
		assertTrue(latch.await(5, TimeUnit.SECONDS), "timed out waiting for deterministic finalizer step");
	}

	private static final class Recording {
		private final VideoExportService service = VideoExportService.createForTesting();
		private final AtomicInteger completions = new AtomicInteger();
		private final AtomicInteger progressUpdates = new AtomicInteger();

		private Recording() {
			service.setCompletionListener(result -> completions.incrementAndGet());
			service.setProgressListener(progress -> progressUpdates.incrementAndGet());
		}
	}

	private static final class FakeEncoder implements AutoCloseable {
		private final AtomicInteger closeCalls = new AtomicInteger();

		@Override
		public void close() {
			closeCalls.incrementAndGet();
		}
	}
}
