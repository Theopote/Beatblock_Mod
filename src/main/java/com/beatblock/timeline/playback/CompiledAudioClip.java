package com.beatblock.timeline.playback;

import org.jspecify.annotations.Nullable;

/**
 * Frozen per-clip audio schedule for playback / export consumers (Phase 1.3).
 * Phase 1.4 / 7 consume this for seek and splice; mux remains single-file for now.
 */
public record CompiledAudioClip(
	String clipId,
	String path,
	@Nullable String assetId,
	double timelineStartSeconds,
	double timelineEndSeconds,
	double sourceStartSeconds,
	double sourceEndSeconds,
	boolean leadingSilence,
	boolean trailingSilence
) {
	public CompiledAudioClip {
		clipId = clipId != null ? clipId : "";
		path = path != null ? path : "";
		if (assetId != null && assetId.isBlank()) {
			assetId = null;
		}
		timelineStartSeconds = finiteNonNeg(timelineStartSeconds);
		timelineEndSeconds = Math.max(timelineStartSeconds, finiteNonNeg(timelineEndSeconds));
		sourceStartSeconds = finiteNonNeg(sourceStartSeconds);
		sourceEndSeconds = Math.max(sourceStartSeconds, finiteNonNeg(sourceEndSeconds));
	}

	private static double finiteNonNeg(double value) {
		if (!Double.isFinite(value) || value < 0.0) {
			return 0.0;
		}
		return value;
	}
}
