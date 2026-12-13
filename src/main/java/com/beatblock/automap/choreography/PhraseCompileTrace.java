package com.beatblock.automap.choreography;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Authored phrase → timeline outcome for one compiled phrase instance.
 * Produced by {@link ChoreographyBudgetEnforcer} / conflict resolution; attached to
 * {@link ChoreographyPlanCompiler.SmartAutoMapCompileResult}.
 */
public record PhraseCompileTrace(
	String instanceId,
	String sourcePhraseId,
	@Nullable String motifId,
	double triggerTimeSeconds,
	int candidateTargetCount,
	int acceptedTargetCount,
	Status status,
	String reason,
	List<String> acceptedEventIds
) {
	public enum Status {
		ACCEPTED,
		PARTIAL,
		BUDGET_REJECTED,
		CONFLICT_REJECTED,
		UNBOUND,
		INTENTIONAL_REST
	}

	public PhraseCompileTrace {
		instanceId = instanceId != null ? instanceId : "";
		sourcePhraseId = sourcePhraseId != null ? sourcePhraseId : "";
		reason = reason != null ? reason : "";
		acceptedEventIds = acceptedEventIds != null ? List.copyOf(acceptedEventIds) : List.of();
		candidateTargetCount = Math.max(0, candidateTargetCount);
		acceptedTargetCount = Math.max(0, acceptedTargetCount);
		status = status != null ? status : Status.ACCEPTED;
	}

	public static PhraseCompileTrace accepted(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int targetCount,
		List<String> eventIds
	) {
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds,
			targetCount, targetCount, Status.ACCEPTED, "", eventIds
		);
	}

	public static PhraseCompileTrace budgetRejected(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int candidateTargets,
		String reason
	) {
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds,
			candidateTargets, 0, Status.BUDGET_REJECTED, reason, List.of()
		);
	}

	public static PhraseCompileTrace conflictRejected(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int candidateTargets,
		String reason
	) {
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds,
			candidateTargets, 0, Status.CONFLICT_REJECTED, reason, List.of()
		);
	}
}
