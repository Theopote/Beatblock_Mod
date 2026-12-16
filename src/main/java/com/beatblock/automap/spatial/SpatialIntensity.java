package com.beatblock.automap.spatial;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

/**
 * AE.3.2 Phase C: minimal spatial intensity falloff (amplitude/energy only).
 * Does not move musical Impact times.
 */
public enum SpatialIntensity {
	UNIFORM,
	LINEAR_FALLOFF,
	RADIAL_FALLOFF,
	ALTERNATE;

	public static final String KEY = "spatialIntensity";

	public static SpatialIntensity fromParams(@Nullable Map<String, Object> params) {
		if (params == null) return UNIFORM;
		Object raw = params.get(KEY);
		if (raw == null) return UNIFORM;
		try {
			return SpatialIntensity.valueOf(String.valueOf(raw).trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ex) {
			return UNIFORM;
		}
	}

	/**
	 * @param index participant order index after propagate
	 * @param count participant count
	 * @param deltaSeconds this participant's Δt
	 * @param maxDelta max Δt in the table
	 */
	public float scale(float baseEnergy, int index, int count, double deltaSeconds, double maxDelta) {
		float e = Math.max(0f, Math.min(1f, baseEnergy));
		return switch (this) {
			case UNIFORM -> e;
			case LINEAR_FALLOFF, RADIAL_FALLOFF -> {
				double t = maxDelta <= 1e-12 ? 0.0 : Math.max(0.0, Math.min(1.0, deltaSeconds / maxDelta));
				yield Math.max(0f, Math.min(1f, e * (float) (1.0 - 0.35 * t)));
			}
			case ALTERNATE -> (index & 1) == 0
				? e
				: Math.max(0f, Math.min(1f, e * 0.75f));
		};
	}
}
