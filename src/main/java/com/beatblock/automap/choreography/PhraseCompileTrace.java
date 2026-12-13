package com.beatblock.automap.choreography;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Authored phrase → timeline outcome for one compiled phrase instance.
 * Produced along the compile path; attached to
 * {@link ChoreographyPlanCompiler.SmartAutoMapCompileResult} and optionally merged into
 * document metadata via {@link PhraseCompileTraceStore}.
 */
public record PhraseCompileTrace(
	String instanceId,
	String sourcePhraseId,
	@Nullable String motifId,
	double triggerTimeSeconds,
	int sectionIndex,
	String generationId,
	String generatorId,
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
		INTENTIONAL_REST,
		DISABLED,
		DENSITY_FILTERED,
		GAP_FILTERED,
		EXPAND_EMPTY,
		WRITE_FAILED,
		SKIPPED_LOCKED,
		/** Historical ACCEPTED whose event references are no longer fully present (BB-321). */
		STALE
	}

	public PhraseCompileTrace {
		instanceId = instanceId != null ? instanceId : "";
		sourcePhraseId = sourcePhraseId != null ? sourcePhraseId : "";
		generationId = generationId != null ? generationId : "";
		generatorId = generatorId != null ? generatorId : "";
		reason = reason != null ? reason : "";
		acceptedEventIds = acceptedEventIds != null ? List.copyOf(acceptedEventIds) : List.of();
		candidateTargetCount = Math.max(0, candidateTargetCount);
		acceptedTargetCount = Math.max(0, acceptedTargetCount);
		sectionIndex = Math.max(-1, sectionIndex);
		if (status == null) {
			status = Status.EXPAND_EMPTY;
		}
		if (status == Status.ACCEPTED) {
			if (acceptedEventIds.isEmpty() || acceptedTargetCount <= 0
				|| acceptedTargetCount != acceptedEventIds.size()) {
				throw new IllegalArgumentException(
					"ACCEPTED requires non-empty acceptedEventIds matching acceptedTargetCount");
			}
		}
	}

	/** Committed write: ACCEPTED only when event ids are real and non-empty. */
	public static PhraseCompileTrace committed(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		String generationId,
		int candidateTargets,
		List<String> eventIds,
		boolean atomic
	) {
		return committed(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
			generationId, "", candidateTargets, eventIds, atomic);
	}

	public static PhraseCompileTrace committed(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		String generationId,
		String generatorId,
		int candidateTargets,
		List<String> eventIds,
		boolean atomic
	) {
		List<String> ids = eventIds != null ? List.copyOf(eventIds) : List.of();
		int written = ids.size();
		if (written <= 0) {
			return new PhraseCompileTrace(
				instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
				generationId, generatorId,
				candidateTargets, 0, Status.WRITE_FAILED, "noEventsWritten", List.of());
		}
		if (atomic && candidateTargets > 0 && written != candidateTargets) {
			return new PhraseCompileTrace(
				instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
				generationId, generatorId,
				candidateTargets, written, Status.WRITE_FAILED,
				"atomicPartialWrite expected=" + candidateTargets + " written=" + written, ids);
		}
		if (!atomic && candidateTargets > 0 && written < candidateTargets) {
			return new PhraseCompileTrace(
				instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
				generationId, generatorId,
				candidateTargets, written, Status.PARTIAL, "partialWrite", ids);
		}
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
			generationId, generatorId,
			candidateTargets, written, Status.ACCEPTED, "", ids);
	}

	/** @deprecated use {@link #committed} — retained name for call-site clarity during migration. */
	@Deprecated
	public static PhraseCompileTrace accepted(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int targetCount,
		List<String> eventIds
	) {
		return committed(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, -1, "",
			targetCount, eventIds, true);
	}

	public static PhraseCompileTrace rejected(
		Status status,
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		String generationId,
		int candidateTargets,
		String reason
	) {
		return rejected(
			status, instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
			generationId, "", candidateTargets, reason);
	}

	public static PhraseCompileTrace rejected(
		Status status,
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		String generationId,
		String generatorId,
		int candidateTargets,
		String reason
	) {
		Status resolved = status != null ? status : Status.EXPAND_EMPTY;
		if (resolved == Status.ACCEPTED || resolved == Status.PARTIAL) {
			resolved = Status.EXPAND_EMPTY;
		}
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
			generationId, generatorId,
			candidateTargets, 0, resolved, reason, List.of());
	}

	public static PhraseCompileTrace budgetRejected(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		int candidateTargets,
		String reason
	) {
		return rejected(
			Status.BUDGET_REJECTED, instanceId, sourcePhraseId, motifId, triggerTimeSeconds,
			sectionIndex, "", candidateTargets, reason);
	}

	/** Legacy overload without sectionIndex. */
	public static PhraseCompileTrace budgetRejected(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int candidateTargets,
		String reason
	) {
		return budgetRejected(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, -1, candidateTargets, reason);
	}

	public static PhraseCompileTrace conflictRejected(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		int candidateTargets,
		String reason
	) {
		return rejected(
			Status.CONFLICT_REJECTED, instanceId, sourcePhraseId, motifId, triggerTimeSeconds,
			sectionIndex, "", candidateTargets, reason);
	}

	public static PhraseCompileTrace conflictRejected(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int candidateTargets,
		String reason
	) {
		return conflictRejected(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, -1, candidateTargets, reason);
	}

	public PhraseCompileTrace withGenerationId(String generationId) {
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
			generationId, generatorId, candidateTargetCount, acceptedTargetCount, status, reason,
			acceptedEventIds);
	}

	public PhraseCompileTrace withGeneratorId(String generatorId) {
		return new PhraseCompileTrace(
			instanceId, sourcePhraseId, motifId, triggerTimeSeconds, sectionIndex,
			generationId, generatorId, candidateTargetCount, acceptedTargetCount, status, reason,
			acceptedEventIds);
	}
}
