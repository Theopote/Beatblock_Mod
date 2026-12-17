package com.beatblock.timeline.binding;

import org.jspecify.annotations.Nullable;

/**
 * 方块动作的空间调度模式。
 */
public enum SpatialDispatchMode {
	ALL,
	SEQUENTIAL,
	RADIAL,
	RANDOM,
	SPIRAL,
	/** Mirror from center outward along the sort axis (AE.3.4). */
	MIRROR,
	/** Alternate even/odd spatial ranks (AE.3.4). */
	ALTERNATE;

	public static SpatialDispatchMode fromValue(@Nullable Object value) {
		if (value == null) return ALL;
		try {
			return SpatialDispatchMode.valueOf(String.valueOf(value).trim().toUpperCase());
		} catch (IllegalArgumentException ex) {
			return ALL;
		}
	}
}
