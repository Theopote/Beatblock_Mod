package com.beatblock.timeline.rendering;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Optional timeline performance sampler. Disabled by default.
 * Frame samples live in a fixed ring. Percentiles are computed only when a report is requested.
 */
public final class TimelinePerfSampler {

	public static final int CAPACITY = 256;

	private static volatile boolean enabled;
	private static volatile boolean bootstrapped;
	private static final Object LOCK = new Object();

	private static final long[] layoutBuildNanos = new long[CAPACITY];
	private static final long[] hashNanos = new long[CAPACITY];
	private static final long[] diskReadNanos = new long[CAPACITY];
	private static final long[] diskWriteNanos = new long[CAPACITY];
	private static final long[] frameTotalNanos = new long[CAPACITY];
	private static final FrameSample[] frames = new FrameSample[CAPACITY];

	private static int layoutCount;
	private static int hashCount;
	private static int diskReadCount;
	private static int diskWriteCount;
	private static int frameCount;
	private static int persistRequested;
	private static int persistDeferred;
	private static int persistSucceeded;
	private static int persistFailed;
	private static String scenario = "unspecified";

	private static boolean frameOpen;
	private static long frameStartNanos;
	private static long frameId;
	private static final FrameSample current = new FrameSample();

	static {
		for (int i = 0; i < CAPACITY; i++) {
			frames[i] = new FrameSample();
		}
	}

	private TimelinePerfSampler() {}

	public static boolean isEnabled() {
		return enabled;
	}

	public static void setEnabled(boolean value) {
		enabled = value;
		if (!value) {
			frameOpen = false;
		}
	}

	public static void start() {
		setEnabled(true);
	}

	public static void stop() {
		setEnabled(false);
	}

	public static void setScenario(@Nullable String name) {
		scenario = name == null || name.isBlank() ? "unspecified" : name.trim();
	}

	public static String scenario() {
		return scenario;
	}

