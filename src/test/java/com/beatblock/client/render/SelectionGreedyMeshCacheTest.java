package com.beatblock.client.render;

import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SelectionGreedyMeshCacheTest {

	@BeforeEach
	void setUp() {
		SelectionGreedyMeshCache.invalidate();
	}

	@AfterEach
	void tearDown() {
		SelectionGreedyMeshCache.invalidate();
	}

	@Test
	void solid2x2x2CubeMerges48VoxelFacesIntoExactlySixQuads() {
		Set<BlockPos> cube = new HashSet<>();
		for (int x = 0; x < 2; x++) {
			for (int y = 0; y < 2; y++) {
				for (int z = 0; z < 2; z++) {
					cube.add(new BlockPos(x, y, z));
				}
			}
		}

		List<SelectionGreedyMeshCache.MergedQuad> quads = SelectionGreedyMeshCache.getOrBuild(cube);
		assertEquals(6, quads.size());
		assertEquals(1, SelectionGreedyMeshCache.cacheMisses());
		assertEquals(0, SelectionGreedyMeshCache.cacheHits());

		// Second call with identical selection hits cache with zero recomputation
		List<SelectionGreedyMeshCache.MergedQuad> cached = SelectionGreedyMeshCache.getOrBuild(Set.copyOf(cube));
		assertSame(quads, cached);
		assertEquals(1, SelectionGreedyMeshCache.cacheHits());

		// Mutating selection invalidates cache and rebuilds
		cube.add(new BlockPos(2, 0, 0));
		List<SelectionGreedyMeshCache.MergedQuad> rebuilt = SelectionGreedyMeshCache.getOrBuild(cube);
		assertNotSame(quads, rebuilt);
		assertEquals(2, SelectionGreedyMeshCache.cacheMisses());
		assertTrue(rebuilt.size() > 6);
	}

	@Test
	void sparseDistantBlocksFallBackSafelyWithoutGiantSliceAllocation() {
		Set<BlockPos> sparse = Set.of(
			new BlockPos(0, 64, 0),
			new BlockPos(5000, 64, 5000)
		);
		List<SelectionGreedyMeshCache.MergedQuad> quads = SelectionGreedyMeshCache.getOrBuild(sparse);
		// 2 isolated blocks x 6 exposed faces each = 12 quads
		assertEquals(12, quads.size());
	}

	@Test
	void emptyOrNullSelectionReturnsEmptyList() {
		assertTrue(SelectionGreedyMeshCache.getOrBuild(null).isEmpty());
		assertTrue(SelectionGreedyMeshCache.getOrBuild(Set.of()).isEmpty());
	}
}
