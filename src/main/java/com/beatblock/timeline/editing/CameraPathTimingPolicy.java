package com.beatblock.timeline.editing;

import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Shared Move / Trim / Stretch contract for Camera clip timing (BB-172 / BB-190).
 * <p>
 * Canvas edge resize and Properties clip timing both classify and remap through this policy
 * so the same bounds edit yields the same keyframe times.
 */
public final class CameraPathTimingPolicy {

	private static final double EPS = 1e-9;

	public enum Mode {
		/** Keep duration and relative spacing; shift by {@code newStart - oldStart}. */
		MOVE,
		/** Crop the path window; keep absolute keyframe times (no boundary pile-up). */
		TRIM,
		/** Remap interior times proportionally across the new duration. */
		STRETCH
	}

	private CameraPathTimingPolicy() {}

	/**
	 * Infers timing mode from bounds deltas.
	 * <p>
	 * BB-195: a fixed start/end with duration change is treated as {@link Mode#TRIM}
	 * (non-destructive window crop). Callers that intend proportional remapping must pass
	 * {@link Mode#STRETCH} explicitly via {@link #resolve(Mode, double, double, double, double)}.
	 */
	public static Mode classify(
		double oldStart,
		double oldEnd,
		double newStart,
		double newEnd
	) {
		double oldDur = oldEnd - oldStart;
		double newDur = newEnd - newStart;
		if (approx(oldDur, newDur)) {
			return Mode.MOVE;
		}
		if (approx(oldStart, newStart) || approx(oldEnd, newEnd)) {
			return Mode.TRIM;
		}
		return Mode.STRETCH;
	}

	/**
	 * Resolves an optional explicit edit intent (BB-195).
	 * Canvas edge resize should pass {@link Mode#TRIM}; Properties Stretch actions pass
	 * {@link Mode#STRETCH}. {@code null} falls back to {@link #classify}.
	 */
	public static Mode resolve(
		@Nullable Mode explicitIntent,
		double oldStart,
		double oldEnd,
		double newStart,
		double newEnd
	) {
		if (explicitIntent != null) {
			return explicitIntent;
		}
		return classify(oldStart, oldEnd, newStart, newEnd);
	}

	/**
	 * Remaps event times for a Camera clip bounds change.
	 * <p>
	 * {@link EventType#CAMERA_SEGMENT} heads stay pinned to {@code newStart}.
	 * Trim keeps absolute times for keyframes (including those that fall outside the new
	 * half-open range) so multiple keys are never forced onto one boundary.
	 */
	public static Map<String, Double> remapEventTimes(
		Mode mode,
		@Nullable Map<String, Double> originalTimes,
		@Nullable Map<String, EventType> typesById,
		double oldStart,
		double oldEnd,
		double newStart,
		double newEnd
	) {
		Objects.requireNonNull(mode, "mode");
		if (originalTimes == null || originalTimes.isEmpty()) {
			return Map.of();
		}
		Map<String, EventType> types = typesById != null ? typesById : Map.of();
		return switch (mode) {
			case MOVE -> remapMove(originalTimes, types, oldStart, newStart);
			case TRIM -> remapTrim(originalTimes, types, newStart);
			case STRETCH -> remapStretch(originalTimes, types, oldStart, oldEnd, newStart, newEnd);
		};
	}

	public static Map<String, Double> remapEventTimes(
		Mode mode,
		@Nullable Iterable<? extends TimelineEvent> events,
		double oldStart,
		double oldEnd,
		double newStart,
		double newEnd
	) {
		Map<String, Double> times = new HashMap<>();
		Map<String, EventType> types = new HashMap<>();
		if (events != null) {
			for (TimelineEvent event : events) {
				if (event == null || event.getId() == null) continue;
				times.put(event.getId(), event.getTimeSeconds());
				types.put(event.getId(), event.getType());
			}
		}
		return remapEventTimes(mode, times, types, oldStart, oldEnd, newStart, newEnd);
	}

	/** Half-open clamp used only when an edit must force membership (non-Trim legacy paths). */
	public static double clampHalfOpen(double timeSeconds, double startSeconds, double endSeconds) {
		if (!(endSeconds > startSeconds)) {
			return Math.max(0.0, startSeconds);
		}
		if (timeSeconds < startSeconds) {
			return startSeconds;
		}
		if (timeSeconds >= endSeconds) {
			return Math.nextDown(endSeconds);
		}
		return timeSeconds;
	}

	private static Map<String, Double> remapMove(
		Map<String, Double> originalTimes,
		Map<String, EventType> types,
		double oldStart,
		double newStart
	) {
		double delta = newStart - oldStart;
		Map<String, Double> out = new HashMap<>();
		for (Map.Entry<String, Double> entry : originalTimes.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) continue;
			if (types.get(entry.getKey()) == EventType.CAMERA_SEGMENT) {
				out.put(entry.getKey(), Math.max(0.0, newStart));
			} else {
				out.put(entry.getKey(), Math.max(0.0, entry.getValue() + delta));
			}
		}
		return out;
	}

	private static Map<String, Double> remapTrim(
		Map<String, Double> originalTimes,
		Map<String, EventType> types,
		double newStart
	) {
		Map<String, Double> out = new HashMap<>();
		for (Map.Entry<String, Double> entry : originalTimes.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) continue;
			if (types.get(entry.getKey()) == EventType.CAMERA_SEGMENT) {
				out.put(entry.getKey(), Math.max(0.0, newStart));
			} else {
				// Keep absolute time — keys outside the new window stay outside (no pile-up).
				out.put(entry.getKey(), Math.max(0.0, entry.getValue()));
			}
		}
		return out;
	}

	private static Map<String, Double> remapStretch(
		Map<String, Double> originalTimes,
		Map<String, EventType> types,
		double oldStart,
		double oldEnd,
		double newStart,
		double newEnd
	) {
		double oldDur = Math.max(EPS, oldEnd - oldStart);
		double newDur = Math.max(EPS, newEnd - newStart);
		Map<String, Double> out = new HashMap<>();
		for (Map.Entry<String, Double> entry : originalTimes.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) continue;
			if (types.get(entry.getKey()) == EventType.CAMERA_SEGMENT) {
				out.put(entry.getKey(), Math.max(0.0, newStart));
				continue;
			}
			double u = (entry.getValue() - oldStart) / oldDur;
			double mapped = newStart + u * newDur;
			out.put(entry.getKey(), Math.max(0.0, mapped));
		}
		return out;
	}

	private static boolean approx(double a, double b) {
		return Math.abs(a - b) <= EPS;
	}
}
