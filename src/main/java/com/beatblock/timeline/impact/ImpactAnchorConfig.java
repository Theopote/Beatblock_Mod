package com.beatblock.timeline.impact;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Minimal AE.1.1 write helpers for Impact Anchor fields (not a full authoring UI).
 */
public final class ImpactAnchorConfig {

	private ImpactAnchorConfig() {
	}

	/**
	 * Apply {@link ImpactAnchorMode#MUSICAL_IMPACT} with the given offset onto a parameter map.
	 *
	 * @throws IllegalArgumentException when validation fails
	 */
	public static @NonNull Map<String, Object> withMusicalImpact(
		@Nullable Map<String, Object> base,
		@Nullable String animationType,
		double durationSeconds,
		double impactOffsetSeconds
	) {
		Map<String, Object> map = base != null ? new HashMap<>(base) : new HashMap<>();
		ImpactAnchorTiming.writeInto(
			map,
			animationType,
			durationSeconds,
			ImpactAnchorMode.MUSICAL_IMPACT,
			impactOffsetSeconds
		);
		return map;
	}

	/** Explicit Legacy mode (optional — missing keys already mean Legacy). */
	public static @NonNull Map<String, Object> withLegacyStart(@Nullable Map<String, Object> base) {
		Map<String, Object> map = base != null ? new HashMap<>(base) : new HashMap<>();
		map.put(ImpactAnchorTiming.KEY_MODE, ImpactAnchorMode.LEGACY_START.name());
		map.remove(ImpactAnchorTiming.KEY_OFFSET);
		return map;
	}
}
