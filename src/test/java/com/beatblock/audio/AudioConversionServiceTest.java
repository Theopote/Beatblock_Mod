package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioConversionServiceTest {

	@TempDir
	Path tempDir;

	@Test
	void createForClientRejectsNullDispatcher() {
		assertThrows(IllegalArgumentException.class, () ->
			AudioConversionService.createForClient(null));
	}

	@Test
	void createForTestingBuildsServiceWithoutClientDispatcher() {
		AudioConversionService service = AudioConversionService.createForTesting();
		try {
			assertNotNull(service);
		} finally {
			service.shutdown();
		}
	}

	@Test
	void dispatchesProgressAndCompletionThroughConfiguredDispatcher() throws Exception {
		Path input = Files.writeString(tempDir.resolve("ready.mp3"), "audio");
		List<Runnable> queuedCallbacks = new ArrayList<>();
		List<Integer> progress = new ArrayList<>();
		AtomicReference<Path> completed = new AtomicReference<>();

		AudioConversionService service = AudioConversionService.createForClient(queuedCallbacks::add);
		try {
			service.convertToMp3Async(
				input,
				(message, percent) -> progress.add(percent),
				completed::set,
				error -> {}
			).get(5, TimeUnit.SECONDS);

			assertNull(completed.get());
			assertEquals(2, queuedCallbacks.size());
			queuedCallbacks.forEach(Runnable::run);
			assertEquals(List.of(100), progress);
			assertEquals(input, completed.get());
			Thread worker = Thread.getAllStackTraces().keySet().stream()
				.filter(thread -> "beatblock-audio-converter".equals(thread.getName()))
				.findFirst()
				.orElseThrow();
			assertTrue(worker.isDaemon());
		} finally {
			service.shutdown();
		}
	}

	@Test
	void shutdownCancelsQueuedWorkAndSuppressesDelayedCallbacks() throws Exception {
		var started = new CountDownLatch(1);
		var callbacks = new ArrayList<Runnable>();
		var completed = new AtomicReference<Path>();
		Path input = Files.writeString(tempDir.resolve("ready.mp3"), "audio");
		try (var service = AudioConversionService.createForClient(action -> {
			callbacks.add(action);
			started.countDown();
			try {
				new CountDownLatch(1).await(5, TimeUnit.SECONDS);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		})) {
			var first = service.convertToMp3Async(input, null, completed::set, error -> {});
			assertTrue(started.await(3, TimeUnit.SECONDS));
			var queued = service.convertToMp3Async(input, null, completed::set, error -> {});
			service.shutdown();
			first.get(2, TimeUnit.SECONDS);
			assertTrue(queued.isCancelled());
			assertThrows(RejectedExecutionException.class,
				() -> service.convertToMp3Async(input, null, completed::set, error -> {}));
			callbacks.forEach(Runnable::run);
			assertNull(completed.get());
		}
	}
}
