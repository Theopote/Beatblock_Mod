package com.beatblock.automap.choreography;

import com.beatblock.timeline.Timeline;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Persists document-level {@link PhraseCompileTrace} diagnostics on timeline metadata.
 * CompileResult traces are returned separately from {@link ChoreographyPlanCompiler}.
 */
public final class PhraseCompileTraceStore {

	public static final String METADATA_KEY = "phraseCompileTraces";

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
	private static final Type LIST_TYPE = new TypeToken<List<PhraseCompileTraceDto>>() {}.getType();

	private PhraseCompileTraceStore() {}

	/** Replace the entire document trace set (full compile). */
	public static void save(@Nullable Timeline timeline, @Nullable List<PhraseCompileTrace> traces) {
		if (timeline == null) return;
		write(timeline, traces != null ? traces : List.of());
	}

	/** BB-315: APPEND — keep prior document traces and add this generation's. */
	public static void append(
		@Nullable Timeline timeline,
		@Nullable List<PhraseCompileTrace> newTraces
	) {
		if (timeline == null) return;
		List<PhraseCompileTrace> kept = new ArrayList<>(load(timeline));
		if (newTraces != null) {
			kept.addAll(newTraces);
		}
		write(timeline, reconcileAccepted(timeline, kept));
	}

	/**
	 * Drop traces whose {@code generationId} is in {@code removedGenerations}, then append
	 * {@code newTraces} (BB-315 ReplaceGeneration / ReplaceGenerator).
	 */
	public static void replaceGenerations(
		@Nullable Timeline timeline,
		@Nullable Set<String> removedGenerations,
		@Nullable List<PhraseCompileTrace> newTraces
	) {
		if (timeline == null) return;
		Set<String> removed = removedGenerations != null ? removedGenerations : Set.of();
		List<PhraseCompileTrace> kept = new ArrayList<>();
		for (PhraseCompileTrace existing : load(timeline)) {
			if (existing == null) continue;
			if (!existing.generationId().isBlank() && removed.contains(existing.generationId())) {
				continue;
			}
			kept.add(existing);
		}
		if (newTraces != null) {
			kept.addAll(newTraces);
		}
		write(timeline, reconcileAccepted(timeline, kept));
	}

	/**
	 * Merge: drop prior traces whose {@code sectionIndex} is in {@code affectedSections},
	 * then append {@code newTraces}. Used by section recompile (BB-306).
	 */
	public static void replaceSections(
		@Nullable Timeline timeline,
		@Nullable Set<Integer> affectedSections,
		@Nullable List<PhraseCompileTrace> newTraces
	) {
		if (timeline == null) return;
		Set<Integer> affected = affectedSections != null ? affectedSections : Set.of();
		List<PhraseCompileTrace> kept = new ArrayList<>();
		for (PhraseCompileTrace existing : load(timeline)) {
			if (existing == null) continue;
			if (affected.contains(existing.sectionIndex())) continue;
			kept.add(existing);
		}
		if (newTraces != null) {
			kept.addAll(newTraces);
		}
		write(timeline, reconcileAccepted(timeline, kept));
	}

	/**
	 * BB-321: ACCEPTED whose event set is incomplete becomes {@link PhraseCompileTrace.Status#STALE};
	 * fully orphaned ACCEPTED rows are dropped. Rejection rows are preserved.
	 */
	private static List<PhraseCompileTrace> reconcileAccepted(
		Timeline timeline,
		List<PhraseCompileTrace> traces
	) {
		Set<String> liveIds = new HashSet<>();
		for (var event : timeline.getAutoAnimationEvents()) {
			if (event == null) continue;
			String id = event.getEventId();
			if (id != null && !id.isBlank()) liveIds.add(id);
		}
		List<PhraseCompileTrace> out = new ArrayList<>(traces.size());
		for (PhraseCompileTrace trace : traces) {
			if (trace == null) continue;
			if (trace.status() == PhraseCompileTrace.Status.ACCEPTED
				|| trace.status() == PhraseCompileTrace.Status.STALE) {
				List<String> live = new ArrayList<>();
				for (String eventId : trace.acceptedEventIds()) {
					if (liveIds.contains(eventId)) {
						live.add(eventId);
					}
				}
				if (live.isEmpty()) {
					continue;
				}
				if (live.size() != trace.acceptedEventIds().size()
					|| trace.status() == PhraseCompileTrace.Status.STALE) {
					out.add(new PhraseCompileTrace(
						trace.instanceId(),
						trace.sourcePhraseId(),
						trace.motifId(),
						trace.triggerTimeSeconds(),
						trace.sectionIndex(),
						trace.generationId(),
						trace.generatorId(),
						trace.candidateTargetCount(),
						live.size(),
						PhraseCompileTrace.Status.STALE,
						"acceptedEventIdsIncomplete",
						live
					));
					continue;
				}
			}
			out.add(trace);
		}
		return out;
	}

