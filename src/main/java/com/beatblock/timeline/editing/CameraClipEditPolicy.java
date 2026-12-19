package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.util.TimeUtils;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Exclusive camera-track intervals. Half-open {@code [start, end)}.
 * Touching endpoints are legal. Animation tracks are out of scope.
 * <p>
 * Mouse drag may preview across neighbors and only commit legal gaps.
 * Keyboard nudge keeps neighbor-barrier clamping, but legacy overlaps may escape
 * into a legal gap.
 */
public final class CameraClipEditPolicy {

	public static final double MIN_DURATION_SECONDS = 0.05;

	private CameraClipEditPolicy() {}

	public static boolean isCameraTrack(@Nullable Track track) {
		return track != null
			&& (track.getType() == TrackType.CAMERA || Timeline.TRACK_ID_CAMERA.equals(track.getId()));
	}

	/** Finite, non-negative start, strictly positive length. */
	public static boolean isValidInterval(double start, double end) {
		return Double.isFinite(start)
			&& Double.isFinite(end)
			&& start >= 0.0
			&& end > start;
	}

	/** Half-open overlap: {@code a.start < b.end && b.start < a.end}. */
	public static boolean intervalsOverlapHalfOpen(double aStart, double aEnd, double bStart, double bEnd) {
		if (!isValidInterval(aStart, aEnd) || !isValidInterval(bStart, bEnd)) {
			return false;
		}
		return aStart < bEnd && bStart < aEnd;
	}

	public static boolean containsTime(double start, double end, double timeSeconds) {
		return isValidInterval(start, end) && TimeUtils.containsHalfOpen(start, end, timeSeconds);
	}

	public static boolean wouldOverlap(
		@Nullable Track track,
		@Nullable String excludeClipId,
		double start,
		double end
	) {
		return wouldOverlap(track, excludeClipId, start, end, Set.of());
	}

