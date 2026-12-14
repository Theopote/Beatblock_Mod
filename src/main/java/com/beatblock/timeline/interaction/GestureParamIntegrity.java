package com.beatblock.timeline.interaction;

import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * BB-368: refuse gesture commit when live params diverge from the gesture-start snapshot
 * outside keys owned by that gesture.
 */
public final class GestureParamIntegrity {

	private static final Set<String> MARKER_OWNED = ImpactAnchorTiming.PAYLOAD_KEYS;
	private static final Set<String> TRIM_OWNED = Set.of(
		ImpactAnchorTiming.KEY_MODE,
		ImpactAnchorTiming.KEY_OFFSET,
		"durationSeconds"
	);
	/** Move does not own parameter keys — all must match before. */
	private static final Set<String> MOVE_OWNED = Set.of();

	private GestureParamIntegrity() {
	}

	public static boolean markerParamsUnchangedExceptOwned(
		@Nullable Map<String, Object> before,
		@Nullable Map<String, Object> live
	) {
		return nonOwnedEqual(before, live, MARKER_OWNED);
	}

	public static boolean moveParamsUnchanged(
		@Nullable Map<String, Object> before,
		@Nullable Map<String, Object> live
	) {
		return nonOwnedEqual(before, live, MOVE_OWNED);
	}

	public static boolean trimParamsUnchangedExceptOwned(
		@Nullable Map<String, Object> before,
		@Nullable Map<String, Object> live
	) {
		return nonOwnedEqual(before, live, TRIM_OWNED);
	}

	static boolean nonOwnedEqual(
		@Nullable Map<String, Object> before,
		@Nullable Map<String, Object> live,
		Set<String> ownedKeys
	) {
		if (before == null && live == null) {
			return true;
		}
		if (before == null || live == null) {
			return false;
		}
		for (Map.Entry<String, Object> e : before.entrySet()) {
			String key = e.getKey();
			if (key == null || ownedKeys.contains(key)) {
				continue;
			}
			if (!Objects.equals(stringify(e.getValue()), stringify(live.get(key)))) {
				return false;
			}
		}
		for (String key : live.keySet()) {
			if (key == null || ownedKeys.contains(key) || before.containsKey(key)) {
				continue;
			}
			// Live gained a non-owned key that before lacked.
			return false;
		}
		return true;
	}

	private static String stringify(@Nullable Object value) {
		return value == null ? "" : String.valueOf(value);
	}
}
