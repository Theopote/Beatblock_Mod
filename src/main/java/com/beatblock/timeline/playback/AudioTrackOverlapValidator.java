package com.beatblock.timeline.playback;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Main audio track: half-open clip intervals must not overlap (no mix in Phase 1.2).
 * Animation / BUILD / VFX overlaps remain allowed. Camera clips are exclusive.
 */
final class AudioTrackOverlapValidator implements TimelineValidationRule {

	@Override
	public void validate(TimelineCompileContext context, DiagnosticCollector diagnostics) {
		Track audioTrack = context.document().getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) {
			audioTrack = context.document().getTrackByType(TrackType.AUDIO);
		}
		if (audioTrack == null) return;

		List<Clip> clips = new ArrayList<>();
		for (Clip clip : audioTrack.getClips()) {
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
			if (!Double.isFinite(aStart) || !Double.isFinite(aEnd) || !(aEnd > aStart)) {
				continue;
			}
			for (int j = i + 1; j < clips.size(); j++) {
				Clip b = clips.get(j);
				double bStart = b.getStartTimeSeconds();
				double bEnd = b.getEndTimeSeconds();
				if (!Double.isFinite(bStart) || !Double.isFinite(bEnd) || !(bEnd > bStart)) {
					continue;
				}
				if (bStart >= aEnd) {
					break;
				}
				// Half-open: touching at aEnd == bStart is not an overlap.
				if (aStart < bEnd && bStart < aEnd) {
					diagnostics.add(TimelineDiagnostic.error(
						TimelineValidator.RULE_AUDIO_CLIP_OVERLAP,
						"Audio clips overlap: \"" + a.getId() + "\" [" + aStart + ", " + aEnd
							+ ") and \"" + b.getId() + "\" [" + bStart + ", " + bEnd + ")",
						a.getId(),
						Math.max(aStart, bStart)));
				}
			}
		}
	}
}