	/** Enable from {@code -Dbeatblock.timelinePerf=true}. Safe to call every frame. */
	public static void bootstrapFromSystemProperties() {
		if (bootstrapped) {
			return;
		}
		bootstrapped = true;
		if (!Boolean.getBoolean("beatblock.timelinePerf")) {
			return;
		}
		String named = System.getProperty("beatblock.timelinePerfScenario", "client");
		setScenario(named);
		start();
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			String export = System.getProperty("beatblock.timelinePerfExport", "timeline-perf-report.txt");
			try {
				exportTo(Path.of(export));
			} catch (IOException ignored) {
				// Diagnostic export must not affect editor shutdown.
			}
		}, "beatblock-timeline-perf-export"));
	}

	public static void reset() {
		synchronized (LOCK) {
			layoutCount = 0;
			hashCount = 0;
			diskReadCount = 0;
			diskWriteCount = 0;
			frameCount = 0;
			persistRequested = 0;
			persistDeferred = 0;
			persistSucceeded = 0;
			persistFailed = 0;
			frameOpen = false;
			frameId = 0L;
			current.clear();
			Arrays.fill(layoutBuildNanos, 0L);
			Arrays.fill(hashNanos, 0L);
			Arrays.fill(diskReadNanos, 0L);
			Arrays.fill(diskWriteNanos, 0L);
			Arrays.fill(frameTotalNanos, 0L);
			for (FrameSample frame : frames) {
				frame.clear();
			}
		}
	}

	public static void beginFrame() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			current.clear();
			frameId++;
			current.frameId = frameId;
			frameStartNanos = System.nanoTime();
			frameOpen = true;
		}
	}

	public static void endFrame() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (!frameOpen) {
				return;
			}
			current.totalCpuNanos = System.nanoTime() - frameStartNanos;
			int slot = frameCount % CAPACITY;
			frames[slot].copyFrom(current);
			frameTotalNanos[slot] = current.totalCpuNanos;
			frameCount++;
			frameOpen = false;
		}
	}

	public static void recordLayoutBuild(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			layoutBuildNanos[layoutCount % CAPACITY] = nanos;
			layoutCount++;
			if (frameOpen) {
				current.layoutBuildCount++;
				current.layoutBuildNanos += nanos;
			}
		}
	}

	public static void recordHash(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			hashNanos[hashCount % CAPACITY] = nanos;
			hashCount++;
			if (frameOpen) {
				current.hashNanos += nanos;
			}
		}
	}

	public static void recordHeaderRender(long nanos) {
		addFrameNanos(nanos, Stage.HEADER);
	}

	public static void recordContentRender(long nanos) {
		addFrameNanos(nanos, Stage.CONTENT);
	}

	public static void recordWaveformRender(long nanos) {
		addFrameNanos(nanos, Stage.WAVEFORM);
	}

	public static void recordHitTest(long nanos) {
		addFrameNanos(nanos, Stage.HIT);
	}

	public static void recordPersistDuration(long nanos) {
		addFrameNanos(nanos, Stage.PERSIST);
	}

	public static void recordRowCounts(int logicalRows, int visibleModelRows, int viewportRows, int drawnRows) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.logicalRows = logicalRows;
				current.visibleModelRows = visibleModelRows;
				current.viewportRows = viewportRows;
				current.drawnRows = drawnRows;
			}
		}
	}

	public static void addDrawnRow() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.drawnRows++;
			}
		}
	}

	public static void recordEventCounts(int totalEvents, int visitedEvents, int drawnEvents) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.totalEvents = totalEvents;
				current.visitedEvents = visitedEvents;
				current.drawnEvents = drawnEvents;
			}
		}
	}

	public static void addVisitedEvent() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.visitedEvents++;
			}
		}
	}

	public static void addDrawnEvent() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.drawnEvents++;
			}
		}
	}

	public static void setTotalEvents(int totalEvents) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.totalEvents = totalEvents;
			}
		}
	}

	public static void recordPersistRequested() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistRequested++;
		}
	}

	public static void recordPersistDeferred() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistDeferred++;
		}
	}

	public static void recordPersistSucceeded() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistSucceeded++;
		}
	}

	public static void recordPersistFailed() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistFailed++;
		}
	}

	public static void recordDiskRead(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			diskReadNanos[diskReadCount % CAPACITY] = nanos;
			diskReadCount++;
			if (frameOpen) {
				current.diskReadCount++;
				current.diskReadNanos += nanos;
			}
		}
	}

	public static void recordDiskWrite(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			diskWriteNanos[diskWriteCount % CAPACITY] = nanos;
			diskWriteCount++;
			if (frameOpen) {
				current.diskWriteCount++;
				current.diskWriteNanos += nanos;
			}
		}
	}

	public static int layoutBuildCount() {
		synchronized (LOCK) {
			return layoutCount;
		}
	}

	public static int hashCount() {
		synchronized (LOCK) {
			return hashCount;
		}
	}

	public static int diskReadCount() {
		synchronized (LOCK) {
			return diskReadCount;
		}
	}

	public static int diskWriteCount() {
		synchronized (LOCK) {
			return diskWriteCount;
		}
	}

	public static int persistRequestedCount() {
		synchronized (LOCK) {
			return persistRequested;
		}
	}

	public static int persistDeferredCount() {
		synchronized (LOCK) {
			return persistDeferred;
		}
	}

	public static int persistSucceededCount() {
		synchronized (LOCK) {
			return persistSucceeded;
		}
	}

	public static int persistFailedCount() {
		synchronized (LOCK) {
			return persistFailed;
		}
	}

	public static int frameCount() {
		synchronized (LOCK) {
			return frameCount;
		}
	}

	public static int retainedFrameCount() {
		synchronized (LOCK) {
			return Math.min(frameCount, CAPACITY);
		}
	}

	public static int currentLayoutBuildCount() {
		synchronized (LOCK) {
			return current.layoutBuildCount;
		}
	}

	public static long percentileLayoutNanos(double percentile) {
		synchronized (LOCK) {
			return percentile(layoutBuildNanos, Math.min(layoutCount, CAPACITY), percentile);
		}
	}

	public static long percentileHashNanos(double percentile) {
		synchronized (LOCK) {
			return percentile(hashNanos, Math.min(hashCount, CAPACITY), percentile);
		}
	}

	public static long percentileFrameNanos(double percentile) {
		synchronized (LOCK) {
			return percentile(frameTotalNanos, Math.min(frameCount, CAPACITY), percentile);
		}
	}

	public static long maxLayoutNanos() {
		return percentileLayoutNanos(1.0);
	}

	public static String exportReport() {
		synchronized (LOCK) {
			int retained = Math.min(frameCount, CAPACITY);
			StringBuilder out = new StringBuilder(1024);
			out.append("BeatBlock timeline performance report\n");
			out.append("scenario=").append(scenario).append('\n');
			out.append("enabled=").append(enabled).append('\n');
			out.append("capacity=").append(CAPACITY).append('\n');
			out.append("frameSamplesTotal=").append(frameCount).append('\n');
			out.append("frameSamplesRetained=").append(retained).append('\n');
			out.append("layoutBuildCount=").append(layoutCount).append('\n');
			out.append("hashCount=").append(hashCount).append('\n');
			out.append("persistRequested=").append(persistRequested).append('\n');
			out.append("persistDeferred=").append(persistDeferred).append('\n');
			out.append("persistSucceeded=").append(persistSucceeded).append('\n');
			out.append("persistFailed=").append(persistFailed).append('\n');
			out.append("diskReadCount=").append(diskReadCount).append('\n');
			out.append("diskWriteCount=").append(diskWriteCount).append('\n');
			appendPercentiles(out, "frameTotal", frameTotalNanos, retained);
			appendPercentiles(out, "layoutBuild", layoutBuildNanos, Math.min(layoutCount, CAPACITY));
			appendPercentiles(out, "hash", hashNanos, Math.min(hashCount, CAPACITY));
			appendPercentiles(out, "diskRead", diskReadNanos, Math.min(diskReadCount, CAPACITY));
			appendPercentiles(out, "diskWrite", diskWriteNanos, Math.min(diskWriteCount, CAPACITY));
			appendSlowFrames(out, retained);
			return out.toString();
		}
	}

	public static void exportTo(Path path) throws IOException {
		Path parent = path.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Files.writeString(path, exportReport(), StandardCharsets.UTF_8);
	}

	static long percentileForTests(long[] values, double percentile) {
		return percentile(values, values.length, percentile);
	}

	private static void addFrameNanos(long nanos, Stage stage) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (!frameOpen) {
				return;
			}
			switch (stage) {
				case HEADER -> current.headerNanos += nanos;
				case CONTENT -> current.contentNanos += nanos;
				case WAVEFORM -> current.waveformNanos += nanos;
				case HIT -> current.hitTestNanos += nanos;
				case PERSIST -> current.persistNanos += nanos;
			}
		}
	}

	private static void appendPercentiles(StringBuilder out, String name, long[] ring, int size) {
		out.append(name)
			.append(".samples=").append(size)
			.append(" p50ns=").append(percentile(ring, size, 0.50))
			.append(" p95ns=").append(percentile(ring, size, 0.95))
			.append(" p99ns=").append(percentile(ring, size, 0.99))
			.append(" maxns=").append(percentile(ring, size, 1.0))
			.append('\n');
	}

	private static void appendSlowFrames(StringBuilder out, int retained) {
		if (retained <= 0) {
			out.append("slowFrames=0\n");
			return;
		}
		long threshold = percentile(frameTotalNanos, retained, 0.95);
		int listed = 0;
		out.append("slowFrameThresholdNs=").append(threshold).append('\n');
		for (int i = 0; i < retained && listed < 12; i++) {
			FrameSample frame = frames[i];
			if (frame.totalCpuNanos < threshold) {
				continue;
			}
			out.append("slowFrame id=").append(frame.frameId)
				.append(" totalNs=").append(frame.totalCpuNanos)
				.append(" layoutCount=").append(frame.layoutBuildCount)
				.append(" layoutNs=").append(frame.layoutBuildNanos)
				.append(" headerNs=").append(frame.headerNanos)
				.append(" contentNs=").append(frame.contentNanos)
				.append(" waveformNs=").append(frame.waveformNanos)
				.append(" hitNs=").append(frame.hitTestNanos)
				.append(" hashNs=").append(frame.hashNanos)
				.append(" persistNs=").append(frame.persistNanos)
				.append(" drawnRows=").append(frame.drawnRows)
				.append(" viewportRows=").append(frame.viewportRows)
				.append(" drawnEvents=").append(frame.drawnEvents)
				.append('\n');
			listed++;
		}
		out.append("slowFramesListed=").append(listed).append('\n');
	}

	private static long percentile(long[] ring, int size, double percentile) {
		if (size <= 0) {
			return -1L;
		}
		long[] copy = Arrays.copyOf(ring, size);
		Arrays.sort(copy);
		int index = (int) Math.ceil(percentile * size) - 1;
		if (index < 0) {
			index = 0;
		}
		if (index >= size) {
			index = size - 1;
		}
		return copy[index];
	}

	private enum Stage { HEADER, CONTENT, WAVEFORM, HIT, PERSIST }

	static final class FrameSample {
		long frameId;
		long totalCpuNanos;
		int layoutBuildCount;
		long layoutBuildNanos;
		int logicalRows;
		int visibleModelRows;
		int viewportRows;
		int drawnRows;
		int totalEvents;
		int visitedEvents;
		int drawnEvents;
		long headerNanos;
		long contentNanos;
		long waveformNanos;
		long hitTestNanos;
		long hashNanos;
		long persistNanos;
		int diskReadCount;
		int diskWriteCount;
		long diskReadNanos;
		long diskWriteNanos;

		void clear() {
			frameId = 0L;
			totalCpuNanos = 0L;
			layoutBuildCount = 0;
			layoutBuildNanos = 0L;
			logicalRows = 0;
			visibleModelRows = 0;
			viewportRows = 0;
			drawnRows = 0;
			totalEvents = 0;
			visitedEvents = 0;
			drawnEvents = 0;
			headerNanos = 0L;
			contentNanos = 0L;
			waveformNanos = 0L;
			hitTestNanos = 0L;
			hashNanos = 0L;
			persistNanos = 0L;
			diskReadCount = 0;
			diskWriteCount = 0;
			diskReadNanos = 0L;
			diskWriteNanos = 0L;
		}

		void copyFrom(FrameSample other) {
			frameId = other.frameId;
			totalCpuNanos = other.totalCpuNanos;
			layoutBuildCount = other.layoutBuildCount;
			layoutBuildNanos = other.layoutBuildNanos;
			logicalRows = other.logicalRows;
			visibleModelRows = other.visibleModelRows;
			viewportRows = other.viewportRows;
			drawnRows = other.drawnRows;
			totalEvents = other.totalEvents;
			visitedEvents = other.visitedEvents;
			drawnEvents = other.drawnEvents;
			headerNanos = other.headerNanos;
			contentNanos = other.contentNanos;
			waveformNanos = other.waveformNanos;
			hitTestNanos = other.hitTestNanos;
			hashNanos = other.hashNanos;
			persistNanos = other.persistNanos;
			diskReadCount = other.diskReadCount;
			diskWriteCount = other.diskWriteCount;
			diskReadNanos = other.diskReadNanos;
			diskWriteNanos = other.diskWriteNanos;
		}
	}
}
