package com.beatblock.client;

import com.beatblock.engine.BlockControlExecutor;
import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerMutationBarrierTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void awaitAllWaitsForTrackedFutures() {
		AtomicInteger done = new AtomicInteger();
		CompletableFuture<Void> slow = CompletableFuture.runAsync(() -> {
			try {
				Thread.sleep(50);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			done.incrementAndGet();
		});
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.track(slow);
		MutationReceipt receipt = barrier.awaitAllStrict(Duration.ofSeconds(2));
		assertEquals(1, done.get());
		assertTrue(slow.isDone());
		assertEquals(MutationOutcome.APPLIED, receipt.outcome());
		assertEquals(0, barrier.pendingCount());
	}

	@Test
	void awaitFutureNoopsWhenAlreadyDone() {
		CompletableFuture<Void> done = CompletableFuture.completedFuture(null);
		long start = System.nanoTime();
		BeatBlockAuthoritativeWorldMutator.awaitFuture(done, Duration.ofSeconds(1), "test");
		assertTrue((System.nanoTime() - start) < 500_000_000L);
	}

	@Test
	void barrierTimeoutRetainsPendingTask() {
		CompletableFuture<Void> never = new CompletableFuture<>();
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.track(never);
		MutationReceipt receipt = barrier.awaitAllStrict(Duration.ofMillis(30));
		assertEquals(MutationOutcome.FAILED, receipt.outcome());
		assertEquals(1, barrier.pendingCount(), "incomplete futures must remain tracked after timeout");
		never.complete(null);
		assertEquals(MutationOutcome.APPLIED, barrier.awaitAllStrict(Duration.ofSeconds(1)).outcome());
		assertEquals(0, barrier.pendingCount());
	}

	@Test
	void barrierPropagatesExecutionFailure() {
		CompletableFuture<Void> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("boom"));
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.track(failed);
		MutationReceipt receipt = barrier.awaitAllStrict(Duration.ofSeconds(1));
		assertEquals(MutationOutcome.FAILED, receipt.outcome());
	}

	@Test
	void cancelledSessionCannotPerformLateMutation() {
		BeatBlockAuthoritativeWorldMutator.beginMutationSession();
		long captured = BeatBlockAuthoritativeWorldMutator.currentMutationSession();
		BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
		assertTrue(BeatBlockAuthoritativeWorldMutator.currentMutationSession() != captured);

		BlockControlExecutor executor = new BlockControlExecutor(null);
		MutationReceipt receipt = BeatBlockAuthoritativeWorldMutator.applyAuthoritativeAsync(
			executor,
			null,
			List.of(new BlockControlExecutor.BlockMutation(
				new BlockPos(0, 64, 0),
				Blocks.STONE.getDefaultState(),
				Blocks.AIR.getDefaultState()))
		).join();
		assertEquals(MutationOutcome.UNSUPPORTED, receipt.outcome());
	}

	@Test
	void unavailableAuthoritativeWorldReturnsUnsupported() {
		BlockControlExecutor executor = new BlockControlExecutor(null);
		MutationReceipt receipt = BeatBlockAuthoritativeWorldMutator.applyAuthoritativeAsync(
			executor,
			null,
			List.of(new BlockControlExecutor.BlockMutation(
				new BlockPos(1, 64, 1),
				Blocks.STONE.getDefaultState(),
				Blocks.DIAMOND_BLOCK.getDefaultState()))
		).join();
		assertEquals(MutationOutcome.UNSUPPORTED, receipt.outcome());
		assertFalse(receipt.isStrictSuccess());
	}

	@Test
	void emptyMutationBatchReturnsNoOp() {
		BlockControlExecutor executor = new BlockControlExecutor(null);
		MutationReceipt receipt = BeatBlockAuthoritativeWorldMutator.applyAuthoritativeAsync(
			executor, null, List.of()).join();
		assertEquals(MutationOutcome.NO_OP, receipt.outcome());
		assertTrue(receipt.isStrictSuccess());
	}
}
