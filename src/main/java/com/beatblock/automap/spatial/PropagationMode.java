package com.beatblock.automap.spatial;

import org.jspecify.annotations.Nullable;

/** AE.3.1: how participant delays are derived. */
public enum PropagationMode {
	/** Intentional cascade: delay from sorted rank index. */
	BY_ORDER,
	/** Spatial wave: delay from projection / distance normalized into span. */
	BY_DISTANCE;

	public static PropagationMode fromValue(@Nullable Object value) {
		if (value == null) return BY_ORDER;
		try {
			return PropagationMode.valueOf(String.valueOf(value).trim().toUpperCase());
		} catch (IllegalArgumentException ex) {
			return BY_ORDER;
		}
	}
}
