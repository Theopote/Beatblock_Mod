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

	public static Map<String, Object> freeze(@Nullable Map<String, Object> source) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		Map<String, Object> frozen = new LinkedHashMap<>();
		for (var entry : source.entrySet()) {
			if (entry.getKey() == null) {
				continue;
			}
			frozen.put(entry.getKey(), freezeValue(entry.getValue()));
		}
		return Map.copyOf(frozen);
	}

	public static @Nullable Object freezeValue(@Nullable Object value) {
		if (value == null || value instanceof String || value instanceof Number
			|| value instanceof Boolean || value instanceof Character || value instanceof Enum<?>) {
			return value;
		}
		if (value instanceof Map<?, ?> map) {
			Map<String, Object> frozen = new LinkedHashMap<>();
			for (var entry : map.entrySet()) {
				frozen.put(String.valueOf(entry.getKey()), freezeValue(entry.getValue()));
			}
			return Map.copyOf(frozen);
		}
		if (value instanceof Iterable<?> iterable) {
			List<Object> frozen = new ArrayList<>();
			for (Object item : iterable) {
				frozen.add(freezeValue(item));
			}
			return List.copyOf(frozen);
		}
		if (value.getClass().isArray()) {
			List<Object> frozen = new ArrayList<>(Array.getLength(value));
			for (int i = 0; i < Array.getLength(value); i++) {
				frozen.add(freezeValue(Array.get(value, i)));
			}
			return List.copyOf(frozen);
		}
		// Opaque immutable-ish domain objects (plans/configs) kept by identity.
		return value;
	}
}
