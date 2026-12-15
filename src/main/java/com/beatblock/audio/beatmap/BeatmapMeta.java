package com.beatblock.audio.beatmap;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Beatmap 元信息，对应 JSON 中的 meta 字段。
 */
public record BeatmapMeta(
	String  sourceFile,
	long    durationMs,
	double  bpm,
	double  bpmConfidence,
	String  timeSignature,
	int     sampleRate,
	String  generatedAt,
	String  analyzerVersion,
	@Nullable String  style,              // "acoustic" | "electronic" | null for old beatmaps
	@Nullable String  separationMode,     // "demucs" | null (no stem separation)
	java.util.@Nullable Map<String, String> stems,  // stem_name -> relative wav path, null if no stems
	/** Musical beat grid from librosa beat_track (ms). Empty for legacy beatmaps. */
	List<Long> beatTimesMs
) {
	public BeatmapMeta {
		beatTimesMs = beatTimesMs != null ? List.copyOf(beatTimesMs) : List.of();
	}

	/** Compatibility constructor for callers that omit musical beat grid. */
	public BeatmapMeta(
		String sourceFile,
		long durationMs,
		double bpm,
		double bpmConfidence,
		String timeSignature,
		int sampleRate,
		String generatedAt,
		String analyzerVersion,
		@Nullable String style,
		@Nullable String separationMode,
		java.util.@Nullable Map<String, String> stems
	) {
		this(
			sourceFile, durationMs, bpm, bpmConfidence, timeSignature, sampleRate,
			generatedAt, analyzerVersion, style, separationMode, stems, List.of()
		);
	}

	/** Whether this beatmap was generated with stem separation. */
	public boolean hasStemSeparation() {
		return separationMode != null && stems != null && !stems.isEmpty();
	}

	/** Whether a real musical beat grid was exported (independent of band onsets). */
	public boolean hasMusicalBeatGrid() {
		return beatTimesMs != null && !beatTimesMs.isEmpty();
	}
}
