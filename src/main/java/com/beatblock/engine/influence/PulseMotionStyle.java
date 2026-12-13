package com.beatblock.engine.influence;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

/**
 * Internal Musical Pulse art styles (AE.1.2). Peak stays at Musical Impact; Energy scales amplitude only.
 */
public enum PulseMotionStyle {
	/** Gentle attack/release — melody / atmosphere. */
	SOFT,
	/** Fast attack, slower release — drums / downbeats. */
	PUNCH,
	/** Post-peak light oscillation, settled by End — high-energy. */
	ELASTIC;

	public static final String KEY = "pulseMotionStyle";

	public static PulseMotionStyle fromParams(@Nullable Map<String, Object> params) {
		if (params == null) {
			return PUNCH;
		}
		Object raw = params.get(KEY);
		if (raw == null) {
			return PUNCH;
		}
		String text = String.valueOf(raw).trim().toUpperCase(Locale.ROOT);
		try {
			return PulseMotionStyle.valueOf(text);
		} catch (IllegalArgumentException ignored) {
			return PUNCH;
		}
	}

	/**
	 * Uniform scale factor with peak at {@code uImpact}.
	 *
	 * @param peakScale preset peak (e.g. 1.3)
	 */
	public static float scale(
		float documentProgress,
		float uImpact,
		float energy,
		float peakScale,
		PulseMotionStyle style
	) {
		float u = clamp01(documentProgress);
		float ui = clamp01(uImpact);
		float e = Math.max(0f, Math.min(1.5f, energy));
		float peak = Math.max(1f, Math.min(2.2f, peakScale));
		float amp = (peak - 1f) * e;
		PulseMotionStyle resolved = style != null ? style : PUNCH;

		float envelope = switch (resolved) {
			case SOFT -> softEnvelope(u, ui);
			case PUNCH -> punchEnvelope(u, ui);
			case ELASTIC -> elasticEnvelope(u, ui);
		};
		float scale = 1f + amp * envelope;
		if (scale < 0.85f) scale = 0.85f;
		if (scale > 2.4f) scale = 2.4f;
		return scale;
	}

	/** Smooth attack to peak, smooth release to 1. */
	private static float softEnvelope(float u, float ui) {
		if (ui <= 1e-7f) {
			return (float) Math.cos(u * Math.PI * 0.5); // start at peak, ease to 0
		}
		if (u <= ui) {
			float a = u / ui;
			return smooth01(a);
		}
		float r = (u - ui) / Math.max(1e-7f, 1f - ui);
		return 1f - smooth01(r);
	}

	/** Fast attack, slower release. */
	private static float punchEnvelope(float u, float ui) {
		if (ui <= 1e-7f) {
			float r = u;
			return (float) Math.pow(1f - r, 1.6);
		}
		if (u <= ui) {
			float a = u / ui;
			return (float) Math.pow(a, 0.45);
		}
		float r = (u - ui) / Math.max(1e-7f, 1f - ui);
		return (float) Math.pow(1f - r, 1.7);
	}

	/** Punch plus one damped post-peak ripple, zero at End. */
	private static float elasticEnvelope(float u, float ui) {
		float base = punchEnvelope(u, ui);
		if (u <= ui || ui >= 1f - 1e-7f) {
			return base;
		}
		float r = (u - ui) / (1f - ui);
		float ripple = (float) (0.22 * Math.exp(-4.5 * r) * Math.sin(2.0 * Math.PI * r));
		float env = base + ripple * (1f - r);
		return env < 0f ? 0f : env;
	}

	private static float smooth01(float t) {
		t = clamp01(t);
		return t * t * (3f - 2f * t);
	}

	private static float clamp01(float v) {
		if (v <= 0f) return 0f;
		if (v >= 1f) return 1f;
		return v;
	}
}
