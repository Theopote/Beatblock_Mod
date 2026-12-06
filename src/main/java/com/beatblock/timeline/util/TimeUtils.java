package com.beatblock.timeline.util;

/**
 * Timeline time math helpers (stateless).
 * <p>
 * Authority unit is {@code double} seconds. See {@code docs/TIME_SEMANTICS.md}.
 */
public final class TimeUtils {

	private TimeUtils() {}

	/** 根据可见范围与宽度计算合适网格步长（秒） */
	public static double gridStep(double viewStart, double viewEnd, float zoom) {
		double range = Math.max(0.01, viewEnd - viewStart);
		if (range > 30) return 5;
		if (range > 10) return 2;
		if (range > 2) return 1;
		return 0.5;
	}

	public static double requireFinite(double value, String name) {
		if (!Double.isFinite(value)) {
			throw new IllegalArgumentException(name + " must be finite");
		}
		return value;
	}

	public static double requireFiniteNonNegative(double value, String name) {
		requireFinite(value, name);
		if (value < 0.0) {
			throw new IllegalArgumentException(name + " must be >= 0");
		}
		return value;
	}

	/**
	 * Playhead invariant: {@code 0 ≤ time ≤ duration} after both values are confirmed finite.
	 */
	public static double clampPlayhead(double timeSeconds, double durationSeconds) {
		requireFinite(timeSeconds, "timeSeconds");
		requireFinite(durationSeconds, "durationSeconds");
		double duration = Math.max(0.0, durationSeconds);
		if (timeSeconds < 0.0) {
			return 0.0;
		}
		if (timeSeconds > duration) {
			return duration;
		}
		return timeSeconds;
	}

	/** Half-open interval membership: {@code start ≤ t < end}. */
	public static boolean containsHalfOpen(double startSeconds, double endSeconds, double timeSeconds) {
		return timeSeconds >= startSeconds && timeSeconds < endSeconds;
	}

	/**
	 * Frame count for half-open export range {@code [start, end)} at the given fps:
	 * largest {@code N ≥ 1} such that frame {@code N-1} samples at {@code start + (N-1)/fps < end}.
	 * Adjusts a {@code ceil(span*fps)} candidate by actual sampling times (avoids relative-eps
	 * swallowing valid fractional tails on long exports, and dropping near-integer float noise extras).
	 */
	public static int halfOpenFrameCount(double startSeconds, double endSeconds, int fps) {
		requireFinite(startSeconds, "startSeconds");
		requireFinite(endSeconds, "endSeconds");
		if (fps <= 0) {
			throw new IllegalArgumentException("fps must be positive");
		}
		if (!(endSeconds > startSeconds)) {
			throw new IllegalArgumentException("endSeconds must be > startSeconds");
		}
		double span = endSeconds - startSeconds;
		double exact = span * (double) fps;
		if (!Double.isFinite(exact) || exact > Integer.MAX_VALUE) {
			throw new IllegalArgumentException("frame count overflows int range");
		}
		int frames = (int) Math.ceil(exact);
		if (frames < 1) {
			frames = 1;
		}
		double invFps = 1.0 / (double) fps;
		while (frames > 1 && startSeconds + (frames - 1) * invFps >= endSeconds) {
			frames--;
		}
		while (startSeconds + frames * invFps < endSeconds) {
			if (frames == Integer.MAX_VALUE) {
				throw new IllegalArgumentException("frame count overflows int range");
			}
			frames++;
		}
		return frames;
	}
}
