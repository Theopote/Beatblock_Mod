package com.beatblock.automap.semantic;

import org.jspecify.annotations.Nullable;

/**
 * AE.2.3 Phase E: band → stage role expression defaults (StageCast already binds targets).
 */
public final class MultiBandRoleSupport {

	private MultiBandRoleSupport() {}

	/** Suggested animation for a normalized feature band when no AutoMapRule is set. */
	public static String defaultAnimationForBand(@Nullable String normalizedFeatureKey) {
		String band = normalizedFeatureKey != null ? normalizedFeatureKey : "low";
		return switch (band) {
			case "mid" -> "Pulse";
			case "high" -> "Pulse";
			default -> "RhythmDrop";
		};
	}

	public static float defaultHeightForBand(@Nullable String normalizedFeatureKey) {
		String band = normalizedFeatureKey != null ? normalizedFeatureKey : "low";
		return switch (band) {
			case "high" -> 2.5f;
			case "mid" -> 3.5f;
			default -> 5.5f;
		};
	}
}
