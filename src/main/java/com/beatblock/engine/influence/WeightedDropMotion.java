package com.beatblock.engine.influence;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Deterministic Weighted Drop pose for {@code RhythmDrop} under {@code MUSICAL_IMPACT} (AE.1.2).
 * Impact document time is fixed by the caller; this only shapes height/scale around contact.
 */
public final class WeightedDropMotion {

	public static final String KEY_BOUNCE = "dropBounceAmount";
	public static final String KEY_DAMPING = "dropDamping";
	public static final String KEY_COMPRESSION = "dropContactCompression";

	/** Default bounce as fraction of fall height. */
	public static final float DEFAULT_BOUNCE = 0.18f;
	public static final float DEFAULT_DAMPING = 5.0f;
	public static final float DEFAULT_COMPRESSION = 0.12f;

	public record Sample(float heightAboveBaseline, float scale) {
		public Sample {
			heightAboveBaseline = Math.max(0f, heightAboveBaseline);
			if (scale < 0.5f) scale = 0.5f;
			if (scale > 1.5f) scale = 1.5f;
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
		float u = clamp01(documentProgress);
		float ui = clamp01(uImpact);
		float e = Math.max(0f, Math.min(1.5f, energy));
		float height = Math.max(0f, fallHeight) * Math.max(0.15f, e);
		float bounceAmt = clamp01(param(params, KEY_BOUNCE, DEFAULT_BOUNCE));
		float damping = Math.max(0.5f, param(params, KEY_DAMPING, DEFAULT_DAMPING));
		float compression = clamp01(param(params, KEY_COMPRESSION, DEFAULT_COMPRESSION));

		if (ui <= 1e-7f) {
			// Zero Anticipation: start at contact, then release only.
			return release(u, height, bounceAmt, damping, compression);
		}
		if (u <= ui) {
			float p = u / ui;
			float h = height * (1f - p * p);
			return new Sample(h, 1f);
		}
		float releaseSpan = 1f - ui;
		float tau = releaseSpan <= 1e-7f ? 1f : (u - ui) / releaseSpan;
		return release(clamp01(tau), height, bounceAmt, damping, compression);
	}

	private static Sample release(
		float tau,
		float height,
		float bounceAmt,
		float damping,
		float compression
	) {
		float settle = 1f - tau;
		settle = settle * settle; // ease-out settle weight
		double envelope = Math.exp(-damping * tau) * Math.sin(Math.PI * tau);
		float bounceY = (float) (bounceAmt * height * Math.max(0.0, envelope) * settle);
		float scale = 1f - compression * (float) Math.exp(-damping * 1.8 * tau) * (1f - tau);
		return new Sample(bounceY, scale);
	}

	private static float param(@Nullable Map<String, Object> params, String key, float fallback) {
		if (params == null) return fallback;
		Object raw = params.get(key);
		if (raw instanceof Number number) {
			return number.floatValue();
		}
		return fallback;
	}

	private static float clamp01(float v) {
		if (v <= 0f) return 0f;
		if (v >= 1f) return 1f;
		return v;
	}
}
