package com.beatblock.timeline.playback;

import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Compile-time diagnostics for unsupported BUILD composition (BB-254/261).
 * <p>
 * Supported: a single BUILD per target; or a complete BUILD followed by a complete DISSOLVE.
 * Overlapping / partial-BUILD-then-DISSOLVE / concurrent BUILD on the same target → warning.
 * Full multi-influence world composition is deferred to Phase 2.2.
 */
public final class BuildCompositionValidator implements TimelineValidationRule {

	public static final String RULE_UNSUPPORTED_BUILD_COMPOSITION = "unsupported_build_composition";
	public static final double MIN_BUILD_DURATION_SECONDS = 0.05;

	@Override
	public void validate(TimelineCompileContext context, DiagnosticCollector diagnostics) {
		if (context == null || diagnostics == null) {
			return;
		}
		for (CompositionIssue issue : findIssues(context.stageEvents())) {
			diagnostics.add(TimelineDiagnostic.warning(
				RULE_UNSUPPORTED_BUILD_COMPOSITION,
				issue.message(),
				issue.eventId(),
				issue.timeSeconds()
			));
		}
	}

	/** True when the frozen program contains unsupported BUILD composition (strict export → UNVERIFIED). */
	public static boolean hasUnsupportedComposition(@Nullable CompiledTimelineSnapshot program) {
		return firstUnsupportedDetail(program).isPresent();
	}

	/** Human-readable composition diagnosis for strict export (BB-261). */
	public static String unsupportedCompositionDetail(@Nullable CompiledTimelineSnapshot program) {
		return firstUnsupportedDetail(program).orElse("unsupported build composition");
	}

	public static Optional<String> firstUnsupportedDetail(@Nullable CompiledTimelineSnapshot program) {
		if (program == null) {
			return Optional.empty();
		}
		List<TimelineAnimationEvent> events = new ArrayList<>();
		for (CompiledStageEvent compiled : program.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) {
				continue;
			}
			if (!StageEventEligibility.isEligible(compiled)) {
				continue;
			}
			if (compiled.event().getActionMode() == TimelineAnimationActionMode.BUILD) {
				events.add(compiled.event());
			}
		}
		List<CompositionIssue> issues = findIssues(events);
		if (issues.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(issues.getFirst().message());
	}

	private static List<CompositionIssue> findIssues(@Nullable List<TimelineAnimationEvent> stageEvents) {
		List<CompositionIssue> issues = new ArrayList<>();
		Map<String, List<TimelineAnimationEvent>> byTarget = groupEligibleBuilds(stageEvents);
		for (Map.Entry<String, List<TimelineAnimationEvent>> entry : byTarget.entrySet()) {
			List<TimelineAnimationEvent> events = entry.getValue();
			if (events.size() <= 1) {
				continue;
			}
			events.sort(Comparator.comparingDouble(TimelineAnimationEvent::getTimeSeconds));
			for (int i = 0; i < events.size() - 1; i++) {
				TimelineAnimationEvent a = events.get(i);
				TimelineAnimationEvent b = events.get(i + 1);
				double aEnd = a.getTimeSeconds() + Math.max(MIN_BUILD_DURATION_SECONDS, a.getDurationSeconds());
				BuildOpKind aKind = BuildOpKind.resolve(a, false);
				BuildOpKind bKind = BuildOpKind.resolve(b, false);
				boolean aDissolve = aKind == BuildOpKind.DISSOLVE;
				boolean bDissolve = bKind == BuildOpKind.DISSOLVE;
				boolean supportedPair = !aDissolve && bDissolve && b.getTimeSeconds() + 1e-6 >= aEnd;
				if (supportedPair) {
					continue;
				}
				boolean overlap = b.getTimeSeconds() < aEnd - 1e-6;
				issues.add(new CompositionIssue(
					"Unsupported BUILD composition on target \"" + entry.getKey()
						+ "\": events " + a.getEventId() + " → " + b.getEventId()
						+ " (" + aKind + " → " + bKind + ")"
						+ (overlap ? " overlap in time" : " not a full BUILD then DISSOLVE pair")
						+ "; supported: single BUILD, or complete BUILD then complete DISSOLVE (Phase 2.2 for full synthesis)",
					a.getEventId(),
					a.getTimeSeconds()
				));
			}
		}
		return issues;
	}

	private static Map<String, List<TimelineAnimationEvent>> groupEligibleBuilds(
		@Nullable List<TimelineAnimationEvent> stageEvents
	) {
		Map<String, List<TimelineAnimationEvent>> byTarget = new LinkedHashMap<>();
		if (stageEvents == null) {
			return byTarget;
		}
		for (TimelineAnimationEvent event : stageEvents) {
			if (event == null || event.getActionMode() != TimelineAnimationActionMode.BUILD) {
				continue;
			}
			if (!StageEventEligibility.isEligible(event)) {
				continue;
			}
			String key = event.getTargetObjectId() != null && !event.getTargetObjectId().isBlank()
				? event.getTargetObjectId()
				: "event:" + event.getEventId();
			byTarget.computeIfAbsent(key, ignored -> new ArrayList<>()).add(event);
		}
		return byTarget;
	}

	private record CompositionIssue(String message, String eventId, double timeSeconds) {}
}
