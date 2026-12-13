package com.beatblock.timeline.impact;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Maps document-linear progress {@code u ∈ [0,1]} onto authored curve phase so the
 * preset's contact / peak sample lands at musical impact (AE.1.1).
 */
public final class ImpactPhaseMapper {

	private ImpactPhaseMapper() {
	}

	/**
	 * @param documentProgress linear progress from {@code EngineAnimationInstance.getProgress}
	 * @param animationType    preset id (Pulse / RhythmDrop / …)
	 * @param params           event extra params (mode + offset)
	 * @param durationSeconds  instance duration
	 * @return authored curve phase in {@code [0,1]} for continuous sampling
	 */
	public static float remapAuthoredPhase(
		float documentProgress,
		@Nullable String animationType,
		@Nullable Map<String, Object> params,
		double durationSeconds
	) {
		float u = clamp01(documentProgress);
		if (!ImpactAnchorTiming.usesMusicalImpact(animationType, params)) {
			return u;
		}
		double duration = Math.max(0.01, durationSeconds);
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(params, duration);
		float uImpact = (float) (offset / duration);
		float authoredImpact = ImpactAnchorTiming.authoredImpactPhase(animationType);
		return remap(u, uImpact, authoredImpact);
	}

	/**
	 * Piecewise map: {@code u == uImpact} → {@code authoredImpactPhase}.
	 * Zero anticipation ({@code uImpact == 0}): start is contact/peak; release maps forward.
	 */
	public static float remap(float documentProgress, float uImpact, float authoredImpactPhase) {
		float u = clamp01(documentProgress);
		float ui = clamp01(uImpact);
		float pi = clamp01(authoredImpactPhase);

		if (ui <= 1e-7f) {
			// Zero Anticipation: Start = Impact → authored contact at u=0, then release to end.
			if (u <= 0f) {
				return pi;
			}
			float releaseSpan = 1f - pi;
			if (releaseSpan <= 1e-7f) {
				return 1f;
			}
			return clamp01(pi + releaseSpan * u);
		}

		if (u <= ui) {
			return clamp01(pi * (u / ui));
		}
		float releaseDoc = 1f - ui;
		if (releaseDoc <= 1e-7f) {
			return 1f;
		}
		float releaseAuth = 1f - pi;
		return clamp01(pi + releaseAuth * ((u - ui) / releaseDoc));
	}

	private static float clamp01(float v) {
		if (v <= 0f) return 0f;
		if (v >= 1f) return 1f;
		return v;
	}
}
