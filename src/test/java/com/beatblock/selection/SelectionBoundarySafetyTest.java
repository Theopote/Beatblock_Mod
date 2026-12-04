package com.beatblock.selection;

import com.beatblock.test.WithBeatBlockContext;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class SelectionBoundarySafetyTest {

	@Test
	void floodFillEnforcesMaxBlocksAndMarksTruncated() {
		ConnectedCellLookup infiniteStone = pos -> 1;
		var req = ConnectedSelectionFloodFill.Request.unbounded(
			new BlockPos(0, 64, 0),
			false,
			false,
			250,
			64
		);
		var result = ConnectedSelectionFloodFill.collect(infiniteStone, req);
		assertEquals(250, result.blocks().size());
		assertTrue(result.truncated());
	}

	@Test
	void floodFillRespectsSpreadRadiusAndBounds() {
		ConnectedCellLookup flatPlane = pos -> pos.getY() == 64 ? 1 : 0;
		var req = new ConnectedSelectionFloodFill.Request(
			new BlockPos(0, 64, 0),
			new BlockPos(-3, 64, -3),
			new BlockPos(3, 64, 3),
			false,
			false,
			10_000,
			2,
			pos -> pos.getX() >= -2
		);
		var result = ConnectedSelectionFloodFill.collect(flatPlane, req);
		assertFalse(result.truncated());
		assertFalse(result.blocks().isEmpty());
		for (BlockPos p : result.blocks()) {
			assertEquals(64, p.getY());
			assertTrue(p.getX() >= -2 && p.getX() <= 2);
			assertTrue(SelectionReach.isWithinSpreadFromSeed(new BlockPos(0, 64, 0), p, 2));
		}
	}

	@Test
	void selectionManagerEnforcesConfiguredMaxBlocksOnLargeCommit() {
		BeatBlockSelectionManager manager = new BeatBlockSelectionManager();
		manager.setMaxBlocks(1024);
		manager.setMode(SelectionMode.LASSO);

		List<BlockPos> candidate = new ArrayList<>(1500);
		for (int i = 0; i < 1500; i++) {
			candidate.add(new BlockPos(i, 64, 0));
		}
		manager.commitLassoSelection(candidate, SelectionOperation.NEW);
		assertEquals(1024, manager.getSelectionCount());
	}
}
