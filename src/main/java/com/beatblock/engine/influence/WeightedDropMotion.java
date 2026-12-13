package com.beatblock.engine.influence;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Deterministic Weighted Drop pose for {@code RhythmDrop} under {@code MUSICAL_IMPACT} (AE.1.2 R1).
 * Impact document time is fixed by the caller; this only shapes height/scale around contact.
 * <p>
 * {@link #KEY_BOUNCE} is the peak bounce height as a fraction of Energy-scaled fall height
 * (normalized envelope). Contact at Impact uses scale {@code 1}; compression forms after contact.
 */
public final class WeightedDropMotion {

	public static final String KEY_BOUNCE = "dropBounceAmount";
	public static final String KEY_DAMPING = "dropDamping";
	public static final String KEY_COMPRESSION = "dropContactCompression";

	/** Peak bounce as fraction of Energy-scaled fall height. */
	public static final float DEFAULT_BOUNCE = 0.18f;
	public static final float DEFAULT_DAMPING = 5.0f;
	public static final float DEFAULT_COMPRESSION = 0.12f;

	/**
	 * Minimum Energy multiplier for fall / bounce / compression amplitude (BB-345).
	 * Prevents near-zero Energy from collapsing the motion to an invisible nudge.
	 */
	public static final float ENERGY_FLOOR = 0.15f;

	public record Sample(float heightAboveBaseline, float scale) {
		public Sample {
			heightAboveBaseline = Math.max(0f, heightAboveBaseline);
			if (!Float.isFinite(scale)) scale = 1f;
			if (scale < 0.5f) scale = 0.5f;
			if (scale > 1.5f) scale = 1.5f;
			if (!Float.isFinite(heightAboveBaseline)) heightAboveBaseline = 0f;
		}

		/**
		 * Y delta to keep the visual block bottom on the baseline when the renderer
		 * scales about the block center (BB-344). Apply as
		 * {@code y = baselineY + heightAboveBaseline + bottomAnchorYOffset()}.
		 */
		public float bottomAnchorYOffset() {
			return (float) (-0.5 * (1.0 - scale));
		}
	}

	private WeightedDropMotion() {
	}

	/**
	 * @param documentProgress linear progress in {@code [0,1]}
	 * @param uImpact          normalized impact offset {@code impactOffset / duration}
	 * @param energy           event energy {@code [0,1]}
	 * @param fallHeight       baseline fall height (blocks)
	 */
	public static Sample evaluate(
		float documentProgress,
		float uImpact,
		float energy,
		float fallHeight,
		@Nullable Map<String, Object> params
	) {
		double u = clamp01(documentProgress);
		double ui = clamp01(uImpact);
		double eMap = energyMap(energy);
		double height = Math.max(0.0, fallHeight) * eMap;
		double bounceFrac = sanitizeUnit(param(params, KEY_BOUNCE, DEFAULT_BOUNCE), DEFAULT_BOUNCE);
		double damping = sanitizeMin(param(params, KEY_DAMPING, DEFAULT_DAMPING), 0.5, DEFAULT_DAMPING);
		double compression = sanitizeUnit(param(params, KEY_COMPRESSION, DEFAULT_COMPRESSION), DEFAULT_COMPRESSION)
			* eMap;

		// True Zero Anticipation: offset exactly 0 (BB-347). Short-but-legal spans stay non-zero.
		if (ui == 0.0) {
			return release(u, height, bounceFrac, damping, compression);
		}
		if (u <= ui) {
			double p = u / ui;
			double h = height * (1.0 - p * p);
			return new Sample((float) h, 1f);
		}
		double releaseSpan = 1.0 - ui;
		double tau = releaseSpan <= 0.0 ? 1.0 : (u - ui) / releaseSpan;
		return release(clamp01(tau), height, bounceFrac, damping, compression);
	}

	private static Sample release(
		double tau,
		double height,
		double bounceFrac,
		double damping,
		double compression
	) {
		tau = clamp01(tau);
		// Contact (tau==0): height 0, scale 1 — unified for normal + Zero Anticipation (BB-344).
		if (tau <= 0.0) {
			return new Sample(0f, 1f);
		}
		if (tau >= 1.0) {
			return new Sample(0f, 1f);
		}

		double unitEnv = bounceUnitEnvelope(tau, damping);
		double peak = bounceEnvelopePeak(damping);
		double bounceY = bounceFrac * height * (peak > 1e-12 ? unitEnv / peak : 0.0);
		if (bounceY < 0.0) bounceY = 0.0;

		// Compression: 0 at contact, rises quickly, recovers by End (continuous).
		double compressionEnv = 4.0 * tau * Math.pow(1.0 - tau, 3.0);
		float scale = (float) (1.0 - compression * compressionEnv);
		return new Sample((float) bounceY, scale);
	}

	/** Unit bounce shape before peak normalization. */
	private static double bounceUnitEnvelope(double tau, double damping) {
		double settle = (1.0 - tau) * (1.0 - tau);
		return Math.exp(-damping * tau) * Math.sin(Math.PI * tau) * settle;
	}

	/** Max of {@link #bounceUnitEnvelope} on {@code (0,1)} for this damping (deterministic sample). */
	private static double bounceEnvelopePeak(double damping) {
		double peak = 0.0;
		for (int i = 1; i < 64; i++) {
			double t = i / 64.0;
			double v = bounceUnitEnvelope(t, damping);
			if (v > peak) peak = v;
		}
		return peak > 1e-12 ? peak : 1.0;
	}

	/** Bounded Energy map shared by height, bounce, and compression (BB-345). */
	public static float energyMap(float energy) {
		if (!Float.isFinite(energy) || energy < 0f) {
			return ENERGY_FLOOR;
		}
		return Math.max(ENERGY_FLOOR, Math.min(1.5f, energy));
	}

	private static float param(@Nullable Map<String, Object> params, String key, float fallback) {
		if (params == null) return fallback;
		Object raw = params.get(key);
		if (raw instanceof Number number) {
			float v = number.floatValue();
			if (!Float.isFinite(v)) {
				return fallback;
			}
			return v;
		}
		return fallback;
	}

	private static double sanitizeUnit(float raw, float fallback) {
		if (!Float.isFinite(raw) || raw < 0f) {
			return clamp01(fallback);
		}
		return clamp01(raw);
	}

	private static double sanitizeMin(float raw, double min, float fallback) {
		if (!Float.isFinite(raw)) {
			return Math.max(min, fallback);
		}
		return Math.max(min, raw);
	}

	private static double clamp01(double v) {
		if (!(v > 0.0)) return 0.0; // also catches NaN
		if (v >= 1.0) return 1.0;
		return v;
	}
}
