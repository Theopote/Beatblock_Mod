package com.beatblock.client.export;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bounded single-consumer asynchronous frame processing pipeline for video export.
 * <p>
 * Decouples Minecraft's render thread (GPU frame readback) from CPU-side VFX compositing
 * ({@link GlobalVisualEffectFrameCompositor}) and blocking ffmpeg stdin pipe writes while
 * bounding peak memory to {@code capacity} RGBA frames.
 */
public final class AsyncVideoFramePipeline {

	private static final Logger LOGGER = LoggerFactory.getLogger(AsyncVideoFramePipeline.class);

	/** Default bounded queue depth (4 × ~8.3 MB at 1080p ≈ 33 MB ceiling). */
	public static final int DEFAULT_QUEUE_CAPACITY = 4;
	private static final long OFFER_POLL_MS = 100L;
	private static final long CANCEL_JOIN_TIMEOUT_MS = 1000L;
	/** Upper bound for drainAndClose so a stuck sink cannot occupy the finalizer forever (A18). */
	static final long DEFAULT_DRAIN_TIMEOUT_MS = 30_000L;

	@FunctionalInterface
	public interface FrameSink {
		void writeFrame(byte[] rgba) throws IOException;
	}

	@FunctionalInterface
	public interface FrameCompositor {
		void composite(
			byte[] rgba,
			int width,
			int height,
			@Nullable ExportVfxState vfxState,
			double timelineTimeSeconds
		);
	}

	private static final class FrameTask {
		static final FrameTask EOF = new FrameTask();

		final byte @Nullable [] rgba;
		final int width;
		final int height;
		final @Nullable ExportVfxState vfxState;
		final double timelineTimeSeconds;

		private FrameTask() {
			this.rgba = null;
			this.width = 0;
			this.height = 0;
			this.vfxState = null;
			this.timelineTimeSeconds = 0.0;
		}

		FrameTask(
			byte[] rgba,
			int width,
			int height,
			@Nullable ExportVfxState vfxState,
			double timelineTimeSeconds
		) {
			this.rgba = rgba;
			this.width = width;
			this.height = height;
			this.vfxState = vfxState;
			this.timelineTimeSeconds = timelineTimeSeconds;
		}
	}

	private final ArrayBlockingQueue<FrameTask> queue;
	private final Thread workerThread;
	private final AtomicBoolean cancelled = new AtomicBoolean(false);
	private final AtomicBoolean closed = new AtomicBoolean(false);
	private final AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
	private final AtomicInteger encodedFrames = new AtomicInteger(0);
	private final long drainTimeoutMs;

	public AsyncVideoFramePipeline(FrameSink sink) {
		this(sink, AsyncVideoFramePipeline::defaultComposite, DEFAULT_QUEUE_CAPACITY);
	}

	public AsyncVideoFramePipeline(FrameSink sink, FrameCompositor compositor, int capacity) {
		this(sink, compositor, capacity, DEFAULT_DRAIN_TIMEOUT_MS);
	}

	AsyncVideoFramePipeline(FrameSink sink, FrameCompositor compositor, int capacity, long drainTimeoutMs) {
		if (sink == null) {
			throw new IllegalArgumentException("sink must not be null");
		}
		FrameCompositor effectiveCompositor = compositor != null ? compositor : AsyncVideoFramePipeline::defaultComposite;
		this.queue = new ArrayBlockingQueue<>(Math.max(1, capacity));
		this.drainTimeoutMs = Math.max(1L, drainTimeoutMs);
		this.workerThread = new Thread(
			() -> runWorkerLoop(sink, effectiveCompositor),
			"beatblock-video-export-pipe"
		);
		this.workerThread.setDaemon(true);
		this.workerThread.start();
	}