	public static List<PhraseCompileTrace> load(@Nullable Timeline timeline) {
		if (timeline == null) return List.of();
		Object raw = timeline.getMetadata(METADATA_KEY);
		if (raw == null) return List.of();
		String json = String.valueOf(raw).trim();
		if (json.isEmpty() || "null".equals(json)) return List.of();
		try {
			List<PhraseCompileTraceDto> dto = GSON.fromJson(json, LIST_TYPE);
			if (dto == null || dto.isEmpty()) return List.of();
			List<PhraseCompileTrace> out = new ArrayList<>(dto.size());
			for (PhraseCompileTraceDto row : dto) {
				PhraseCompileTrace trace = row != null ? row.toTrace() : null;
				if (trace != null) out.add(trace);
			}
			return List.copyOf(out);
		} catch (RuntimeException ignored) {
			return List.of();
		}
	}

	private static void write(Timeline timeline, List<PhraseCompileTrace> traces) {
		List<PhraseCompileTraceDto> dto = new ArrayList<>(traces.size());
		for (PhraseCompileTrace trace : traces) {
			if (trace == null) continue;
			dto.add(PhraseCompileTraceDto.from(trace));
		}
		timeline.setMetadata(METADATA_KEY, GSON.toJson(dto));
	}

	private record PhraseCompileTraceDto(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
		int sectionIndex,
		String generationId,
		@Nullable String generatorId,
		int candidateTargetCount,
		int acceptedTargetCount,
		String status,
		String reason,
		List<String> acceptedEventIds
	) {
		static PhraseCompileTraceDto from(PhraseCompileTrace trace) {
			return new PhraseCompileTraceDto(
				trace.instanceId(),
				trace.sourcePhraseId(),
				trace.motifId(),
				trace.triggerTimeSeconds(),
				trace.sectionIndex(),
				trace.generationId(),
				trace.generatorId(),
				trace.candidateTargetCount(),
				trace.acceptedTargetCount(),
				trace.status().name(),
				trace.reason(),
				trace.acceptedEventIds()
			);
		}

		PhraseCompileTrace toTrace() {
			PhraseCompileTrace.Status resolved;
			try {
				String raw = status != null ? status : "";
				resolved = PhraseCompileTrace.Status.valueOf(raw);
			} catch (RuntimeException ex) {
				// Unknown/corrupt must not become ACCEPTED (BB-308).
				resolved = PhraseCompileTrace.Status.EXPAND_EMPTY;
			}
			List<String> ids = acceptedEventIds != null ? acceptedEventIds : List.of();
			int accepted = Math.max(0, acceptedTargetCount);
			if (resolved == PhraseCompileTrace.Status.ACCEPTED
				&& (ids.isEmpty() || accepted != ids.size())) {
				resolved = PhraseCompileTrace.Status.WRITE_FAILED;
				accepted = ids.size();
			}
			return new PhraseCompileTrace(
				instanceId,
				sourcePhraseId,
				motifId,
				triggerTimeSeconds,
				sectionIndex,
				generationId,
				generatorId != null ? generatorId : "",
				Math.max(0, candidateTargetCount),
				accepted,
				resolved,
				reason != null ? reason : "corruptOrUnknownStatus",
				ids
			);
		}
	}
}
