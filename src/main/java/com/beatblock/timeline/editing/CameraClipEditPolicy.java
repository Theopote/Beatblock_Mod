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

/**
 * Exclusive camera-track intervals. Half-open {@code [start, end)}.
 * Touching endpoints are legal. Animation tracks are out of scope.
 */
public final class CameraClipEditPolicy {

	public static final double MIN_DURATION_SECONDS = 0.05;

	private CameraClipEditPolicy() {}

	public static boolean isCameraTrack(@Nullable Track track) {
		return track != null
			&& (track.getType() == TrackType.CAMERA || Timeline.TRACK_ID_CAMERA.equals(track.getId()));
	}

	public static boolean isValidInterval(double start, double end) {
		return Double.isFinite(start) && Double.isFinite(end) && end > start;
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
		if (track == null || !isCameraTrack(track) || !isValidInterval(start, end)) {
			return false;
		}
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			if (excludeClipId != null && excludeClipId.equals(other.getId())) continue;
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
	 * Keep clip duration and stop at the neighboring camera clip boundary.
	 * A legacy overlapping clip stays at {@code currentStart} until the user repairs it.
	 */
	public static double resolveBlockedMoveStart(
		@Nullable Track track,
		@Nullable String clipId,
		double desiredStart,
		double durationSeconds,
		double currentStart
	) {
		if (track == null || !isCameraTrack(track) || !(durationSeconds > 0.0) || !Double.isFinite(desiredStart)) {
			return Math.max(0.0, desiredStart);
		}
		double current = Math.max(0.0, currentStart);
		if (wouldOverlap(track, clipId, current, current + durationSeconds)) {
			return current;
		}
		double low = 0.0;
		double high = Double.POSITIVE_INFINITY;
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			if (clipId != null && clipId.equals(other.getId())) continue;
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
		double start = Math.max(0.0, desiredStart);
		if (start < low) start = low;
		if (start > high) start = high;
		if (start < 0.0) start = 0.0;
		return start;
	}

	public static double clampTrimStart(
		@Nullable Track track,
		@Nullable String clipId,
		double proposedStart,
		double end,
		double minDuration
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
		return Math.min(start, end - min);
	}

	public static double clampTrimEnd(
		@Nullable Track track,
		@Nullable String clipId,
		double start,
		double proposedEnd,
		double minDuration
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
		return Math.max(end, start + min);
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