	/**
	 * Submits a captured RGBA frame to the bounded background pipeline.
	 * Transfers ownership of {@code rgba} to the pipeline (caller must not mutate it afterward).
	 *
	 * @return {@code true} if queued; {@code false} if cancelled, closed, or worker failed
	 */
	public boolean submit(
		byte[] rgba,
		int width,
		int height,
		@Nullable ExportVfxState vfxState,
		double timelineTimeSeconds
	) throws IOException {
		if (rgba == null || rgba.length == 0) {
			return false;
		}
		rethrowIfFailed();
		if (cancelled.get() || closed.get()) {
			return false;
		}
		FrameTask task = new FrameTask(rgba, width, height, vfxState, timelineTimeSeconds);
		while (!cancelled.get() && !closed.get()) {
			rethrowIfFailed();
			try {
				if (queue.offer(task, OFFER_POLL_MS, TimeUnit.MILLISECONDS)) {
					return true;
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				cancelNow();
				return false;
			}
		}
		rethrowIfFailed();
		return false;
	}

	/**
	 * Signals end-of-stream and waits for all queued frames to finish compositing and writing.
	 * Call from the export finalizer background thread (not the Minecraft render thread).
	 */
	public void drainAndClose() throws IOException {
		if (!closed.compareAndSet(false, true)) {
			awaitWorker(CANCEL_JOIN_TIMEOUT_MS);
			rethrowIfFailed();
			return;
		}
		long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(drainTimeoutMs);
		while (!cancelled.get() && failure.get() == null && workerThread.isAlive()) {
			if (System.nanoTime() >= deadlineNanos) {
				cancelNow();
				throw new IOException(
					"Video export pipeline drain timed out after " + drainTimeoutMs + "ms");
			}
			try {
				if (queue.offer(FrameTask.EOF, OFFER_POLL_MS, TimeUnit.MILLISECONDS)) {
					break;
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				cancelNow();
				throw new IOException("Interrupted while draining video export pipeline", e);
			}
		}
		long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
		try {
			workerThread.join(Math.max(1L, remainingMs));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			cancelNow();
			throw new IOException("Interrupted while waiting for video export pipeline shutdown", e);
		}
		if (workerThread.isAlive()) {
			cancelNow();
			throw new IOException(
				"Video export pipeline drain timed out after " + drainTimeoutMs + "ms");
		}
		rethrowIfFailed();
	}

	/**
	 * Immediately aborts pending frames, drops queued RGBA buffers, and interrupts the worker.
	 */
	public void cancelNow() {
		cancelled.set(true);
		closed.set(true);
		queue.clear();
		workerThread.interrupt();
		awaitWorker(CANCEL_JOIN_TIMEOUT_MS);
	}

	public @Nullable Throwable failure() {
		return failure.get();
	}

	public int encodedFrames() {
		return encodedFrames.get();
	}

	public int queuedFrames() {
		return queue.size();
	}

	private void runWorkerLoop(FrameSink sink, FrameCompositor compositor) {
		try {
			while (!cancelled.get()) {
				FrameTask task;
				try {
					task = queue.take();
				} catch (InterruptedException e) {
					if (cancelled.get()) {
						return;
					}
					continue;
				}
				if (task == FrameTask.EOF) {
					return;
				}
				if (cancelled.get()) {
					return;
				}
				byte[] rgba = task.rgba;
				if (rgba == null) {
					continue;
				}
				if (task.vfxState != null) {
					compositor.composite(rgba, task.width, task.height, task.vfxState, task.timelineTimeSeconds);
				}
				if (cancelled.get()) {
					return;
				}
				sink.writeFrame(rgba);
				encodedFrames.incrementAndGet();
			}
		} catch (Throwable err) {
			if (!cancelled.get()) {
				failure.compareAndSet(null, err);
				LOGGER.warn("Async video export frame pipeline failed: {}", err.toString());
			}
		} finally {
			if (cancelled.get() || failure.get() != null) {
				queue.clear();
			}
		}
	}

	private void awaitWorker(long timeoutMs) {
		if (Thread.currentThread() == workerThread) {
			return;
		}
		try {
			workerThread.join(timeoutMs);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void rethrowIfFailed() throws IOException {
		Throwable err = failure.get();
		if (err == null) {
			return;
		}
		if (err instanceof IOException io) {
			throw io;
		}
		throw new IOException(err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName(), err);
	}

	private static void defaultComposite(
		byte[] rgba,
		int width,
		int height,
		@Nullable ExportVfxState vfxState,
		double timelineTimeSeconds
	) {
		if (vfxState != null) {
			GlobalVisualEffectFrameCompositor.composite(rgba, width, height, vfxState, timelineTimeSeconds);
		}
	}
}
