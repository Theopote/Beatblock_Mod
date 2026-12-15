package com.beatblock.timeline.interaction;

import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * BB-368: refuse gesture commit when live params diverge from the gesture-start snapshot
 * outside keys owned by that gesture.
 */
public final class GestureParamIntegrity {

	private static final Set<String> MARKER_OWNED = ImpactAnchorTiming.PAYLOAD_KEYS;
	/** Trim owns timing / impact keys only (BB-374). */
	public static final Set<String> TRIM_OWNED = Set.of(
		ImpactAnchorTiming.KEY_MODE,
		ImpactAnchorTiming.KEY_OFFSET,
		"durationSeconds"
	);
	/** Move does not own parameter keys — all must match before. */
	private static final Set<String> MOVE_OWNED = Set.of();

	private GestureParamIntegrity() {
	}

	/** Overlay gesture-owned keys from {@code ownedSource} onto {@code liveBase}; leave other live keys. */
	public static Map<String, Object> mergeOwnedKeys(
		@Nullable Map<String, Object> liveBase,
		@Nullable Map<String, Object> ownedSource,
		Set<String> ownedKeys
	) {
		Map<String, Object> merged = new HashMap<>(liveBase != null ? liveBase : Map.of());
		Map<String, Object> source = ownedSource != null ? ownedSource : Map.of();
		for (String key : ownedKeys) {
			if (key == null) {
				continue;
			}
			if (source.containsKey(key)) {
				merged.put(key, source.get(key));
			} else {
				merged.remove(key);
			}
		}
		return merged;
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
