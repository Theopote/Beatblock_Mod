package com.beatblock.automap.spatial;

import org.jspecify.annotations.Nullable;

/** Radial / distance measurement for AE.3.1. */
public enum DistanceMetric {
	/** Horizontal plane (XZ) — stage-relative waves. */
	HORIZONTAL,
	/** Full 3D Euclidean. */
	WORLD3D;

	public static DistanceMetric fromValue(@Nullable Object value) {
		if (value == null) return HORIZONTAL;
		try {
			return DistanceMetric.valueOf(String.valueOf(value).trim().toUpperCase());
		} catch (IllegalArgumentException ex) {
			return HORIZONTAL;
		}
	}
}
