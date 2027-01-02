package com.beatblock.client.export;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsyncVideoFramePipelineTest {

	@Test
	void processesFramesInOrderOffCallerThreadAndDrainsCleanly() throws Exception {
		List<Integer> writtenIds = Collections.synchronizedList(new ArrayList<>());
		AtomicReference<Thread> compositorThread = new AtomicReference<>();
		Thread callerThread = Thread.currentThread();

		AsyncVideoFramePipeline pipeline = new AsyncVideoFramePipeline(
			rgba -> writtenIds.add(rgba[0] & 0xFF),
			(rgba, w, h, vfx, t) -> {
				compositorThread.set(Thread.currentThread());
				rgba[0] = (byte) ((rgba[0] & 0xFF) + 100);
			},
			2
		);

		ExportVfxState vfx = new ExportVfxState(null, null);
		for (int i = 0; i < 6; i++) {
			byte[] frame = new byte[]{(byte) i, 0, 0, (byte) 255};
			assertTrue(pipeline.submit(frame, 1, 1, vfx, i * 0.05));
		}
		pipeline.drainAndClose();

		assertEquals(6, pipeline.encodedFrames());
		assertEquals(List.of(100, 101, 102, 103, 104, 105), writtenIds);
		assertNotEquals(callerThread, compositorThread.get());
	}

	@Test
	void sinkIoFailurePropagatesOnDrainAndStopsAcceptingFurtherFrames() throws Exception {
		AsyncVideoFramePipeline pipeline = new AsyncVideoFramePipeline(
			rgba -> { throw new IOException("broken ffmpeg pipe"); },
			(rgba, w, h, vfx, t) -> {},
			2
		);

		pipeline.submit(new byte[]{1, 2, 3, 4}, 1, 1, null, 0.0);
		IOException thrown = assertThrows(IOException.class, pipeline::drainAndClose);
		assertTrue(thrown.getMessage().contains("broken ffmpeg pipe"));
		assertTrue(pipeline.failure() instanceof IOException);
	}

	@Test
	void cancelNowUnblocksQueuedFramesQuickly() throws Exception {
		CountDownLatch enteredSink = new CountDownLatch(1);
		CountDownLatch blockSink = new CountDownLatch(1);

		AsyncVideoFramePipeline pipeline = new AsyncVideoFramePipeline(
			rgba -> {
				enteredSink.countDown();
				try {
					blockSink.await(5, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			},
			(rgba, w, h, vfx, t) -> {},
			2
		);

		assertTrue(pipeline.submit(new byte[]{1, 0, 0, 0}, 1, 1, null, 0.0));
		assertTrue(enteredSink.await(2, TimeUnit.SECONDS));
		assertTrue(pipeline.submit(new byte[]{2, 0, 0, 0}, 1, 1, null, 0.05));

		long startMs = System.currentTimeMillis();
		pipeline.cancelNow();
		long elapsedMs = System.currentTimeMillis() - startMs;

		assertTrue(elapsedMs < 1500, "cancelNow took too long: " + elapsedMs + "ms");
		assertEquals(0, pipeline.queuedFrames());
	}

	@Test
	void drainAndCloseTimesOutInsteadOfBlockingForeverOnStuckSink() throws Exception {
		CountDownLatch enteredSink = new CountDownLatch(1);
		CountDownLatch releaseSink = new CountDownLatch(1);
		AsyncVideoFramePipeline pipeline = new AsyncVideoFramePipeline(
			rgba -> {
				enteredSink.countDown();
				boolean released = false;
				while (!released) {
					try {
						released = releaseSink.await(5, TimeUnit.SECONDS);
					} catch (InterruptedException ignored) {
						// Simulate a sink stuck in a native pipe write that ignores interrupts.
					}
				}
			},
			(rgba, w, h, vfx, t) -> {},
			2,
			300L
		);
		try {
			assertTrue(pipeline.submit(new byte[]{1, 0, 0, 0}, 1, 1, null, 0.0));
			assertTrue(enteredSink.await(2, TimeUnit.SECONDS));
			long startMs = System.currentTimeMillis();
			IOException thrown = assertThrows(IOException.class, pipeline::drainAndClose);
			long elapsedMs = System.currentTimeMillis() - startMs;
			assertTrue(elapsedMs < 5000, "drainAndClose took too long: " + elapsedMs + "ms");
			assertTrue(thrown.getMessage().contains("timed out"), thrown.getMessage());
		} finally {
			releaseSink.countDown();
			pipeline.cancelNow();
		}
	}
}
