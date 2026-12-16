package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import org.jspecify.annotations.Nullable;

/**
 * Deterministic motion suggestion from musical semantics (AE.2.3 / AE.2.4).
 * Built once in PlanBuilder; Compiler executes these fields without re-decide.
 */
public record SemanticMotionDecision(
	String animationTypeId,
	float energyScale,
	float heightMultiplier,
	double durationSeconds,
	double anticipationSeconds,
	double releaseSeconds,
	boolean skipMotion,
	PhraseDevelopment development,
	ImpactAnchorMode impactMode,
	@Nullable PulseMotionStyle pulseMotionStyle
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
		impactMode = impactMode != null ? impactMode : ImpactAnchorMode.LEGACY_START;
	}

	/** Legacy 8-arg constructor — Musical Impact when anticipation &gt; 0 and not skip. */
	public SemanticMotionDecision(
		String animationTypeId,
		float energyScale,
		float heightMultiplier,
		double durationSeconds,
		double anticipationSeconds,
		double releaseSeconds,
		boolean skipMotion,
		PhraseDevelopment development
	) {
		this(
			animationTypeId,
			energyScale,
			heightMultiplier,
			durationSeconds,
			anticipationSeconds,
			releaseSeconds,
			skipMotion,
			development,
			!skipMotion && anticipationSeconds > 1e-6
				? ImpactAnchorMode.MUSICAL_IMPACT
				: ImpactAnchorMode.LEGACY_START,
			null
		);
	}

	public double totalDurationSeconds() {
		return Math.max(0.05, anticipationSeconds + releaseSeconds);
	}

	/** Offset from event start to musical impact (= anticipation). */
	public double impactOffsetSeconds() {
		return anticipationSeconds;
	}

	public SemanticMotionDecision withPulseStyle(@Nullable PulseMotionStyle style) {
		return new SemanticMotionDecision(
			animationTypeId, energyScale, heightMultiplier, durationSeconds,
			anticipationSeconds, releaseSeconds, skipMotion, development, impactMode, style);
	}

	public SemanticMotionDecision withImpactMode(ImpactAnchorMode mode) {
		return new SemanticMotionDecision(
			animationTypeId, energyScale, heightMultiplier, durationSeconds,
			anticipationSeconds, releaseSeconds, skipMotion, development,
			mode != null ? mode : ImpactAnchorMode.LEGACY_START, pulseMotionStyle);
	}
}
