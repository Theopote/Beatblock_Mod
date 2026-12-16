package com.beatblock.automap.spatial;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * AE.3.1 BB-401: shared effective interval keys for Seek / Export / conflict.
 * <p>
 * {@code T_effective = T_motion + max(Δt_i)}.
 */
public final class EffectiveTiming {

	public static final String KEY_MOTION_DURATION = "motionDurationSeconds";
	public static final String KEY_PROPAGATION_MAX_DELTA = "propagationMaxDeltaSeconds";
	public static final String KEY_EFFECTIVE_DURATION = "effectiveDurationSeconds";
	public static final String KEY_IMPACT_ALIGN = "impactAlign";

	private EffectiveTiming() {}

	public static double effectiveDuration(double motionDurationSeconds, double maxDeltaSeconds) {
		return Math.max(0.05, motionDurationSeconds) + Math.max(0.0, maxDeltaSeconds);
	}

	public static void writeInto(
		Map<String, Object> params,
		double motionDurationSeconds,
		double maxDeltaSeconds,
		ImpactAlign align
	) {
		if (params == null) return;
		params.put(KEY_MOTION_DURATION, Math.max(0.05, motionDurationSeconds));
		params.put(KEY_PROPAGATION_MAX_DELTA, Math.max(0.0, maxDeltaSeconds));
		params.put(KEY_EFFECTIVE_DURATION, effectiveDuration(motionDurationSeconds, maxDeltaSeconds));
		if (align != null) {
			params.put(KEY_IMPACT_ALIGN, align.name());
		}
	}

	public static double motionDurationOf(@Nullable Map<String, Object> params, double fallback) {
		if (params != null && params.get(KEY_MOTION_DURATION) instanceof Number n) {
			return Math.max(0.05, n.doubleValue());
		}
		return Math.max(0.05, fallback);
	}

	public static double effectiveDurationOf(@Nullable Map<String, Object> params, double fallback) {
		if (params != null && params.get(KEY_EFFECTIVE_DURATION) instanceof Number n) {
			return Math.max(0.05, n.doubleValue());
		}
		return Math.max(0.05, fallback);
	}
}
