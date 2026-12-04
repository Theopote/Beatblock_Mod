package com.beatblock.timeline.playback;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.CommandManager;
import org.jspecify.annotations.Nullable;

/**
 * Session-level gate for formal play: runs {@link TimelineValidator}, stores the last report,
 * and optionally opens the Performance check UI.
 */
public final class PerformanceCheckController {

	private static @Nullable TimelineValidationReport lastReport;
	private static @Nullable Timeline checkedTimeline;
	private static @Nullable BlockAnimationEngine checkedEngine;
	private static @Nullable BuildLayerManager checkedLayers;
	private static boolean openDialogRequested;
	private static boolean showProblemsExpanded;
	/** Play action deferred when blocked by errors; used by Force Play. */
	private static @Nullable Runnable blockedPlayAction;
	private static CompilePolicy nextCompilePolicy = CompilePolicy.STRICT;
	/** Seek request from problem list (seconds); consumed by transport/UI. */
	private static @Nullable Double pendingSeekTimeSeconds;
	private static @Nullable String pendingSeekEventId;
	private static @Nullable String pendingSeekTrackHint;
	/** Problem list filter: 0=all, 1=errors only, 2=warnings only. */
	private static int problemFilterMode;

	private PerformanceCheckController() {}

	public static final int FILTER_ALL = 0;
	public static final int FILTER_ERRORS = 1;
	public static final int FILTER_WARNINGS = 2;

	public static @Nullable TimelineValidationReport lastReport() {
		return lastReport;
	}

	public static void clear() {
		lastReport = null;
		checkedTimeline = null;
		checkedEngine = null;
		checkedLayers = null;
		openDialogRequested = false;
		showProblemsExpanded = false;
		blockedPlayAction = null;
		pendingSeekTimeSeconds = null;
		pendingSeekEventId = null;
		pendingSeekTrackHint = null;
		problemFilterMode = FILTER_ALL;
		nextCompilePolicy = CompilePolicy.STRICT;
	}

	public static int problemFilterMode() {
		return problemFilterMode;
	}

	public static void setProblemFilterMode(int mode) {
		if (mode < FILTER_ALL || mode > FILTER_WARNINGS) {
			mode = FILTER_ALL;
		}
		problemFilterMode = mode;
	}

	/** Problems filtered by {@link #problemFilterMode()}. */
	public static java.util.List<TimelineDiagnostic> filteredProblems() {
		TimelineValidationReport report = lastReport;
		if (report == null) {
			return java.util.List.of();
		}
		java.util.List<TimelineDiagnostic> out = new java.util.ArrayList<>();
		for (TimelineDiagnostic d : report.problems()) {
			if (problemFilterMode == FILTER_ERRORS
				&& d.severity() != TimelineDiagnosticSeverity.ERROR) {
				continue;
			}
			if (problemFilterMode == FILTER_WARNINGS
				&& d.severity() != TimelineDiagnosticSeverity.WARNING) {
				continue;
			}
			out.add(d);
		}
		return out;
	}

	/**
	 * Validate and decide whether {@code onAllowed} may run (start play).
	 *
	 * @return the report (never null)
	 */
	public static TimelineValidationReport gatePlay(
		@Nullable Timeline timeline,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layers,
		@Nullable Runnable onAllowed
	) {
		TimelineValidationReport report = TimelineValidator.validate(timeline, engine, layers);
		lastReport = report;
		checkedTimeline = timeline;
		checkedEngine = engine;
		checkedLayers = layers;

		if (report.hasErrors()) {
			blockedPlayAction = report.hasFatalErrors() ? null : onAllowed;
			showProblemsExpanded = true;
			openDialogRequested = true;
			return report;
		}

		blockedPlayAction = null;
		if (report.hasWarnings()) {
			openDialogRequested = true;
			showProblemsExpanded = false;
		} else {
			openDialogRequested = false;
		}

		if (onAllowed != null) {
			nextCompilePolicy = CompilePolicy.STRICT;
			onAllowed.run();
		}
		return report;
	}

	/** Open Performance check for the current timeline without starting play. */
	public static TimelineValidationReport checkOnly(
		@Nullable Timeline timeline,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layers
	) {
		TimelineValidationReport report = TimelineValidator.validate(timeline, engine, layers);
		lastReport = report;
		checkedTimeline = timeline;
		checkedEngine = engine;
		checkedLayers = layers;
		openDialogRequested = true;
		showProblemsExpanded = report.hasErrors() || report.hasWarnings();
		blockedPlayAction = null;
		return report;
	}

