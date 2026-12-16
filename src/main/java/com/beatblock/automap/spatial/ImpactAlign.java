package com.beatblock.automap.spatial;

import org.jspecify.annotations.Nullable;

/** Which participant's Impact lands on the musical Impact time. */
public enum ImpactAlign {
	FIRST,
	MID,
	LAST;

	public static ImpactAlign fromValue(@Nullable Object value) {
		if (value == null) return FIRST;
		try {
			return ImpactAlign.valueOf(String.valueOf(value).trim().toUpperCase());
		} catch (IllegalArgumentException ex) {
			return FIRST;
		}
	}
}
