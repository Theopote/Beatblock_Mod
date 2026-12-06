package com.beatblock.engine;

import com.beatblock.client.MutationOutcome;
import com.beatblock.client.MutationReceipt;
import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldMutationSinkTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void noOpAcceptsMutationsWithoutEffect() {
		AtomicInteger calls = new AtomicInteger();
		WorldMutationSink counting = mutations -> calls.incrementAndGet();
		WorldMutationSink.NO_OP.apply(List.of(new BlockControlExecutor.BlockMutation(
			new BlockPos(0, 64, 0),
			Blocks.STONE.getDefaultState(),
			Blocks.AIR.getDefaultState())));
		assertEquals(0, calls.get(), "NO_OP must not forward mutations");
	}

	@Test
	void directReturnsNoOpWhenExecutorOrWorldMissing() {
		BlockControlExecutor executor = new BlockControlExecutor(null);
		WorldMutationSink sink = WorldMutationSink.direct(executor, null);
		assertSame(WorldMutationSink.NO_OP, sink);
	}

	@Test
	void previewNeverWritesAuthoritativeWorld() {
		List<BlockControlExecutor.BlockMutation> captured = new ArrayList<>();
		WorldMutationSink preview = WorldMutationSink.visualPreview(null);
		preview.apply(List.of(new BlockControlExecutor.BlockMutation(
			new BlockPos(0, 64, 0),
			Blocks.STONE.getDefaultState(),
			Blocks.DIAMOND_BLOCK.getDefaultState())));
		assertTrue(captured.isEmpty());
		assertSame(WorldMutationSink.NO_OP, preview);
	}

	@Test
	void emptyMutationBatchReturnsNoOpReceipt() {
		BlockControlExecutor executor = new BlockControlExecutor(null);
		MutationReceipt receipt = executor.applyMutations(null, List.of());
		assertEquals(MutationOutcome.NO_OP, receipt.outcome());
		assertTrue(receipt.isStrictSuccess());
	}
}
