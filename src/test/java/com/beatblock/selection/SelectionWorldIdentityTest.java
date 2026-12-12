package com.beatblock.selection;

import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R2-02 / R4-01 / R4-02: selection BlockPos sets must not survive across world identities,
 * and preset loads must bind identity so create-layer does not wipe them as orphans.
 */
class SelectionWorldIdentityTest {

	@Test
	void orphanSelectionWithoutWorldIdentityIsClearedOnBind() {
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager(() -> null);
		// Seed without client world (bindToCurrentClientWorldIfPresent no-ops).
		manager.seedBlocksIgnoringWorldBindForTest(List.of(new BlockPos(1, 64, 1), new BlockPos(2, 64, 2)));
		assertEquals(2, manager.getSelectionCount());

		manager.bindSelectionWorldIdentityForTest("world-a");
		assertEquals(0, manager.getSelectionCount(), "orphan coordinates without identity must clear");
		assertTrue(manager.getLastMessage().contains("选区") || manager.getLastMessage().contains("世界"));
	}

	@Test
	void worldIdentityChangeClearsSelection() {
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager(() -> null);
		manager.bindSelectionWorldIdentityForTest("world-a");
		manager.seedBlocksIgnoringWorldBindForTest(List.of(new BlockPos(3, 64, 3)));
		assertEquals(1, manager.getSelectionCount());

		manager.bindSelectionWorldIdentityForTest("world-b");
		assertEquals(0, manager.getSelectionCount(), "cross-world reuse must clear orphan coordinates");
		assertTrue(manager.getLastMessage().contains("世界") || manager.getLastMessage().contains("维度"));
	}

	@Test
	void presetSelectionKeepsBlocksWhenIdentityAlreadyBound() {
		// R4-02: clear → bind → applyPreset must not look like an orphan on next ensure.
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager(() -> null);
		manager.clearSelection();
		manager.bindSelectionWorldIdentityForTest("world-a");
		manager.applyPresetSelection(List.of(new BlockPos(10, 64, 10), new BlockPos(11, 64, 10)));
		assertEquals(2, manager.getSelectionCount(), "preset blocks must remain after bind");

		manager.bindSelectionWorldIdentityForTest("world-a");
		assertEquals(2, manager.getSelectionCount(), "same identity must not clear preset");
	}

	@Test
	void compositeIdentityDistinguishesSameDimensionDifferentSessions() {
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager(() -> null);
		manager.bindSelectionWorldIdentityForTest(
			List.of("minecraft:overworld", "path:/saves/a", 1L, 100));
		manager.seedBlocksIgnoringWorldBindForTest(List.of(new BlockPos(0, 64, 0)));
		assertEquals(1, manager.getSelectionCount());

		manager.bindSelectionWorldIdentityForTest(
			List.of("minecraft:overworld", "path:/saves/b", 2L, 200));
		assertEquals(0, manager.getSelectionCount(),
			"same dimension different archive/session must clear selection (R4-01)");
	}
}
