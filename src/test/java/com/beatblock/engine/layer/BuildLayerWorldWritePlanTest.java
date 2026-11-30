package com.beatblock.engine.layer;

import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildLayerWorldWritePlanTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	private static final RegistryKey<World> DIMENSION = RegistryKey.of(
		RegistryKeys.WORLD, Identifier.of("minecraft", "overworld"));

	@Test
	void emptyPlanHasNothingToConfirm() {
		BuildLayerWorldWritePlan plan = BuildLayerWorldWritePlan.create(
			DIMENSION, List.of(), 0, -64, 319, pos -> true);

		assertTrue(plan.isEmpty());
		assertFalse(plan.canConfirm());
		assertEquals(0, plan.blockCount());
		assertNull(plan.minimum());
	}

	@Test
	void planDeduplicatesBlocksAndReportsScope() {
		BlockPos first = new BlockPos(2, 64, 3);
		BlockPos second = new BlockPos(19, 70, 35);
		BuildLayerWorldWritePlan plan = BuildLayerWorldWritePlan.create(
			DIMENSION, List.of(first, first.toImmutable(), second), 2, -64, 319, pos -> true);

		assertTrue(plan.canConfirm());
		assertEquals(2, plan.blockCount());
		assertEquals(2, plan.chunkCount());
		assertEquals(2, plan.layerCount());
		assertEquals(new BlockPos(2, 64, 3), plan.minimum());
		assertEquals(second, plan.maximum());
		assertThrows(UnsupportedOperationException.class, () -> plan.positions().clear());
	}

	@Test
	void planRejectsCoordinatesOutsideHeightOrAllowedRegion() {
		BuildLayerWorldWritePlan height = BuildLayerWorldWritePlan.create(
			DIMENSION, List.of(new BlockPos(0, 320, 0)), 1, -64, 319, pos -> true);
		BuildLayerWorldWritePlan region = BuildLayerWorldWritePlan.create(
			DIMENSION, List.of(new BlockPos(0, 64, 0)), 1, -64, 319, pos -> false);

		assertEquals(BuildLayerWorldWritePlan.Rejection.OUTSIDE_ALLOWED_REGION, height.rejection());
		assertEquals(BuildLayerWorldWritePlan.Rejection.OUTSIDE_ALLOWED_REGION, region.rejection());
		assertFalse(height.canConfirm());
		assertFalse(region.canConfirm());
	}

	@Test
	void planRejectsMoreThanMaximumBlocks() {
		List<BlockPos> positions = IntStream.range(0, BuildLayerWorldWritePlan.MAX_BLOCKS + 1)
			.mapToObj(x -> new BlockPos(x, 64, 0))
			.toList();

		BuildLayerWorldWritePlan plan = BuildLayerWorldWritePlan.create(
			DIMENSION, positions, 1, -64, 319, pos -> true);

		assertEquals(BuildLayerWorldWritePlan.Rejection.TOO_MANY_BLOCKS, plan.rejection());
		assertFalse(plan.canConfirm());
	}

	@Test
	void planRejectsMoreThanMaximumChunks() {
		List<BlockPos> positions = IntStream.range(0, BuildLayerWorldWritePlan.MAX_CHUNKS + 1)
			.mapToObj(chunk -> new BlockPos(chunk * 16, 64, 0))
			.toList();

		BuildLayerWorldWritePlan plan = BuildLayerWorldWritePlan.create(
			DIMENSION, positions, 1, -64, 319, pos -> true);

		assertEquals(BuildLayerWorldWritePlan.Rejection.TOO_MANY_CHUNKS, plan.rejection());
		assertFalse(plan.canConfirm());
	}

	@Test
	void sameScopeIgnoresOrderButRequiresSameDimension() {
		BlockPos first = new BlockPos(0, 64, 0);
		BlockPos second = new BlockPos(1, 64, 0);
		BuildLayerWorldWritePlan original = BuildLayerWorldWritePlan.create(
			DIMENSION, List.of(first, second), 1, -64, 319, pos -> true);
		BuildLayerWorldWritePlan reordered = BuildLayerWorldWritePlan.create(
			DIMENSION, List.of(second, first), 1, -64, 319, pos -> true);
		BuildLayerWorldWritePlan otherDimension = BuildLayerWorldWritePlan.create(
			RegistryKey.of(RegistryKeys.WORLD, Identifier.of("minecraft", "the_nether")),
			List.of(first, second), 1, 0, 255, pos -> true);

		assertTrue(original.sameScope(reordered));
		assertFalse(original.sameScope(otherDimension));
	}
}
