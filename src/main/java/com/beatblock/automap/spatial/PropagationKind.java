package com.beatblock.automap.spatial;

import org.jspecify.annotations.Nullable;

/** AE.3.1 first-class spatial propagation kinds (motifs map onto these). */
public enum PropagationKind {
	SIMULTANEOUS,
	LINEAR,
	RADIAL,
	MIRROR,
	ALTERNATE;

	public static PropagationKind fromValue(@Nullable Object value) {
		if (value == null) return LINEAR;
		try {
			return PropagationKind.valueOf(String.valueOf(value).trim().toUpperCase());
		} catch (IllegalArgumentException ex) {
			return LINEAR;
		}
	}
}
