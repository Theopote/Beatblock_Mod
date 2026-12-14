package com.beatblock.engine.influence;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

/**
 * Internal Musical Pulse art styles (AE.1.2 R1). Peak stays at Musical Impact; Energy scales amplitude only.
 */
public enum PulseMotionStyle {
	/** Gentle attack/release — melody / atmosphere. */
	SOFT,
	/** Fast attack, slower release — drums / downbeats. */
	PUNCH,
	/** Controlled secondary rebound after Impact, settled by End — high-energy. */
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
		return scale((double) documentProgress, (double) uImpact, energy, peakScale, style);
	}

	/** BB-349: double progress / impact ratio until pose output. */
	public static float scale(
		double documentProgress,
		double uImpact,
		float energy,
		float peakScale,
		PulseMotionStyle style
	) {
		double u = clamp01(documentProgress);
		double ui = clamp01(uImpact);
		double e = sanitizeEnergy(energy);
		double peak = sanitizePeak(peakScale);
		double amp = (peak - 1.0) * e;
		PulseMotionStyle resolved = style != null ? style : PUNCH;

		double envelope = switch (resolved) {
			case SOFT -> softEnvelope(u, ui);
			case PUNCH -> punchEnvelope(u, ui);
			case ELASTIC -> elasticEnvelope(u, ui);
		};
		float scale = (float) (1.0 + amp * envelope);
		if (!Float.isFinite(scale)) scale = 1f;
		if (scale < 0.85f) scale = 0.85f;
		if (scale > 2.4f) scale = 2.4f;
		return scale;
	}

	/** Smooth attack to peak, smooth release to 1. */
	private static double softEnvelope(double u, double ui) {
		if (ui == 0.0) {
			return Math.cos(u * Math.PI * 0.5);
		}
		if (u <= ui) {
			return smooth01(u / ui);
		}
		double releaseSpan = 1.0 - ui;
		double r = releaseSpan <= 0.0 ? 1.0 : (u - ui) / releaseSpan;
		return 1.0 - smooth01(r);
	}

	/** Fast attack, slower release. */
	private static double punchEnvelope(double u, double ui) {
		if (ui == 0.0) {
			return Math.pow(1.0 - u, 1.6);
		}
		if (u <= ui) {
			return Math.pow(u / ui, 0.45);
		}
		double releaseSpan = 1.0 - ui;
		double r = releaseSpan <= 0.0 ? 1.0 : (u - ui) / releaseSpan;
		return Math.pow(1.0 - r, 1.7);
	}

	/**
	 * Punch-like attack; release has a damped secondary rebound below the Impact peak (BB-346).
	 */
	private static double elasticEnvelope(double u, double ui) {
		if (ui == 0.0) {
			return elasticRelease(u);
		}
		if (u <= ui) {
			return Math.pow(u / ui, 0.45);
		}
		double releaseSpan = 1.0 - ui;
		double r = releaseSpan <= 0.0 ? 1.0 : (u - ui) / releaseSpan;
		return elasticRelease(r);
	}

	/**
	 * Release envelope: 1 at Impact, at least one secondary local max &lt; 1, 0 at End.
	 */
	private static double elasticRelease(double r) {
		r = clamp01(r);
		if (r <= 0.0) {
			return 1.0;
		}
		if (r >= 1.0) {
			return 0.0;
		}
		// Fast primary decay + explicit secondary bump that creates a local max below 1.
		double primary = Math.pow(1.0 - r, 3.2);
		double bumpCenter = 0.34;
		double bumpWidth = 0.12;
		double x = (r - bumpCenter) / bumpWidth;
		double bump = 0.48 * Math.exp(-x * x) * (1.0 - r);
		double env = primary + bump;
		if (env < 0.0) env = 0.0;
		if (env > 1.0) env = 1.0;
		return env;
	}

	private static double smooth01(double t) {
		t = clamp01(t);
		return t * t * (3.0 - 2.0 * t);
	}

	private static double sanitizeEnergy(float energy) {
		if (!Float.isFinite(energy) || energy < 0f) {
			return 0.0;
		}
		return Math.min(1.5, energy);
	}

	private static double sanitizePeak(float peakScale) {
		if (!Float.isFinite(peakScale)) {
			return 1.3;
		}
		return Math.max(1.0, Math.min(2.2, peakScale));
	}

	private static double clamp01(double v) {
		if (!(v > 0.0)) return 0.0;
		if (v >= 1.0) return 1.0;
		return v;
	}
}
