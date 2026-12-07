package com.beatblock.timeline.playback;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Immutable audio binding snapshot for formal playback.
 * Carries the legacy single-file bind plus a frozen per-clip schedule.
 */
public record CompiledAudioReference(
	String path,
	boolean pathPresent,
	boolean fileExists,
	double durationSeconds,
	@Nullable String assetId,
	List<CompiledAudioClip> clips
) {
	public static CompiledAudioReference empty() {
		return new CompiledAudioReference("", false, false, 0, null, List.of());
	}

	public CompiledAudioReference {
		path = path != null ? path : "";
		if (assetId != null && assetId.isBlank()) {
			assetId = null;
		}
		if (durationSeconds < 0 || Double.isNaN(durationSeconds) || Double.isInfinite(durationSeconds)) {
			durationSeconds = 0;
		}
		clips = clips != null ? List.copyOf(clips) : List.of();
	}

	/** Backward-compatible constructor without clip schedule. */
	public CompiledAudioReference(
		String path,
		boolean pathPresent,
		boolean fileExists,
		double durationSeconds,
		@Nullable String assetId
	) {
		this(path, pathPresent, fileExists, durationSeconds, assetId, List.of());
	}

	public boolean isUsable() {
		return pathPresent && fileExists;
	}
}
