package com.beatblock.automap.choreography;

import com.beatblock.timeline.Timeline;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * Persists {@link PhraseCompileTrace} diagnostics on timeline metadata
 * (readable by AE.0 regressions; not a second compiler).
 */
public final class PhraseCompileTraceStore {

	public static final String METADATA_KEY = "phraseCompileTraces";

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
	private static final Type LIST_TYPE = new TypeToken<List<PhraseCompileTraceDto>>() {}.getType();

	private PhraseCompileTraceStore() {}

	public static void save(@Nullable Timeline timeline, @Nullable List<PhraseCompileTrace> traces) {
		if (timeline == null) return;
		List<PhraseCompileTrace> resolved = traces != null ? traces : List.of();
		List<PhraseCompileTraceDto> dto = new ArrayList<>(resolved.size());
		for (PhraseCompileTrace trace : resolved) {
			if (trace == null) continue;
			dto.add(PhraseCompileTraceDto.from(trace));
		}
		timeline.setMetadata(METADATA_KEY, GSON.toJson(dto));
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

	private record PhraseCompileTraceDto(
		String instanceId,
		String sourcePhraseId,
		@Nullable String motifId,
		double triggerTimeSeconds,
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
				String raw = status != null ? status : PhraseCompileTrace.Status.ACCEPTED.name();
				resolved = PhraseCompileTrace.Status.valueOf(raw);
			} catch (IllegalArgumentException ex) {
				resolved = PhraseCompileTrace.Status.ACCEPTED;
			}
			return new PhraseCompileTrace(
				instanceId,
				sourcePhraseId,
				motifId,
				triggerTimeSeconds,
				candidateTargetCount,
				acceptedTargetCount,
				resolved,
				reason,
				acceptedEventIds
			);
		}
	}
}