	public static int safelyRepairableCount() {
		TimelineValidationReport report = lastReport;
		if (report == null) return 0;
		int count = 0;
		for (TimelineDiagnostic diagnostic : report.problems()) {
			if (TimelineAutoRepair.canSafelyRepair(diagnostic)) count++;
		}
		return count;
	}

	public static java.util.Optional<TimelineAutoRepair.RepairResult> repairSafely(CommandManager commandManager) {
		if (checkedTimeline == null || lastReport == null || commandManager == null) return java.util.Optional.empty();
		TimelineAutoRepair.RepairResult result = TimelineAutoRepair.apply(
			checkedTimeline, lastReport, checkedEngine, commandManager);
		lastReport = TimelineValidator.validate(checkedTimeline, checkedEngine, checkedLayers);
		showProblemsExpanded = lastReport.hasErrors() || lastReport.hasWarnings();
		return java.util.Optional.of(result);
	}
	public static boolean consumeOpenDialogRequest() {
		if (!openDialogRequested) {
			return false;
		}
		openDialogRequested = false;
		return true;
	}

	public static boolean showProblemsExpanded() {
		return showProblemsExpanded;
	}

	public static void setShowProblemsExpanded(boolean expanded) {
		showProblemsExpanded = expanded;
	}

	/** User dismissed the dialog. */
	public static void dismissDialog() {
		blockedPlayAction = null;
		openDialogRequested = false;
	}

	/**
	 * Force play despite errors (power-user override from the dialog).
	 */
	public static void forcePlayDespiteErrors() {
		Runnable action = blockedPlayAction;
		blockedPlayAction = null;
		if (action != null) {
			nextCompilePolicy = CompilePolicy.SKIP_INVALID_EVENTS;
			action.run();
		}
	}

	public static CompilePolicy consumeNextCompilePolicy() {
		CompilePolicy policy = nextCompilePolicy;
		nextCompilePolicy = CompilePolicy.STRICT;
		return policy;
	}

	public static boolean hasBlockedPlayAction() {
		return blockedPlayAction != null;
	}

	/**
	 * Request playhead/view jump to a diagnostic location (problem list click).
	 */
	public static void requestJumpTo(@Nullable String eventId, double timeSeconds) {
		requestJumpTo(eventId, timeSeconds, null);
	}

	/**
	 * Request playhead/view jump to a diagnostic location, including optional track hint.
	 */
	public static void requestJumpTo(@Nullable String eventId, double timeSeconds, @Nullable String trackHint) {
		if (!Double.isNaN(timeSeconds) && timeSeconds >= 0) {
			pendingSeekTimeSeconds = timeSeconds;
		} else {
			pendingSeekTimeSeconds = null;
		}
		pendingSeekEventId = eventId != null && !eventId.isBlank() ? eventId : null;
		pendingSeekTrackHint = trackHint != null && !trackHint.isBlank() ? trackHint : null;
	}

	/**
	 * Request playhead/view jump from a {@link TimelineDiagnostic}, preserving event, time, and track hint.
	 */
	public static void requestJumpTo(@Nullable TimelineDiagnostic diagnostic) {
		if (diagnostic == null) {
			return;
		}
		String eventId = diagnostic.eventId();
		if (eventId == null && diagnostic.sourceLocation() != null) {
			eventId = diagnostic.sourceLocation().eventId();
		}
		String trackHint = diagnostic.trackHint();
		if (trackHint == null && diagnostic.sourceLocation() != null) {
			trackHint = diagnostic.sourceLocation().trackId();
		}
		double time = diagnostic.hasTime() ? diagnostic.timeSeconds() : Double.NaN;
		requestJumpTo(eventId, time, trackHint);
	}

	public static @Nullable Double consumePendingSeekTime() {
		Double t = pendingSeekTimeSeconds;
		pendingSeekTimeSeconds = null;
		return t;
	}

	public static @Nullable String consumePendingSeekEventId() {
		String id = pendingSeekEventId;
		pendingSeekEventId = null;
		return id;
	}

	public static @Nullable String consumePendingSeekTrackHint() {
		String hint = pendingSeekTrackHint;
		pendingSeekTrackHint = null;
		return hint;
	}

	public static boolean hasPendingJump() {
		return pendingSeekTimeSeconds != null || pendingSeekEventId != null || pendingSeekTrackHint != null;
	}
}
