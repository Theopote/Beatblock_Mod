package com.beatblock.timeline.rendering;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineTrackUiRowMigrationTest {

	@Test
	void shiftsLegacyBuildLayerLockForwardByDynamicRowSlots() {
		int legacyLen = TimelineTrackUiRowMigration.legacyContentRowCountBeforeDynamicRows();
		boolean[] legacy = new boolean[legacyLen];
		int oldFirstBuildRow = TimelineTrackMeta.ROW_ANIM_AUTO + 1;
		legacy[oldFirstBuildRow] = true;

		boolean[] migrated = TimelineTrackUiRowMigration.migrateLockedStates(legacy);
		assertFalse(migrated[oldFirstBuildRow]);
		int newFirstBuildRow = TimelineTrackMeta.ROW_BUILD_LAYER_START;
		assertTrue(migrated[newFirstBuildRow]);
	}

	@Test
	void shiftsLegacyCustomNamesOnBuildRows() {
		int oldFirstBuildRow = TimelineTrackMeta.ROW_ANIM_AUTO + 1;
		var migrated = TimelineTrackUiRowMigration.migrateCustomNames(
			Map.of(oldFirstBuildRow, "Layer A"));

		assertTrue(migrated.containsKey(TimelineTrackMeta.ROW_BUILD_LAYER_START));
		assertTrue(migrated.containsValue("Layer A"));
	}
}