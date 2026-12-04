package com.beatblock.timeline.playback;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lock-free telemetry for {@link TimelineCompiler} compilation latency and
 * preview {@link CompiledTimelineSnapshot} generation-cache hit rate.
 */
public final class TimelineCompileStats {

	public record Snapshot(
		long compileCount,
		long cacheHits,
		long cacheMisses,
		double lastCompileMs,
		double averageCompileMs,
		long lastDocumentGeneration,
		int lastStageEventCount
	) {
		public double cacheHitRate() {
			long total = cacheHits + cacheMisses;
			return total > 0 ? (cacheHits * 100.0) / total : 0.0;
		}
	}

	private final AtomicLong compileCount = new AtomicLong(0L);
	private final AtomicLong totalCompileNanos = new AtomicLong(0L);
	private final AtomicLong lastCompileNanos = new AtomicLong(0L);
	private final AtomicLong cacheHits = new AtomicLong(0L);
	private final AtomicLong cacheMisses = new AtomicLong(0L);
	private final AtomicLong lastDocumentGeneration = new AtomicLong(-1L);
	private final AtomicInteger lastStageEventCount = new AtomicInteger(0);

	public void recordCompile(long durationNanos, long documentGeneration, int stageEventCount) {
		long safeNanos = Math.max(0L, durationNanos);
		compileCount.incrementAndGet();
		totalCompileNanos.addAndGet(safeNanos);
		lastCompileNanos.set(safeNanos);
		lastDocumentGeneration.set(documentGeneration);
		lastStageEventCount.set(Math.max(0, stageEventCount));
	}

	public void recordCacheHit(long documentGeneration) {
		cacheHits.incrementAndGet();
		lastDocumentGeneration.set(documentGeneration);
	}

	public void recordCacheMiss(long documentGeneration) {
		cacheMisses.incrementAndGet();
		lastDocumentGeneration.set(documentGeneration);
	}

	public Snapshot snapshot() {
		long count = compileCount.get();
		long totalNs = totalCompileNanos.get();
		long lastNs = lastCompileNanos.get();
		double lastMs = lastNs / 1_000_000.0;
		double avgMs = count > 0 ? (totalNs / 1_000_000.0) / count : 0.0;
		return new Snapshot(
			count,
			cacheHits.get(),
			cacheMisses.get(),
			lastMs,
			avgMs,
			lastDocumentGeneration.get(),
			lastStageEventCount.get()
		);
	}

	public void reset() {
		compileCount.set(0L);
		totalCompileNanos.set(0L);
		lastCompileNanos.set(0L);
		cacheHits.set(0L);
		cacheMisses.set(0L);
		lastDocumentGeneration.set(-1L);
		lastStageEventCount.set(0);
	}
}
