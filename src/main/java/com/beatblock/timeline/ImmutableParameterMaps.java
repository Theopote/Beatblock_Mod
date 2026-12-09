package com.beatblock.timeline;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deep-freeze helpers for Timeline event / metadata parameter maps (Phase 1.3 compile freeze).
 */
public final class ImmutableParameterMaps {

	private ImmutableParameterMaps() {}

	/**
	 * Deep-freeze a parameter map.
	 * <ul>
	 *   <li>Null keys and null values are omitted ({@code Map.copyOf} forbids nulls) — BB-225.</li>
	 *   <li>Unsupported mutable types are kept by identity (opaque domain objects).</li>
	 * </ul>
	 */
	public static Map<String, Object> freeze(@Nullable Map<String, Object> source) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		Map<String, Object> frozen = new LinkedHashMap<>();
		for (var entry : source.entrySet()) {
			if (entry.getKey() == null) {
				continue;
			}
			Object frozenValue = freezeValue(entry.getValue());
			if (frozenValue == null) {
				continue;
			}
			frozen.put(entry.getKey(), frozenValue);
		}
		return Map.copyOf(frozen);
	}

	/**
	 * Freeze a nested parameter value.
	 * Null stays null (callers must omit before {@code Map}/{@code List}.copyOf).
	 * Nested maps/lists drop null entries; unsupported types stay by identity (BB-225).
	 */
	public static @Nullable Object freezeValue(@Nullable Object value) {
		if (value == null || value instanceof String || value instanceof Number
			|| value instanceof Boolean || value instanceof Character || value instanceof Enum<?>) {
			return value;
		}
		if (value instanceof Map<?, ?> map) {
			Map<String, Object> frozen = new LinkedHashMap<>();
			for (var entry : map.entrySet()) {
				if (entry.getKey() == null) {
					continue;
				}
				Object frozenValue = freezeValue(entry.getValue());
				if (frozenValue == null) {
					continue;
				}
				frozen.put(String.valueOf(entry.getKey()), frozenValue);
			}
			return Map.copyOf(frozen);
		}
		if (value instanceof Iterable<?> iterable) {
			List<Object> frozen = new ArrayList<>();
			for (Object item : iterable) {
				Object frozenItem = freezeValue(item);
				if (frozenItem != null) {
					frozen.add(frozenItem);
				}
			}
			return List.copyOf(frozen);
		}
		if (value.getClass().isArray()) {
			List<Object> frozen = new ArrayList<>(Array.getLength(value));
			for (int i = 0; i < Array.getLength(value); i++) {
				Object frozenItem = freezeValue(Array.get(value, i));
				if (frozenItem != null) {
					frozen.add(frozenItem);
				}
			}
			return List.copyOf(frozen);
		}
		// Opaque immutable-ish domain objects (plans/configs) kept by identity.
		return value;
	}
}
