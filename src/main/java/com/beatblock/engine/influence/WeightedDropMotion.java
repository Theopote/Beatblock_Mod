package com.beatblock.engine.influence;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Deterministic Weighted Drop pose for {@code RhythmDrop} under {@code MUSICAL_IMPACT}.
 * Impact document time is fixed by the caller; this only shapes height/scale around contact.
 * <p>
 * {@link #KEY_BOUNCE} / {@link #KEY_COMPRESSION} are peak fractions of Energy-scaled fall height
 * and baseline scale respectively (normalized envelopes). Contact at Impact uses scale {@code 1}.
 */
public final class WeightedDropMotion {

	public static final String KEY_BOUNCE = "dropBounceAmount";
	public static final String KEY_DAMPING = "dropDamping";
	public static final String KEY_COMPRESSION = "dropContactCompression";

	/** Peak bounce as fraction of Energy-scaled fall height. */
	public static final float DEFAULT_BOUNCE = 0.18f;
	public static final float DEFAULT_DAMPING = 5.0f;
	/** Peak contact compression as fraction of scale (BB-350 peak-fraction semantics). */
	public static final float DEFAULT_COMPRESSION = 0.12f;

	public static final float ENERGY_FLOOR = 0.15f;
	public static final float DAMPING_MIN = 0.5f;
	public static final float DAMPING_MAX = 20.0f;

	/** Max of {@code 4τ(1−τ)³} on (0,1) at τ=1/4. */
	public static final double COMPRESSION_ENV_PEAK = 4.0 * 0.25 * Math.pow(0.75, 3.0);

	public record Sample(float heightAboveBaseline, float scale) {
		public Sample {
			heightAboveBaseline = Math.max(0f, heightAboveBaseline);
			if (!Float.isFinite(scale)) scale = 1f;
			if (scale < 0.5f) scale = 0.5f;
			if (scale > 1.5f) scale = 1.5f;
			if (!Float.isFinite(heightAboveBaseline)) heightAboveBaseline = 0f;
		}

		public float bottomAnchorYOffset() {
			return (float) (-0.5 * (1.0 - scale));
		}
	}

	private WeightedDropMotion() {
	}

	public static Sample evaluate(
		float documentProgress,
		float uImpact,
		float energy,
		float fallHeight,
		@Nullable Map<String, Object> params
	) {
		return evaluate((double) documentProgress, (double) uImpact, energy, fallHeight, params);
	}

	/** BB-349: double progress / impact ratio until pose output. */
	public static Sample evaluate(
		double documentProgress,
		double uImpact,
		float energy,
		float fallHeight,
		@Nullable Map<String, Object> params
	) {
		double u = clamp01(documentProgress);
		double ui = clamp01(uImpact);
		double eMap = energyMap(energy);
		double height = Math.max(0.0, fallHeight) * eMap;
		double bounceFrac = sanitizeUnit(param(params, KEY_BOUNCE, DEFAULT_BOUNCE), DEFAULT_BOUNCE);
		double damping = sanitizeDamping(param(params, KEY_DAMPING, DEFAULT_DAMPING));
		double compressionPeak = sanitizeUnit(param(params, KEY_COMPRESSION, DEFAULT_COMPRESSION), DEFAULT_COMPRESSION)
			* eMap;

		if (ui == 0.0) {
			return release(u, height, bounceFrac, damping, compressionPeak);
		}
		if (u <= ui) {
			double p = u / ui;
			double h = height * (1.0 - p * p);
			return new Sample((float) h, 1f);
		}
		double releaseSpan = 1.0 - ui;
		double tau = releaseSpan <= 0.0 ? 1.0 : (u - ui) / releaseSpan;
		return release(clamp01(tau), height, bounceFrac, damping, compressionPeak);
	}

	private static Sample release(
		double tau,
		double height,
		double bounceFrac,
		double damping,
		double compressionPeak
	) {
		tau = clamp01(tau);
		if (tau <= 0.0 || tau >= 1.0) {
			return new Sample(0f, 1f);
		}

		double unitEnv = bounceUnitEnvelope(tau, damping);
		double peak = bounceEnvelopePeak(damping);
		double bounceY = bounceFrac * height * (peak > 1e-12 ? unitEnv / peak : 0.0);
		// BB-350: never exceed declared peak fraction (guards under-sampled peak denom).
		double bounceCap = bounceFrac * height;
		if (bounceY > bounceCap) bounceY = bounceCap;
		if (bounceY < 0.0) bounceY = 0.0;

		double compressionEnv = 4.0 * tau * Math.pow(1.0 - tau, 3.0);
		double compressionNorm = compressionEnv / COMPRESSION_ENV_PEAK;
		float scale = (float) (1.0 - compressionPeak * compressionNorm);
		return new Sample((float) bounceY, scale);
	}

	private static double bounceUnitEnvelope(double tau, double damping) {
		double settle = (1.0 - tau) * (1.0 - tau);
		return Math.exp(-damping * tau) * Math.sin(Math.PI * tau) * settle;
	}

	private static double bounceEnvelopePeak(double damping) {
		double peak = 0.0;
		// Denser early samples so high damping peaks near 0 are captured (BB-350).
		for (int i = 1; i <= 256; i++) {
			double t = i / 256.0;
			double v = bounceUnitEnvelope(t, damping);
			if (v > peak) peak = v;
		}
		return peak > 1e-12 ? peak : 1.0;
	}

	public static float energyMap(float energy) {
		if (!Float.isFinite(energy) || energy < 0f) {
			return ENERGY_FLOOR;
		}
		return Math.max(ENERGY_FLOOR, Math.min(1.5f, energy));
	}

	public static float clampDamping(float damping) {
		if (!Float.isFinite(damping)) {
			return DEFAULT_DAMPING;
		}
		if (damping < DAMPING_MIN) return DAMPING_MIN;
		if (damping > DAMPING_MAX) return DAMPING_MAX;
		return damping;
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

	private static double sanitizeDamping(float raw) {
		return clampDamping(raw);
	}

	private static double clamp01(double v) {
		if (!(v > 0.0)) return 0.0;
		if (v >= 1.0) return 1.0;
		return v;
	}
}