	public static boolean wouldOverlap(
		@Nullable Track track,
		@Nullable String excludeClipId,
		double start,
		double end,
		@Nullable Set<String> alsoExclude
	) {
		if (track == null || !isCameraTrack(track) || !isValidInterval(start, end)) {
			return false;
		}
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			String id = other.getId();
			if (excludeClipId != null && excludeClipId.equals(id)) continue;
			if (alsoExclude != null && alsoExclude.contains(id)) continue;
			if (intervalsOverlapHalfOpen(start, end, other.getStartTimeSeconds(), other.getEndTimeSeconds())) {
				return true;
			}
		}
		return false;
	}

	public static boolean isProposedBoundsLegal(
		@Nullable Track track,
		@Nullable String clipId,
		double start,
		double end
	) {
		if (!isCameraTrack(track)) {
			return true;
		}
		if (!isValidInterval(start, end)) {
			return false;
		}
		return !wouldOverlap(track, clipId, start, end);
	}

	/**
	 * Mouse-drag preview start: free horizontal placement (may overlap while dragging).
	 * Commit must still require {@link #isProposedBoundsLegal}.
	 */
	public static double resolveDragPreviewStart(double desiredStart) {
		if (!Double.isFinite(desiredStart)) {
			return 0.0;
		}
		return Math.max(0.0, desiredStart);
	}

	/**
	 * Keyboard / blocked move: keep duration and stop at neighbor boundaries.
	 * Legacy overlapping clips may move into any legal gap (not locked in place).
	 */
	public static double resolveBlockedMoveStart(
		@Nullable Track track,
		@Nullable String clipId,
		double desiredStart,
		double durationSeconds,
		double currentStart
	) {
		return resolveBlockedMoveStart(track, clipId, desiredStart, durationSeconds, currentStart, Set.of());
	}

	public static double resolveBlockedMoveStart(
		@Nullable Track track,
		@Nullable String clipId,
		double desiredStart,
		double durationSeconds,
		double currentStart,
		@Nullable Set<String> alsoExclude
	) {
		if (track == null || !isCameraTrack(track) || !(durationSeconds > 0.0) || !Double.isFinite(desiredStart)) {
			return Math.max(0.0, desiredStart);
		}
		double current = Math.max(0.0, currentStart);
		Set<String> exclude = alsoExclude != null ? alsoExclude : Set.of();
		boolean currentlyOverlapping = wouldOverlap(
			track, clipId, current, current + durationSeconds, exclude);
		double desired = Math.max(0.0, desiredStart);
		if (currentlyOverlapping) {
			// Escape path for legacy projects: allow any legal drop, else stay put.
			if (isProposedBoundsLegal(track, clipId, desired, desired + durationSeconds)
				&& !wouldOverlap(track, clipId, desired, desired + durationSeconds, exclude)) {
				return desired;
			}
			return current;
		}
		double low = 0.0;
		double high = Double.POSITIVE_INFINITY;
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			String id = other.getId();
			if (clipId != null && clipId.equals(id)) continue;
			if (exclude.contains(id)) continue;
			double os = other.getStartTimeSeconds();
			double oe = other.getEndTimeSeconds();
			if (!isValidInterval(os, oe)) continue;
			if (current + durationSeconds <= os) {
				high = Math.min(high, os - durationSeconds);
			} else if (current >= oe) {
				low = Math.max(low, oe);
			}
		}
		if (high < low) {
			return current;
		}
		double start = desired;
		if (start < low) start = low;
		if (start > high) start = high;
		return Math.max(0.0, start);
	}

	public static double clampTrimStart(
		@Nullable Track track,
		@Nullable String clipId,
		double proposedStart,
		double end,
		double minDuration
	) {
		return clampTrimStart(track, clipId, proposedStart, end, minDuration, proposedStart);
	}

	/**
	 * @param currentStart fallback when the trimmed interval would be illegal
	 */
	public static double clampTrimStart(
		@Nullable Track track,
		@Nullable String clipId,
		double proposedStart,
		double end,
		double minDuration,
		double currentStart
	) {
		double min = minDuration > 0.0 ? minDuration : MIN_DURATION_SECONDS;
		double start = Math.max(0.0, Math.min(proposedStart, end - min));
		if (track == null || !isCameraTrack(track)) {
			return start;
		}
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			if (clipId != null && clipId.equals(other.getId())) continue;
			double os = other.getStartTimeSeconds();
			double oe = other.getEndTimeSeconds();
			if (!isValidInterval(os, oe)) continue;
			if (oe <= end && intervalsOverlapHalfOpen(start, end, os, oe)) {
				start = Math.max(start, oe);
			}
		}
		start = Math.min(start, end - min);
		if (!isValidInterval(start, end) || wouldOverlap(track, clipId, start, end)) {
			double fallback = Math.max(0.0, Math.min(currentStart, end - min));
			if (!isValidInterval(fallback, end) || wouldOverlap(track, clipId, fallback, end)) {
				return currentStart;
			}
			return fallback;
		}
		return start;
	}

	public static double clampTrimEnd(
		@Nullable Track track,
		@Nullable String clipId,
		double start,
		double proposedEnd,
		double minDuration
	) {
		return clampTrimEnd(track, clipId, start, proposedEnd, minDuration, proposedEnd);
	}

	/**
	 * @param currentEnd fallback when the trimmed interval would be illegal
	 */
	public static double clampTrimEnd(
		@Nullable Track track,
		@Nullable String clipId,
		double start,
		double proposedEnd,
		double minDuration,
		double currentEnd
	) {
		double min = minDuration > 0.0 ? minDuration : MIN_DURATION_SECONDS;
		double end = Math.max(start + min, proposedEnd);
		if (track == null || !isCameraTrack(track)) {
			return end;
		}
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			if (clipId != null && clipId.equals(other.getId())) continue;
			double os = other.getStartTimeSeconds();
			double oe = other.getEndTimeSeconds();
			if (!isValidInterval(os, oe)) continue;
			if (os >= start && intervalsOverlapHalfOpen(start, end, os, oe)) {
				end = Math.min(end, os);
			}
		}
		end = Math.max(end, start + min);
		if (!isValidInterval(start, end) || wouldOverlap(track, clipId, start, end)) {
			double fallback = Math.max(start + min, currentEnd);
			if (!isValidInterval(start, fallback) || wouldOverlap(track, clipId, start, fallback)) {
				return currentEnd;
			}
			return fallback;
		}
		return end;
	}

	public static boolean plannedIntervalsConflict(@Nullable List<double[]> intervals) {
		if (intervals == null || intervals.size() < 2) {
			return false;
		}
		List<double[]> copy = new ArrayList<>(intervals);
		copy.sort(Comparator.comparingDouble(a -> a[0]));
		for (int i = 1; i < copy.size(); i++) {
			double[] prev = copy.get(i - 1);
			double[] next = copy.get(i);
			if (intervalsOverlapHalfOpen(prev[0], prev[1], next[0], next[1])) {
				return true;
			}
		}
		return false;
	}

	public record Overlap(
		String clipIdA,
		String clipIdB,
		double startA,
		double endA,
		double startB,
		double endB,
		double overlapStart,
		double overlapEnd
	) {}

	public static List<Overlap> findOverlaps(@Nullable Track track) {
		List<Overlap> out = new ArrayList<>();
		if (track == null || !isCameraTrack(track)) {
			return out;
		}
		List<Clip> clips = new ArrayList<>();
		for (Clip clip : track.getClips()) {
			if (clip != null) clips.add(clip);
		}
		clips.sort(Comparator
			.comparingDouble(Clip::getStartTimeSeconds)
			.thenComparingDouble(Clip::getEndTimeSeconds)
			.thenComparing(Clip::getId, Comparator.nullsFirst(String::compareTo)));
		for (int i = 0; i < clips.size(); i++) {
			Clip a = clips.get(i);
			double aStart = a.getStartTimeSeconds();
			double aEnd = a.getEndTimeSeconds();
			if (!isValidInterval(aStart, aEnd)) continue;
			for (int j = i + 1; j < clips.size(); j++) {
				Clip b = clips.get(j);
				double bStart = b.getStartTimeSeconds();
				double bEnd = b.getEndTimeSeconds();
				if (!isValidInterval(bStart, bEnd)) continue;
				if (bStart >= aEnd) break;
				if (intervalsOverlapHalfOpen(aStart, aEnd, bStart, bEnd)) {
					out.add(new Overlap(
						a.getId(),
						b.getId(),
						aStart,
						aEnd,
						bStart,
						bEnd,
						Math.max(aStart, bStart),
						Math.min(aEnd, bEnd)
					));
				}
			}
		}
		return out;
	}
}
