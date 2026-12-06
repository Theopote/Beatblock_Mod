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
		BarrierResult result = barrier.awaitAllStrict(Duration.ofSeconds(2));
		assertEquals(1, done.get());
		assertTrue(slow.isDone());
		assertTrue(result.canProceed());
		assertEquals(MutationOutcome.NO_OP, result.completed().outcome());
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
		BarrierResult result = barrier.awaitAllStrict(Duration.ofMillis(30));
		assertEquals(BarrierResult.WaitOutcome.TIMEOUT, result.waitOutcome());
		assertFalse(result.canProceed());
		assertEquals(1, barrier.pendingCount(), "incomplete futures must remain tracked after timeout");
		never.complete(null);
		assertTrue(barrier.awaitAllStrict(Duration.ofSeconds(1)).canProceed());
		assertEquals(0, barrier.pendingCount());
	}

	@Test
	void reclaimThenEmptyAwaitReportsFailedWhenFailuresRetained() {
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		CompletableFuture<Void> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("reclaim-boom"));
		barrier.track(failed);
		assertEquals(0, barrier.reclaimCompleted());
		BarrierResult result = barrier.awaitAllStrict(Duration.ZERO);
		assertEquals(0, result.pending());
		assertEquals(BarrierResult.WaitOutcome.FAILED, result.waitOutcome(),
			"empty await after reclaim must not claim OK when failures were retained (BB-083)");
		assertTrue(result.canProceed());
		assertFalse(result.waitSucceeded());
		assertTrue(result.completed().failed() > 0);
	}

	@Test
	void barrierPropagatesExecutionFailure() {
		CompletableFuture<Void> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("boom"));
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.track(failed);
		BarrierResult result = barrier.awaitAllStrict(Duration.ofSeconds(1));
		assertEquals(BarrierResult.WaitOutcome.FAILED, result.waitOutcome());
		// canProceed is pending==0 — failures do not block restore forever (BB-064).
		assertTrue(result.canProceed());
		assertFalse(result.waitSucceeded());
	}

	@Test
	void barrierExecutionFailureCannotReportApplied() {
		CompletableFuture<Void> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("boom"));
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.trackReceipt(CompletableFuture.completedFuture(
			MutationReceipt.fromCounts(2, 2, 0, 0, 0)));
		barrier.track(failed);
		BarrierResult result = barrier.awaitAllStrict(Duration.ofSeconds(1));
		assertEquals(BarrierResult.WaitOutcome.FAILED, result.waitOutcome());
		assertTrue(result.canProceed());
		assertFalse(result.waitSucceeded());
		assertFalse(result.waitSucceeded() && result.completed().isStrictSuccess());
	}

	@Test
	void cancelledSessionCannotPerformLateMutation() throws Exception {
		BeatBlockAuthoritativeWorldMutator.beginMutationSession();
		long captured = BeatBlockAuthoritativeWorldMutator.currentMutationSession();
		AtomicInteger writes = new AtomicInteger();
		java.util.concurrent.ExecutorService queue = java.util.concurrent.Executors.newSingleThreadExecutor();
		try {
			java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
			java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
			queue.execute(() -> {
				started.countDown();
				try {
					release.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			});
			assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));

			CompletableFuture<MutationReceipt> late = new CompletableFuture<>();
			queue.execute(() -> late.complete(
				BeatBlockAuthoritativeWorldMutator.runIfMutationSessionCurrent(
					captured,
					1,
					() -> {
						writes.incrementAndGet();
						return MutationReceipt.fromCounts(1, 1, 0, 0, 0);
					})));

			BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
			assertTrue(BeatBlockAuthoritativeWorldMutator.currentMutationSession() != captured);
			release.countDown();

			MutationReceipt receipt = late.get(2, java.util.concurrent.TimeUnit.SECONDS);
			assertEquals(MutationOutcome.CANCELLED, receipt.outcome());
			assertEquals(0, writes.get(), "late write must not run after cancel");
		} finally {
			queue.shutdownNow();
		}
	}

	@Test
	void barrierMergesTrackedMutationReceipts() {
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.trackReceipt(CompletableFuture.completedFuture(
			MutationReceipt.fromCounts(2, 2, 0, 0, 0)));
		barrier.trackReceipt(CompletableFuture.completedFuture(
			MutationReceipt.fromCounts(3, 1, 0, 1, 1)));
		BarrierResult result = barrier.awaitAllStrict(Duration.ofSeconds(1));
		MutationReceipt merged = result.completed();
		assertTrue(result.canProceed());
		assertEquals(5, merged.requested());
		assertEquals(3, merged.applied());
		assertEquals(1, merged.deferred());
		assertEquals(1, merged.failed());
		assertEquals(MutationOutcome.PARTIAL, merged.outcome());
		assertEquals(0, barrier.pendingCount());
	}

	@Test
	void barrierTimeoutWithCompletedSuccessIsNotStrictSuccess() {
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		barrier.trackReceipt(CompletableFuture.completedFuture(
			MutationReceipt.fromCounts(4, 4, 0, 0, 0)));
		CompletableFuture<MutationReceipt> never = new CompletableFuture<>();
		barrier.trackReceipt(never);
		BarrierResult timedOut = barrier.awaitAllStrict(Duration.ofMillis(30));
		assertEquals(4, timedOut.completed().applied(), "completed successes must survive timeout");
		assertEquals(BarrierResult.WaitOutcome.TIMEOUT, timedOut.waitOutcome());
		assertFalse(timedOut.canProceed(), "TIMEOUT must not authorize restore");
		assertEquals(1, barrier.pendingCount());
		never.complete(MutationReceipt.fromCounts(1, 1, 0, 0, 0));
		BarrierResult done = barrier.awaitAllStrict(Duration.ofSeconds(1));
		assertEquals(5, done.completed().applied());
		assertTrue(done.canProceed());
		assertEquals(0, barrier.pendingCount());
	}

	@Test
	void barrierRetainsSuccessfulCountsAfterTimeout() {
		barrierTimeoutWithCompletedSuccessIsNotStrictSuccess();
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
