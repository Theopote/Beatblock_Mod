package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;

import org.jspecify.annotations.Nullable;

/**
 * Shared audio-clip layout constraints (BB-174).
 * <p>
 * Half-open intervals {@code [start, end)} must not overlap on the audio track.
 * Used by Move / Trim / Paste / Duplicate / Properties.
 */
public final class AudioClipEditConstraints {

	private AudioClipEditConstraints() {}

	public static boolean isAudioTrack(@Nullable Track track) {
		return track != null
			&& (track.getType() == TrackType.AUDIO || Timeline.TRACK_ID_AUDIO.equals(track.getId()));
	}

	/** Half-open overlap: touching at an endpoint is allowed. */
	public static boolean intervalsOverlapHalfOpen(
		double aStart,
		double aEnd,
		double bStart,
		double bEnd
	) {
		if (!(aEnd > aStart) || !(bEnd > bStart)) return false;
		if (!Double.isFinite(aStart) || !Double.isFinite(aEnd)
			|| !Double.isFinite(bStart) || !Double.isFinite(bEnd)) {
			return false;
		}
		return aStart < bEnd && bStart < aEnd;
	}

	/**
	 * @return {@code true} if {@code [start, end)} overlaps any other clip on {@code track}
	 *         (excluding {@code excludeClipId}).
	 */
	public static boolean wouldOverlap(
		@Nullable Track track,
		@Nullable String excludeClipId,
		double start,
		double end
	) {
		if (track == null || !isAudioTrack(track) || !(end > start)) return false;
		for (Clip other : track.getClips()) {
			if (other == null) continue;
			if (excludeClipId != null && excludeClipId.equals(other.getId())) continue;
			if (intervalsOverlapHalfOpen(
				start, end, other.getStartTimeSeconds(), other.getEndTimeSeconds())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Resolve a move start that does not overlap neighbors. If {@code desiredStart} is legal,
	 * returns it; otherwise returns {@code fallbackStart} (caller should keep prior bounds).
	 */
	public static double resolveNonOverlappingMoveStart(
		@Nullable Track track,
		@Nullable String clipId,
		double desiredStart,
		double durationSeconds,
		double fallbackStart
	) {
		if (!isAudioTrack(track) || !(durationSeconds > 0.0)) {
			return Math.max(0.0, desiredStart);
		}
		double start = Math.max(0.0, desiredStart);
		double end = start + durationSeconds;
		if (!wouldOverlap(track, clipId, start, end)) {
			return start;
		}
		return Math.max(0.0, fallbackStart);
	}

	/**
	 * Whether proposed trim/move bounds are legal for an audio clip (no overlap with others).
	 */
	public static boolean isProposedBoundsLegal(
		@Nullable Track track,
		@Nullable String clipId,
		double start,
		double end
	) {
		if (!isAudioTrack(track)) return true;
		if (!(end > start) || !Double.isFinite(start) || !Double.isFinite(end)) return false;
		return !wouldOverlap(track, clipId, start, end);
	}
}
