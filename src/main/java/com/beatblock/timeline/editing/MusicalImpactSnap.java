package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Musical Impact beat-snap math (AE.1.3 Phase D).
 * Snap Impact Time, then {@code newStart = snappedImpact − offset}.
 * Refuse snaps that would push start below zero (no silent truncation).
 */
public final class MusicalImpactSnap {

	private MusicalImpactSnap() {
	}

	public sealed interface Result {
		record Applied(double startSeconds, double impactSeconds) implements Result {}
		/** Snap candidate illegal; keep unsnapped start. */
		record Refused(double startSeconds) implements Result {}
	}

	public static boolean isMusical(
		@Nullable String animationType,
		@Nullable Map<String, Object> params
	) {
		return ImpactAnchorTiming.usesMusicalImpact(animationType, params);
	}

	/**
	 * @param proposedStartSeconds proposed event start after mouse delta (before snap)
	 * @param snappedImpactSeconds Impact Time after {@link com.beatblock.timeline.util.SnapSystem}
	 * @param offsetSeconds musical offset (Anticipation)
	 */
	public static Result resolveStartFromSnappedImpact(
		double proposedStartSeconds,
		double snappedImpactSeconds,
		double offsetSeconds
	) {
		double offset = Math.max(0.0, offsetSeconds);
		double newStart = snappedImpactSeconds - offset;
		if (newStart < 0.0) {
			return new Result.Refused(Math.max(0.0, proposedStartSeconds));
		}
		return new Result.Applied(newStart, snappedImpactSeconds);
	}

	/**
	 * Marker drag: clamp snapped impact into {@code [start, start+duration)} so Release stays positive.
	 */
	public static double clampImpactForMarker(
		double snappedImpactSeconds,
		double startSeconds,
		double durationSeconds
	) {
		double start = Math.max(0.0, startSeconds);
		double duration = Math.max(0.01, durationSeconds);
		double endExclusive = start + duration;
		double impact = snappedImpactSeconds;
		if (impact < start) {
			impact = start;
		}
		// Keep strictly positive release: offset < duration
		double maxImpact = Math.nextDown(endExclusive);
		if (!(maxImpact > start)) {
			return start;
		}
		if (impact > maxImpact) {
			impact = maxImpact;
		}
		return impact;
	}

	public static double offsetFromImpact(double startSeconds, double impactSeconds) {
		return Math.max(0.0, impactSeconds - Math.max(0.0, startSeconds));
	}
}
