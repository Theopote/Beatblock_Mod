package com.beatblock.timeline.impact;

import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * AE.1 Impact Anchor timing mode (document SoT).
 * Missing / unknown payload values resolve to {@link #LEGACY_START}.
 */
public enum ImpactAnchorMode {
	/** Exact AE.0 behavior — no musical impact remapping. */
	LEGACY_START,
	/** Musical contact / peak at {@code start + impactOffsetSeconds}. */
	MUSICAL_IMPACT;

	public static ImpactAnchorMode fromValue(@Nullable Object raw) {
		if (raw == null) {
			return LEGACY_START;
		}
		String text = String.valueOf(raw).trim();
		if (text.isEmpty()) {
			return LEGACY_START;
		}
		try {
			return ImpactAnchorMode.valueOf(text.toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ignored) {
			return LEGACY_START;
		}
	}
}
