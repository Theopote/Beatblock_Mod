package com.beatblock.timeline.rendering;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * EE-108: remaps row-indexed UI state saved before dynamic animation rows were inserted
 * (32 slots after {@link TimelineTrackMeta#ROW_ANIM_AUTO}).
 */
public final class TimelineTrackUiRowMigration {

	private TimelineTrackUiRowMigration() {}

	/** Inclusive end index of pre-EE.1 tail rows in persisted arrays (build + camera + global). */
	public static int legacyTailRowCount() {
		return TimelineTrackMeta.MAX_BUILD_LAYER_ROWS + 2;
	}

	public static int legacyContentRowCountBeforeDynamicRows() {
		return TimelineTrackMeta.ROW_ANIM_AUTO + 1 + legacyTailRowCount();
	}

	public static boolean needsMigration(int persistedLockedLength) {
		return persistedLockedLength > 0
			&& persistedLockedLength < TimelineLayout.CONTENT_ROW_COUNT
			&& persistedLockedLength <= legacyContentRowCountBeforeDynamicRows();
	}

	public static boolean[] migrateLockedStates(boolean[] lockedStates) {
		if (lockedStates == null || !needsMigration(lockedStates.length)) {
			return lockedStates;
		}
		boolean[] migrated = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
		int pivot = TimelineTrackMeta.ROW_ANIM_AUTO + 1;
		int shift = TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS;
		for (int i = 0; i < lockedStates.length; i++) {
			if (!lockedStates[i]) continue;
			int target = i;
			if (i >= pivot && i < pivot + legacyTailRowCount()) {
				target = i + shift;
			}
			if (target >= 0 && target < migrated.length) {
				migrated[target] = true;
			}
		}
		return migrated;
	}

	public static Map<Integer, String> migrateCustomNames(Map<Integer, String> names) {
		if (names == null || names.isEmpty()) {
			return names;
		}
		int maxKey = names.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
		if (!needsMigration(maxKey + 1)) {
			return names;
		}
		int pivot = TimelineTrackMeta.ROW_ANIM_AUTO + 1;
		int shift = TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS;
		Map<Integer, String> migrated = new HashMap<>();
		for (Map.Entry<Integer, String> entry : names.entrySet()) {
			Integer row = entry.getKey();
			if (row == null) continue;
			int target = row;
			if (row >= pivot && row < pivot + legacyTailRowCount()) {
				target = row + shift;
			}
			if (target >= 0 && target < TimelineLayout.CONTENT_ROW_COUNT) {
				migrated.put(target, entry.getValue());
			}
		}
		return migrated;
	}

	public static Set<Integer> migrateCollapsedGroupRows(Set<Integer> collapsedRows) {
		return collapsedRows;
	}
}