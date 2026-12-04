package com.beatblock.ui.preferences;

import com.beatblock.ui.i18n.BBTexts;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the read-only Global Shortcut Cheat Sheet snapshot (current bindings,
 * default bindings, customization state, and live conflict check).
 */
public final class ShortcutOverviewBuilder {

	public record Row(
		BeatBlockShortcutId id,
		String label,
		String currentChord,
		String defaultChord,
		boolean customized
	) {}

	public record Snapshot(
		List<Row> rows,
		boolean hasConflicts,
		List<String> conflictMessages
	) {}

	private ShortcutOverviewBuilder() {}

	public static Snapshot buildCurrent() {
		return build(UiPreferences.allShortcuts());
	}

	public static Snapshot build(Map<BeatBlockShortcutId, String> bindings) {
		EnumMap<BeatBlockShortcutId, String> effective = new EnumMap<>(BeatBlockShortcutId.class);
		List<Row> rows = new ArrayList<>(BeatBlockShortcutId.values().length);
		for (BeatBlockShortcutId id : BeatBlockShortcutId.values()) {
			String raw = bindings != null && bindings.get(id) != null && !bindings.get(id).isBlank()
				? bindings.get(id).trim()
				: id.defaultChord();
			ShortcutChord parsed = ShortcutChord.parse(raw);
			String display = parsed != null ? parsed.normalize() : raw;
			effective.put(id, raw);
			String label = BBTexts.get("beatblock.preferences.shortcut." + id.id());
			boolean customized = !display.equalsIgnoreCase(id.defaultChord());
			rows.add(new Row(id, label, display, id.defaultChord(), customized));
		}
		ShortcutValidation.Result validation = ShortcutValidation.validate(effective);
		return new Snapshot(
			List.copyOf(rows),
			!validation.ok(),
			validation.errors()
		);
	}
}
