package com.beatblock.timeline.playback;

import org.jspecify.annotations.Nullable;

import java.nio.file.Path;

/**
 * Frozen per-clip audio schedule for playback / export consumers.
 * Silence gaps are derived from sorted timeline intervals, not asset trim flags.
 * Mux remains single-file until Phase 7 splice.
 */
public record CompiledAudioClip(
	String clipId,
	String path,
	@Nullable String assetId,
	double timelineStartSeconds,
	double timelineEndSeconds,
	double sourceStartSeconds,
	double sourceEndSeconds,
	boolean explicitImport,
	@Nullable String containmentRoot
) {
	public CompiledAudioClip {
		clipId = clipId != null ? clipId : "";
		path = path != null ? path : "";
		if (assetId != null && assetId.isBlank()) {
			assetId = null;
		}
		if (containmentRoot != null && containmentRoot.isBlank()) {
			containmentRoot = null;
		}
		timelineStartSeconds = finiteNonNeg(timelineStartSeconds);
		timelineEndSeconds = Math.max(timelineStartSeconds, finiteNonNeg(timelineEndSeconds));
		sourceStartSeconds = finiteNonNeg(sourceStartSeconds);
		sourceEndSeconds = Math.max(sourceStartSeconds, finiteNonNeg(sourceEndSeconds));
	}

	/** Parsed containment root for {@link com.beatblock.audio.AudioPathPolicy}; null for explicit import. */
	public @Nullable Path containmentRootPath() {
		if (containmentRoot == null || containmentRoot.isBlank()) {
			return null;
		}
		try {
			return Path.of(containmentRoot);
		} catch (RuntimeException ignored) {
			return null;
		}
	}

	private static double finiteNonNeg(double value) {
		if (!Double.isFinite(value) || value < 0.0) {
			return 0.0;
		}
		return value;
	}
}
