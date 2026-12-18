package com.beatblock.timeline.rendering;

import java.util.Arrays;

/**
 * Optional timeline performance sampler. Disabled by default so editor frames do not record.
 * Samples stay in a fixed ring; nothing is logged per frame.
 */
public final class TimelinePerfSampler {

	public static final int CAPACITY = 256;

	private static volatile boolean enabled;
	private static final Object LOCK = new Object();
	private static final long[] layoutBuildNanos = new long[CAPACITY];
	private static final long[] hashNanos = new long[CAPACITY];
	private static final long[] diskReadNanos = new long[CAPACITY];
	private static final long[] diskWriteNanos = new long[CAPACITY];
	private static int layoutCount;
	private static int hashCount;
	private static int diskReadCount;
	private static int diskWriteCount;

	private TimelinePerfSampler() {}

	public static boolean isEnabled() {
		return enabled;
	}

	public static void setEnabled(boolean value) {
		enabled = value;
	}

	public static void reset() {
		synchronized (LOCK) {
			layoutCount = 0;
			hashCount = 0;
			diskReadCount = 0;
			diskWriteCount = 0;
			Arrays.fill(layoutBuildNanos, 0L);
			Arrays.fill(hashNanos, 0L);
			Arrays.fill(diskReadNanos, 0L);
			Arrays.fill(diskWriteNanos, 0L);
		}
	}

	public static void recordLayoutBuild(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			layoutBuildNanos[layoutCount % CAPACITY] = nanos;
			layoutCount++;
		}
	}

	public static void recordHash(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			hashNanos[hashCount % CAPACITY] = nanos;
			hashCount++;
		}
	}

	public static void recordDiskRead(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			diskReadNanos[diskReadCount % CAPACITY] = nanos;
			diskReadCount++;
		}
	}

	public static void recordDiskWrite(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			diskWriteNanos[diskWriteCount % CAPACITY] = nanos;
			diskWriteCount++;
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

	/** Nanoseconds. Uses the samples currently retained in the ring. */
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

	public static long maxLayoutNanos() {
		return percentileLayoutNanos(1.0);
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
}