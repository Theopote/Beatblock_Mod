package com.beatblock.engine;

import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockControlExecutorTest {

	private BlockControlExecutor executor;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		StageObjectSystem stageObjectSystem = new StageObjectSystem();
		executor = new BlockControlExecutor(stageObjectSystem);
		stageObjectSystem.register(StageObjectSystem.fromBlocks(
			"stage-a", "Stage", List.of(new BlockPos(2, 64, 2))));
	}

	@Test
	void planReportsInvalidInputWhenWorldOrEventMissing() {
		assertEquals(BlockControlExecutor.ControlSkipReason.INVALID_INPUT,
			executor.plan(null, (TimelineAnimationEvent) null).skipReason());

		var event = new TimelineAnimationEvent(
			"ev", 0, 1, "clear", "stage-a", 1f,
			Map.of("actionMode", TimelineAnimationActionMode.CLEAR.name()));
		assertEquals(BlockControlExecutor.ControlSkipReason.INVALID_INPUT,
			executor.plan(null, event).skipReason());
	}

	@Test
	void controlPlanSeparatesLoadedAndPendingMutations() {
		BlockControlExecutor.BlockMutation loaded = new BlockControlExecutor.BlockMutation(
			new BlockPos(1, 64, 1), Blocks.STONE.getDefaultState(), Blocks.AIR.getDefaultState());
		BlockControlExecutor.BlockMutation pending = new BlockControlExecutor.BlockMutation(
			new BlockPos(2, 64, 2), Blocks.AIR.getDefaultState(), Blocks.AIR.getDefaultState());
		List<BlockControlExecutor.BlockMutation> pendingInput = new ArrayList<>(List.of(pending));

		var plan = new BlockControlExecutor.ControlPlan(
			TimelineAnimationActionMode.CLEAR, "stage-a", List.of(loaded), pendingInput,
			BlockControlExecutor.ControlSkipReason.NONE, 2, 1);
		pendingInput.clear();

		assertEquals(List.of(loaded), plan.mutations());
		assertEquals(List.of(pending), plan.pendingMutations());
		assertEquals(List.of(loaded, pending), plan.allMutations());
		assertTrue(plan.hasMutations());
	}

	@Test
	void blockMutationCopiesMutablePosition() {
		BlockPos.Mutable pos = new BlockPos.Mutable(1, 64, 1);
		var mutation = new BlockControlExecutor.BlockMutation(
			pos, Blocks.STONE.getDefaultState(), Blocks.AIR.getDefaultState());
		pos.setX(8);
		pos.setY(70);
		pos.setZ(9);

		assertEquals(new BlockPos(1, 64, 1), mutation.pos());
	}

	@Test
	void controlPlanWithOnlyPendingMutationsIsNotEmpty() {
		BlockControlExecutor.BlockMutation pending = new BlockControlExecutor.BlockMutation(
			new BlockPos(2, 64, 2), Blocks.AIR.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState());
		var plan = new BlockControlExecutor.ControlPlan(
			TimelineAnimationActionMode.PLACE, "stage-a", List.of(), List.of(pending),
			BlockControlExecutor.ControlSkipReason.NO_CHUNK_LOADED, 1, 0);

		assertTrue(plan.mutations().isEmpty());
		assertTrue(plan.hasMutations());
		assertEquals(List.of(pending), plan.allMutations());
	}

	@Test
	void applyMutationsIgnoresNullWorld() {
		var receipt = executor.applyMutations(null, List.of(
			new BlockControlExecutor.BlockMutation(
				new BlockPos(0, 64, 0),
				net.minecraft.block.Blocks.STONE.getDefaultState(),
				net.minecraft.block.Blocks.AIR.getDefaultState())));
		assertEquals(com.beatblock.client.MutationOutcome.NO_OP, receipt.outcome());
	}
}
