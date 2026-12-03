package com.beatblock.client.export;

import java.util.Locale;

/**
 * Pure-Java export throughput and ETA estimator.
 * Avoids noisy single-frame jitter by requiring a small minimum sample window before reporting ETA.
 */
public final class ExportThroughputTracker {

	private static final int MIN_FRAMES_FOR_ESTIMATE = 2;
	private static final double MIN_ELAPSED_SECONDS = 0.25;

	public record Snapshot(double renderFps, double etaSeconds) {
		public static final Snapshot UNKNOWN = new Snapshot(0.0, -1.0);
	}

	private final long startNanos;

	public ExportThroughputTracker(long startNanos) {
		this.startNanos = startNanos;
	}

	public Snapshot sample(int completedFrames, int totalFrames, long nowNanos) {
		if (completedFrames < MIN_FRAMES_FOR_ESTIMATE || totalFrames <= 0) {
			return Snapshot.UNKNOWN;
		}
		double elapsedSeconds = (nowNanos - startNanos) / 1_000_000_000.0;
		if (!Double.isFinite(elapsedSeconds) || elapsedSeconds < MIN_ELAPSED_SECONDS) {
			return Snapshot.UNKNOWN;
		}
		double fps = completedFrames / elapsedSeconds;
		if (!Double.isFinite(fps) || fps <= 0.0) {
			return Snapshot.UNKNOWN;
		}
		int remaining = Math.max(0, totalFrames - completedFrames);
		double eta = remaining / fps;
		return new Snapshot(fps, eta);
	}

	public static String formatEta(double etaSeconds) {
		if (!Double.isFinite(etaSeconds) || etaSeconds < 0.0) {
			return "--";
		}
		long totalSec = Math.max(0L, Math.round(etaSeconds));
		long hours = totalSec / 3600L;
		long minutes = (totalSec % 3600L) / 60L;
		long seconds = totalSec % 60L;
		if (hours > 0) {
			return String.format(Locale.ROOT, "%dh %02dm", hours, minutes);
		}
		if (minutes > 0) {
			return String.format(Locale.ROOT, "%dm %02ds", minutes, seconds);
		}
		return String.format(Locale.ROOT, "%ds", seconds);
	}
}
