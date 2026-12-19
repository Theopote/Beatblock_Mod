package com.beatblock.timeline.rendering;

/**
 * Fixed 64-bucket log2 histogram. Percentiles are approximate and labeled as such.
 * Memory does not grow with sample count.
 */
final class TimelinePerfHistogram {

	static final int BUCKETS = 64;

	private final long[] counts = new long[BUCKETS];
	private long samples;
	private long sum;
	private long min = Long.MAX_VALUE;
	private long max = -1L;

	void observe(long value) {
		if (value < 0L) {
			value = 0L;
		}
		samples++;
		sum += value;
		if (value < min) {
			min = value;
		}
		if (value > max) {
			max = value;
		}
		int bucket = value <= 0L ? 0 : 63 - Long.numberOfLeadingZeros(value);
		if (bucket >= BUCKETS) {
			bucket = BUCKETS - 1;
		}
		counts[bucket]++;
	}

	long samples() {
		return samples;
	}

	long min() {
		return samples == 0L ? -1L : min;
	}

	long max() {
		return samples == 0L ? -1L : max;
	}

	long mean() {
		return samples == 0L ? -1L : sum / samples;
	}

	/** Exact arithmetic mean for count metrics. Timing histograms keep the integer {@link #mean()}. */
	double meanExact() {
		return samples == 0L ? -1.0 : (double) sum / (double) samples;
	}

	/** Lower edge of the bucket that contains the percentile. Approximate. */
	long approximatePercentile(double percentile) {
		if (samples <= 0L) {
			return -1L;
		}
		long target = (long) Math.ceil(percentile * samples);
		if (target < 1L) {
			target = 1L;
		}
		long seen = 0L;
		for (int i = 0; i < BUCKETS; i++) {
			seen += counts[i];
			if (seen >= target) {
				return i == 0 ? 0L : 1L << i;
			}
		}
		return max;
	}

	void clear() {
		samples = 0L;
		sum = 0L;
		min = Long.MAX_VALUE;
		max = -1L;
		java.util.Arrays.fill(counts, 0L);
	}
}
