package com.beatblock.selection;

import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R2-02: selection BlockPos sets must not survive without / across world identities.
 */
class SelectionWorldIdentityTest {

	@Test
	void orphanSelectionWithoutWorldIdentityIsClearedOnBind() {
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager(() -> null);
		manager.addBlocks(List.of(new BlockPos(1, 64, 1), new BlockPos(2, 64, 2)));
		assertEquals(2, manager.getSelectionCount());

		manager.bindSelectionWorldIdentityForTest("world-a");
		assertEquals(0, manager.getSelectionCount(), "orphan coordinates without identity must clear");
		assertTrue(manager.getLastMessage().contains("选区") || manager.getLastMessage().contains("世界"));
	}

	@Test
	void worldIdentityChangeClearsSelection() {
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager(() -> null);
		manager.bindSelectionWorldIdentityForTest("world-a");
		manager.addBlocks(List.of(new BlockPos(3, 64, 3)));
		assertEquals(1, manager.getSelectionCount());

		manager.bindSelectionWorldIdentityForTest("world-b");
		assertEquals(0, manager.getSelectionCount(), "cross-world reuse must clear orphan coordinates");
		assertTrue(manager.getLastMessage().contains("世界") || manager.getLastMessage().contains("维度"));
	}
}
