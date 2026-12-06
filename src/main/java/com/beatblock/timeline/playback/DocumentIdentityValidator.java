package com.beatblock.timeline.playback;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;

import java.util.HashSet;
import java.util.Set;

/**
 * Timeline-wide identity: non-blank unique track / clip / event IDs.
 * Event uniqueness is checked on clip-contained {@link TimelineEvent}s (the document source of
 * truth). Stage-animation views are projections of those same events and are not re-scanned here.
 */
final class DocumentIdentityValidator implements TimelineValidationRule {

	@Override
	public void validate(TimelineCompileContext context, DiagnosticCollector diagnostics) {
		Set<String> trackIds = new HashSet<>();
		Set<String> clipIds = new HashSet<>();
		Set<String> eventIds = new HashSet<>();

		for (Track track : context.document().getTracks()) {
			if (track == null) continue;
			String trackId = track.getId();
			if (trackId == null || trackId.isBlank()) {
				diagnostics.add(TimelineDiagnostic.error(
					TimelineValidator.RULE_EMPTY_TRACK_ID,
					"Track has empty id",
					null,
					Double.NaN));
			} else if (!trackIds.add(trackId)) {
				diagnostics.add(TimelineDiagnostic.error(
					TimelineValidator.RULE_DUPLICATE_TRACK_ID,
					"Duplicate track id: " + trackId,
					trackId,
					Double.NaN));
			}

			for (Clip clip : track.getClips()) {
				if (clip == null) continue;
				String clipId = clip.getId();
				if (clipId == null || clipId.isBlank()) {
					diagnostics.add(TimelineDiagnostic.error(
						TimelineValidator.RULE_EMPTY_CLIP_ID,
						"Clip on track \"" + track.getName() + "\" has empty id",
						null,
						clip.getStartTimeSeconds()));
				} else if (!clipIds.add(clipId)) {
					diagnostics.add(TimelineDiagnostic.error(
						TimelineValidator.RULE_DUPLICATE_CLIP_ID,
						"Duplicate clip id: " + clipId,
						clipId,
						clip.getStartTimeSeconds()));
				}

				for (TimelineEvent event : clip.getEvents()) {
					if (event == null) continue;
					registerEventId(event.getId(), event.getTimeSeconds(), eventIds, diagnostics);
				}
			}
		}
	}

	private static void registerEventId(
		String eventId,
		double timeSeconds,
		Set<String> seenIds,
		DiagnosticCollector diagnostics
	) {
		if (eventId == null || eventId.isBlank()) {
			diagnostics.add(TimelineDiagnostic.error(
				TimelineValidator.RULE_EMPTY_EVENT_ID,
				"Event has empty id",
				null,
				timeSeconds));
			return;
		}
		if (!seenIds.add(eventId)) {
			diagnostics.add(TimelineDiagnostic.error(
				TimelineValidator.RULE_DUPLICATE_EVENT_ID,
				"Duplicate event id: " + eventId,
				eventId,
				timeSeconds));
		}
	}
}
