package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.accent.PhraseDevelopment;

/**
 * Deterministic motion suggestion from musical semantics (AE.2.3).
 */
public record SemanticMotionDecision(
	String animationTypeId,
	float energyScale,
	float heightMultiplier,
	double durationSeconds,
	double anticipationSeconds,
	double releaseSeconds,
	boolean skipMotion,
	PhraseDevelopment development
) {
	public SemanticMotionDecision {
		animationTypeId = animationTypeId != null && !animationTypeId.isBlank()
			? animationTypeId
			: "Pulse";
		energyScale = Math.max(0f, Math.min(2f, energyScale));
		heightMultiplier = Math.max(0f, heightMultiplier);
		durationSeconds = Math.max(0.05, durationSeconds);
		anticipationSeconds = Math.max(0.0, anticipationSeconds);
		releaseSeconds = Math.max(0.05, releaseSeconds);
		development = development != null ? development : PhraseDevelopment.UNKNOWN;
	}

	public double totalDurationSeconds() {
		return Math.max(0.05, anticipationSeconds + releaseSeconds);
	}

	/** Offset from event start to musical impact (= anticipation). */
	public double impactOffsetSeconds() {
		return anticipationSeconds;
	}
}
