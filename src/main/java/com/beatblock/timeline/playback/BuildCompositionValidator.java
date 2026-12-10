package com.beatblock.timeline.playback;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compile-time diagnostics for unsupported BUILD composition (BB-254).
 * <p>
 * Supported: a single BUILD per target; or a complete BUILD followed by a complete DISSOLVE.
 * Overlapping / partial-BUILD-then-DISSOLVE / concurrent BUILD on the same target → warning.
 * Full multi-influence world composition is deferred to Phase 2.2.
 */
public final class BuildCompositionValidator implements TimelineValidationRule {

	public static final String RULE_UNSUPPORTED_BUILD_COMPOSITION = "unsupported_build_composition";

	@Override
	public void validate(TimelineCompileContext context, DiagnosticCollector diagnostics) {
		if (context == null || diagnostics == null) {
			return;
		}
		Timeline timeline = context.document();
		Map<String, List<TimelineAnimationEvent>> byTarget = new LinkedHashMap<>();
		for (TimelineAnimationEvent event : context.stageEvents()) {
			if (event == null || event.getActionMode() != TimelineAnimationActionMode.BUILD) {
				continue;
			}
			String key = event.getTargetObjectId() != null && !event.getTargetObjectId().isBlank()
				? event.getTargetObjectId()
				: "event:" + event.getEventId();
			byTarget.computeIfAbsent(key, ignored -> new ArrayList<>()).add(event);
		}
		for (Map.Entry<String, List<TimelineAnimationEvent>> entry : byTarget.entrySet()) {
			List<TimelineAnimationEvent> events = entry.getValue();
			if (events.size() <= 1) {
				continue;
			}
			events.sort(Comparator.comparingDouble(TimelineAnimationEvent::getTimeSeconds));
			for (int i = 0; i < events.size() - 1; i++) {
				TimelineAnimationEvent a = events.get(i);
				TimelineAnimationEvent b = events.get(i + 1);
				double aEnd = a.getTimeSeconds() + Math.max(0.0, a.getDurationSeconds());
				boolean aDissolve = isDissolve(a);
				boolean bDissolve = isDissolve(b);
				// Supported pair: complete BUILD then DISSOLVE that starts at/after BUILD end.
				boolean supportedPair = !aDissolve && bDissolve && b.getTimeSeconds() + 1e-6 >= aEnd;
				if (supportedPair) {
					continue;
				}
				boolean overlap = b.getTimeSeconds() < aEnd - 1e-6;
				diagnostics.add(TimelineDiagnostic.warning(
					RULE_UNSUPPORTED_BUILD_COMPOSITION,
					"Unsupported BUILD composition on target \"" + entry.getKey()
						+ "\": events " + a.getEventId() + " → " + b.getEventId()
						+ (overlap ? " overlap in time" : " not a full BUILD then DISSOLVE pair")
						+ "; supported: single BUILD, or complete BUILD then complete DISSOLVE (Phase 2.2 for full synthesis)",
					a.getEventId(),
					a.getTimeSeconds()
				));
			}
		}
	}

	private static boolean isDissolve(TimelineAnimationEvent event) {
		return event != null
			&& event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Build build
			&& build.dissolve();
	}
}
