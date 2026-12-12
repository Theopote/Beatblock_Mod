package com.beatblock.client;

import com.beatblock.engine.BlockControlExecutor;
import com.beatblock.engine.WorldMutationSink;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.RegistryKey;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.NbtReadView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 解析 BUILD / PLACE / CLEAR 这类需要真正持久化的世界 mutation 应该写到哪个 World、在哪个线程写。
 * <p>
 * <b>单人模式</b>（本地集成服务端存在）：解析为对应维度的 {@link ServerWorld}，
 * 通过 {@link MinecraftServer#execute(Runnable)} 调度到服务端线程执行。
 * <p>
 * 导出路径应使用 {@link #awaitingSinkFor} / {@link #applyAuthoritativeAndAwait}，
 * 在截图前等待服务端 mutation 完成，避免 frame N 捕获到 frame N-1 的世界状态。
 */
public final class BeatBlockAuthoritativeWorldMutator {

	private static final Logger LOGGER = LoggerFactory.getLogger(BeatBlockAuthoritativeWorldMutator.class);
	private static volatile boolean warnedNoIntegratedServer = false;
	/** 导出帧默认等待权威写入的上限。 */
	public static final Duration DEFAULT_AWAIT_TIMEOUT = Duration.ofSeconds(5);
	/** Bumped to invalidate late server-thread writes after cancel / session switch. */
	private static final AtomicLong MUTATION_SESSION = new AtomicLong(1L);
	@FunctionalInterface
	public interface ReceiptConsumer {
		void accept(MutationReceipt receipt, long mutationSession);
	}

	private static final AtomicReference<ReceiptConsumer> RECEIPT_CONSUMER =
		new AtomicReference<>((receipt, session) -> {});
	private static final AtomicReference<@org.jspecify.annotations.Nullable ServerMutationBarrier> ACTIVE_BARRIER =
		new AtomicReference<>(null);

	private BeatBlockAuthoritativeWorldMutator() {}

	public static long currentMutationSession() {
		return MUTATION_SESSION.get();
	}

	/** Start a new mutation session; previously enqueued tasks become cancelled. */
	public static long beginMutationSession() {
		return MUTATION_SESSION.incrementAndGet();
	}

	/** Invalidate the current session so late tasks skip authoritative writes. */
	public static long cancelMutationSession() {
		return MUTATION_SESSION.incrementAndGet();
	}

	/** Install playback-scoped receipt collector (driver owns the accumulator). */
	public static void installReceiptConsumer(@org.jspecify.annotations.Nullable ReceiptConsumer consumer) {
		RECEIPT_CONSUMER.set(consumer != null ? consumer : (receipt, session) -> {});
	}

	/** Install barrier used to wait for in-flight soft mutations before restore. */
	public static void installMutationBarrier(@org.jspecify.annotations.Nullable ServerMutationBarrier barrier) {
		ACTIVE_BARRIER.set(barrier);
	}

	static void publishReceipt(@org.jspecify.annotations.Nullable MutationReceipt receipt) {
		publishReceipt(receipt, currentMutationSession());
	}

	static void publishReceipt(@org.jspecify.annotations.Nullable MutationReceipt receipt, long mutationSession) {
		if (receipt == null) return;
		RECEIPT_CONSUMER.get().accept(receipt, mutationSession);
	}

	/** Track receipt future on the active barrier (identity-deduped inside barrier). */
	private static void trackOntoBarrier(CompletableFuture<MutationReceipt> future) {
		ServerMutationBarrier barrier = ACTIVE_BARRIER.get();
		if (barrier != null && future != null) {
			barrier.trackReceipt(future);
		}
	}

	private static void trackWaitOnlyOntoBarrier(CompletableFuture<?> future) {
		ServerMutationBarrier barrier = ACTIVE_BARRIER.get();
		if (barrier != null && future != null) {
			barrier.track(future);
		}
	}

	/**
	 * 构造一个绑定到「当前权威世界」的 {@link WorldMutationSink}（异步 enqueue，不阻塞）。
	 * Soft path: records receipts when futures complete; does not throw.
	 */
	public static WorldMutationSink sinkFor(BlockControlExecutor executor, World referenceWorld) {
		if (executor == null || referenceWorld == null) return WorldMutationSink.NO_OP;
		return mutations -> {
			CompletableFuture<MutationReceipt> future =
				applyAuthoritativeAsync(executor, referenceWorld, mutations);
			recordSoft(future);
		};
	}

	/**
	 * 导出专用 sink：每次 apply 后阻塞等待服务端线程完成写入。
	 */
	public static WorldMutationSink awaitingSinkFor(BlockControlExecutor executor, World referenceWorld) {
		return awaitingSinkFor(executor, referenceWorld, DEFAULT_AWAIT_TIMEOUT);
	}

	public static WorldMutationSink awaitingSinkFor(
		BlockControlExecutor executor,
		World referenceWorld,
		Duration timeout
	) {
		if (executor == null || referenceWorld == null) return WorldMutationSink.NO_OP;
		Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
		return mutations -> requireStrict(
			applyAuthoritativeAndAwait(executor, referenceWorld, mutations, effective));
	}

		public static WorldMutationSink journaledSinkFor(
			TimelineWorldMutationJournal journal,
			BlockControlExecutor executor,
			World referenceWorld
		) {
			if (journal == null || executor == null || referenceWorld == null) return WorldMutationSink.NO_OP;
			return mutations -> {
				CompletableFuture<MutationReceipt> future =
					applyJournaledAsync(journal, executor, referenceWorld, mutations);
				recordSoft(future);
			};
		}

	public static WorldMutationSink awaitingJournaledSinkFor(
		TimelineWorldMutationJournal journal,
		BlockControlExecutor executor,
		World referenceWorld
	) {
		return awaitingJournaledSinkFor(journal, executor, referenceWorld, DEFAULT_AWAIT_TIMEOUT);
	}

	public static WorldMutationSink awaitingJournaledSinkFor(
		TimelineWorldMutationJournal journal,
		BlockControlExecutor executor,
		World referenceWorld,
		Duration timeout
	) {
		if (journal == null || executor == null || referenceWorld == null) return WorldMutationSink.NO_OP;
		Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
		return mutations -> requireStrict(awaitReceiptStrict(
			applyJournaledAsync(journal, executor, referenceWorld, mutations),
			effective,
			"journaled-world-mutation"
		));
	}

	private static void recordSoft(CompletableFuture<MutationReceipt> future) {
		if (future == null) return;
		long sessionAtSubmit = currentMutationSession();
		future.whenComplete((receipt, error) -> {
			if (error != null) {
				publishReceipt(MutationReceipt.fromCounts(1, 0, 0, 0, 1), sessionAtSubmit);
			} else {
				publishReceipt(receipt, sessionAtSubmit);
			}
		});
	}

	private static void requireStrict(MutationReceipt receipt) {
		publishReceipt(receipt, currentMutationSession());
		if (receipt != null && !receipt.isStrictSuccess()) {
			throw new StrictMutationFailedException(receipt);
		}
	}

	public static CompletableFuture<MutationReceipt> applyJournaledAsync(
		TimelineWorldMutationJournal journal,
		BlockControlExecutor executor,
		World referenceWorld,
		List<BlockControlExecutor.BlockMutation> mutations
	) {
		if (journal == null || executor == null || mutations == null || mutations.isEmpty()) {
			return CompletableFuture.completedFuture(MutationReceipt.noOp());
		}
		int requested = mutations.size();
		ServerWorld serverWorld = resolveServerWorld(referenceWorld);
		if (serverWorld == null) {
			CompletableFuture<MutationReceipt> unsupported =
				CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
			trackOntoBarrier(unsupported);
			return unsupported;
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			CompletableFuture<MutationReceipt> unsupported =
				CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
			trackOntoBarrier(unsupported);
			return unsupported;
		}
		long session = currentMutationSession();
		if (server.isOnThread()) {
			CompletableFuture<MutationReceipt> done = CompletableFuture.completedFuture(
				runJournaledIfSessionCurrent(journal, serverWorld, mutations, session, requested));
			trackOntoBarrier(done);
			return done;
		}
		CompletableFuture<MutationReceipt> future = new CompletableFuture<>();
		trackOntoBarrier(future);
		server.execute(() -> {
			try {
				future.complete(runJournaledIfSessionCurrent(journal, serverWorld, mutations, session, requested));
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		return future;
	}

	private static MutationReceipt runJournaledIfSessionCurrent(
		TimelineWorldMutationJournal journal,
		ServerWorld serverWorld,
		List<BlockControlExecutor.BlockMutation> mutations,
		long session,
		int requested
	) {
		return runIfMutationSessionCurrent(session, requested, () -> {
			if (!journal.acceptsWorldSession(BeatBlockClientDriver.currentWorldSessionId())) {
				return MutationReceipt.cancelled(requested);
			}
			return journal.applyWithReceipt(worldAccess(serverWorld), mutations);
		});
	}

	/**
	 * Session gate used by production write paths and deterministic cancel tests.
	 * Captured {@code session} must still match {@link #currentMutationSession()}.
	 */
	static MutationReceipt runIfMutationSessionCurrent(
		long session,
		int requested,
		Supplier<MutationReceipt> action
	) {
		if (session != currentMutationSession()) {
			return MutationReceipt.cancelled(requested);
		}
		return action != null ? action.get() : MutationReceipt.cancelled(requested);
	}

	public static CompletableFuture<Void> retryJournaledAsync(
		TimelineWorldMutationJournal journal,
		World referenceWorld
	) {
		if (journal == null || referenceWorld == null || !journal.needsRetry()) {
			return CompletableFuture.completedFuture(null);
		}
		long expectedWorldSession = BeatBlockClientDriver.currentWorldSessionId();
		if (!journal.acceptsWorld(BeatBlockClientDriver.currentWorldArchiveId(), expectedWorldSession)) {
			return CompletableFuture.completedFuture(null);
		}
		ServerWorld serverWorld = resolveServerWorld(referenceWorld);
		if (serverWorld == null) {
			return CompletableFuture.completedFuture(null);
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			return CompletableFuture.completedFuture(null);
		}
		long mutationSession = currentMutationSession();
		long worldSession = journal.worldSessionId();
		Runnable task = () -> {
			if (mutationSession != currentMutationSession()) {
				return;
			}
			if (worldSession != 0L && !journal.isBoundTo(worldSession)) {
				return;
			}
			if (!journal.acceptsWorld(
				BeatBlockClientDriver.currentWorldArchiveId(),
				BeatBlockClientDriver.currentWorldSessionId())) {
				return;
			}
			journal.retry(worldAccess(serverWorld));
		};
		if (server.isOnThread()) {
			task.run();
			CompletableFuture<Void> done = CompletableFuture.completedFuture(null);
			trackWaitOnlyOntoBarrier(done);
			return done;
		}
		CompletableFuture<Void> future = new CompletableFuture<>();
		trackWaitOnlyOntoBarrier(future);
		server.execute(() -> {
			try {
				task.run();
				future.complete(null);
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		return future;
	}

	public static CompletableFuture<Void> restoreJournalPositionsAsync(
		TimelineWorldMutationJournal journal,
		World referenceWorld,
		Collection<BlockPos> positions
	) {
		if (journal == null || referenceWorld == null || positions == null || positions.isEmpty()) {
			return CompletableFuture.completedFuture(null);
		}
		long expectedWorldSession = BeatBlockClientDriver.currentWorldSessionId();
		if (!journal.acceptsWorld(BeatBlockClientDriver.currentWorldArchiveId(), expectedWorldSession)) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("journal session/archive mismatch"));
		}
		ServerWorld serverWorld = resolveServerWorld(referenceWorld);
		if (serverWorld == null) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("no authoritative server world"));
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("no minecraft server"));
		}
		long journalWorldSession = journal.worldSessionId();
		Runnable task = () -> {
			if (!journal.acceptsWorld(
				BeatBlockClientDriver.currentWorldArchiveId(),
				BeatBlockClientDriver.currentWorldSessionId())) {
				throw new MutationRestoreSkippedException("session changed before restore positions");
			}
			if (journalWorldSession != 0L && !journal.isBoundTo(journalWorldSession)) {
				throw new MutationRestoreSkippedException("journal rebound before restore positions");
			}
			TimelineWorldMutationJournal.WorldAccess access = worldAccess(serverWorld);
			journal.restorePositions(access, positions);
			if (journal.hasLoadedRestores(access)) {
				throw new IllegalStateException("Failed to restore tracked block entities");
			}
		};
		if (server.isOnThread()) {
			try {
				task.run();
				return CompletableFuture.completedFuture(null);
			} catch (Throwable t) {
				return CompletableFuture.failedFuture(t);
			}
		}
		CompletableFuture<Void> future = new CompletableFuture<>();
		server.execute(() -> {
			try {
				task.run();
				future.complete(null);
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		return future;
	}

	public static CompletableFuture<Void> restoreSnapshotsAsync(
		World referenceWorld,
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots
	) {
		return restoreSnapshotsAsync(referenceWorld, snapshots, 0L);
	}

	/**
	 * @param expectedWorldSession when non-zero, skip restore if the current world session differs
	 */
	public static CompletableFuture<Void> restoreSnapshotsAsync(
		World referenceWorld,
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots,
		long expectedWorldSession
	) {
		if (snapshots == null || snapshots.isEmpty()) {
			return CompletableFuture.completedFuture(null);
		}
		if (referenceWorld == null) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("no reference world for snapshot restore"));
		}
		if (expectedWorldSession != 0L
			&& expectedWorldSession != BeatBlockClientDriver.currentWorldSessionId()) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("snapshot restore session mismatch"));
		}
		ServerWorld serverWorld = resolveServerWorld(referenceWorld);
		if (serverWorld == null) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("no authoritative server world for snapshots"));
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("no minecraft server for snapshots"));
		}
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> requested =
			new LinkedHashMap<>(snapshots);
		long capturedWorldSession = expectedWorldSession != 0L
			? expectedWorldSession
			: BeatBlockClientDriver.currentWorldSessionId();
		Runnable task = () -> {
			if (capturedWorldSession != 0L
				&& capturedWorldSession != BeatBlockClientDriver.currentWorldSessionId()) {
				throw new MutationRestoreSkippedException("session changed before snapshot restore");
			}
			for (var entry : requested.entrySet()) {
				BlockPos pos = entry.getKey();
				if (serverWorld.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4) == null) {
					throw new IllegalStateException("Chunk unloaded before restoring block snapshot at " + pos);
				}
				if (!restoreSnapshot(serverWorld, entry.getKey(), entry.getValue())) {
					throw new IllegalStateException("Failed to restore block snapshot at " + entry.getKey());
				}
			}
		};
		if (server.isOnThread()) {
			try {
				task.run();
				return CompletableFuture.completedFuture(null);
			} catch (Throwable t) {
				return CompletableFuture.failedFuture(t);
			}
		}
		CompletableFuture<Void> future = new CompletableFuture<>();
		server.execute(() -> {
			try {
				task.run();
				future.complete(null);
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		return future;
	}

	public static CompletableFuture<Void> restoreJournalAsync(TimelineWorldMutationJournal journal) {
		if (journal == null || journal.isEmpty()) {
			return CompletableFuture.completedFuture(null);
		}
		long expectedWorldSession = BeatBlockClientDriver.currentWorldSessionId();
		if (!journal.acceptsWorld(BeatBlockClientDriver.currentWorldArchiveId(), expectedWorldSession)) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("journal restore session/archive mismatch"));
		}
		MinecraftClient mc = MinecraftClient.getInstance();
		MinecraftServer server = mc != null ? mc.getServer() : null;
		if (server == null) {
			return CompletableFuture.failedFuture(
				new MutationRestoreSkippedException("no minecraft server for journal restore"));
		}
		long journalWorldSession = journal.worldSessionId();
		Runnable task = () -> {
			if (!journal.acceptsWorld(
				BeatBlockClientDriver.currentWorldArchiveId(),
				BeatBlockClientDriver.currentWorldSessionId())) {
				throw new MutationRestoreSkippedException("session changed before journal restore");
			}
			if (journalWorldSession != 0L && !journal.isBoundTo(journalWorldSession)) {
				throw new MutationRestoreSkippedException("journal rebound before restore");
			}
			journal.beginRestore();
			for (var dimension : journal.dimensions()) {
				ServerWorld world = server.getWorld(dimension);
				if (world != null) {
					TimelineWorldMutationJournal.WorldAccess access = worldAccess(world);
					journal.restoreLoaded(access);
					if (journal.hasLoadedRestores(access)) {
						throw new IllegalStateException("Failed to restore journaled world state in " + dimension);
					}
				}
			}
		};
		if (server.isOnThread()) {
			try {
				task.run();
				return CompletableFuture.completedFuture(null);
			} catch (Throwable t) {
				return CompletableFuture.failedFuture(t);
			}
		}
		CompletableFuture<Void> future = new CompletableFuture<>();
		server.execute(() -> {
			try {
				task.run();
				future.complete(null);
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		return future;
	}

	public static boolean restoreJournalAndAwait(
		TimelineWorldMutationJournal journal,
		Duration timeout
	) {
		try {
			awaitFutureOrThrow(
				restoreJournalAsync(journal),
				timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT,
				"journaled-world-restore"
			);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		} catch (TimeoutException | ExecutionException ex) {
			return false;
		}
		return journal == null || journal.isEmpty();
	}

	private static TimelineWorldMutationJournal.WorldAccess worldAccess(ServerWorld world) {
		return new TimelineWorldMutationJournal.WorldAccess() {
			@Override
			public RegistryKey<World> dimension() {
				return world.getRegistryKey();
			}

			@Override
			public boolean isChunkLoaded(BlockPos pos) {
				return world.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4) != null;
			}

			@Override
			public BlockState getBlockState(BlockPos pos) {
				return world.getBlockState(pos);
			}

			@Override
			public @org.jspecify.annotations.Nullable NbtCompound captureBlockEntityNbt(BlockPos pos) {
				BlockEntity blockEntity = world.getBlockEntity(pos);
				return blockEntity != null ? blockEntity.createNbt(world.getRegistryManager()) : null;
			}

			@Override
			public boolean writeBlockState(BlockPos pos, BlockState state) {
				return world.setBlockState(pos, state, 3);
			}

			@Override
			public boolean restoreBlockEntityNbt(BlockPos pos, NbtCompound nbt) {
				return BeatBlockAuthoritativeWorldMutator.restoreBlockEntityNbt(world, pos, nbt);
			}
		};
	}

	private static boolean restoreSnapshot(
		ServerWorld world,
		BlockPos pos,
		TimelineWorldMutationJournal.OriginalState snapshot
	) {
		if (world.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4) == null) return true;
		if (!world.getBlockState(pos).equals(snapshot.state()) && !world.setBlockState(pos, snapshot.state(), 3)) {
			return false;
		}
		return snapshot.blockEntityNbt() == null || restoreBlockEntityNbt(world, pos, snapshot.blockEntityNbt());
	}

	private static boolean restoreBlockEntityNbt(ServerWorld world, BlockPos pos, NbtCompound nbt) {
		BlockEntity blockEntity = world.getBlockEntity(pos);
		if (blockEntity == null) return false;
		blockEntity.read(NbtReadView.create(ErrorReporter.EMPTY, world.getRegistryManager(), nbt.copy()));
		blockEntity.markDirty();
		BlockEntityUpdateS2CPacket packet = BlockEntityUpdateS2CPacket.create(blockEntity);
		for (ServerPlayerEntity player : world.getPlayers()) {
			if (player.getBlockPos().isWithinDistance(pos, 64.0)) {
				player.networkHandler.sendPacket(packet);
			}
		}
		return true;
	}

	public static void applyAuthoritative(
		BlockControlExecutor executor,
		World referenceWorld,
		List<BlockControlExecutor.BlockMutation> mutations
	) {
		applyAuthoritativeAsync(executor, referenceWorld, mutations);
	}

	/**
	 * 异步提交权威写入，返回可等待的 Future。
	 * 空 mutations → {@link MutationOutcome#NO_OP}；权威世界不可用 → {@link MutationOutcome#UNSUPPORTED}。
	 */
	public static CompletableFuture<MutationReceipt> applyAuthoritativeAsync(
		BlockControlExecutor executor,
		World referenceWorld,
		List<BlockControlExecutor.BlockMutation> mutations
	) {
		if (executor == null || mutations == null || mutations.isEmpty()) {
			return CompletableFuture.completedFuture(MutationReceipt.noOp());
		}
		int requested = mutations.size();
		ServerWorld serverWorld = resolveServerWorld(referenceWorld);
		if (serverWorld == null) {
			CompletableFuture<MutationReceipt> unsupported =
				CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
			trackOntoBarrier(unsupported);
			return unsupported;
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			CompletableFuture<MutationReceipt> unsupported =
				CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
			trackOntoBarrier(unsupported);
			return unsupported;
		}
		long session = currentMutationSession();
		if (server.isOnThread()) {
			CompletableFuture<MutationReceipt> done = CompletableFuture.completedFuture(
				runAuthoritativeIfSessionCurrent(executor, serverWorld, mutations, session, requested));
			trackOntoBarrier(done);
			return done;
		}
		CompletableFuture<MutationReceipt> future = new CompletableFuture<>();
		trackOntoBarrier(future);
		server.execute(() -> {
			try {
				future.complete(runAuthoritativeIfSessionCurrent(executor, serverWorld, mutations, session, requested));
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		return future;
	}

	private static MutationReceipt runAuthoritativeIfSessionCurrent(
		BlockControlExecutor executor,
		ServerWorld serverWorld,
		List<BlockControlExecutor.BlockMutation> mutations,
		long session,
		int requested
	) {
		return runIfMutationSessionCurrent(
			session,
			requested,
			() -> executor.applyMutations(serverWorld, mutations));
	}

	/**
	 * 提交权威写入并等待完成（导出 completion barrier）。
	 * 已在服务端线程时同步执行，避免自等待死锁。
	 */
	public static MutationReceipt applyAuthoritativeAndAwait(
		BlockControlExecutor executor,
		World referenceWorld,
		List<BlockControlExecutor.BlockMutation> mutations,
		Duration timeout
	) {
		return awaitReceiptStrict(
			applyAuthoritativeAsync(executor, referenceWorld, mutations),
			timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT,
			"world-mutation"
		);
	}

	/** Wait without swallowing timeout or server-side failures. */
	public static void awaitFutureOrThrow(
		CompletableFuture<?> future,
		Duration timeout,
		String label
	) throws TimeoutException, InterruptedException, ExecutionException {
		if (future == null || future.isDone()) {
			if (future != null) future.get();
			return;
		}
		Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
		future.get(Math.max(1L, effective.toMillis()), TimeUnit.MILLISECONDS);
	}

	public static boolean isAuthoritativeWorldAvailable(World referenceWorld) {
		return referenceWorld != null && resolveServerWorld(referenceWorld) != null;
	}

	/** Soft wait: logs timeout/failure but does not treat them as success for callers that ignore the result. */
	public static void awaitFuture(CompletableFuture<?> future, Duration timeout, String label) {
		if (future == null) {
			return;
		}
		Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
		try {
			future.get(Math.max(1L, effective.toMillis()), TimeUnit.MILLISECONDS);
		} catch (TimeoutException ex) {
			LOGGER.warn("BeatBlock：等待权威写入超时 ({} , {}ms)", label, effective.toMillis());
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			LOGGER.warn("BeatBlock：等待权威写入被中断 ({})", label);
		} catch (Exception ex) {
			LOGGER.warn("BeatBlock：等待权威写入失败 ({})", label, ex);
		}
	}

	/**
	 * Strict wait for a mutation receipt. Timeouts / failures / non-strict outcomes
	 * are returned as {@link MutationOutcome#FAILED} (or the receipt itself when available).
	 */
	public static MutationReceipt awaitReceiptStrict(
		CompletableFuture<MutationReceipt> future,
		Duration timeout,
		String label
	) {
		if (future == null) {
			return MutationReceipt.noOp();
		}
		// Keep Future on barrier across timeout so restore still waits (BB-063).
		trackOntoBarrier(future);
		Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
		try {
			MutationReceipt receipt = future.get(Math.max(1L, effective.toMillis()), TimeUnit.MILLISECONDS);
			return receipt != null ? receipt : MutationReceipt.noOp();
		} catch (TimeoutException ex) {
			LOGGER.warn("BeatBlock：严格等待权威写入超时 ({} , {}ms)", label, effective.toMillis());
			return MutationReceipt.fromCounts(1, 0, 0, 0, 1);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			LOGGER.warn("BeatBlock：严格等待权威写入被中断 ({})", label);
			return MutationReceipt.cancelled(1);
		} catch (Exception ex) {
			LOGGER.warn("BeatBlock：严格等待权威写入失败 ({})", label, ex);
			return MutationReceipt.fromCounts(1, 0, 0, 0, 1);
		}
	}

	/** @return 与 referenceWorld 同维度的权威 ServerWorld；联机/无本地集成服务端时返回 null。 */
	private static ServerWorld resolveServerWorld(World referenceWorld) {
		if (referenceWorld == null) return null;
		MinecraftClient mc = MinecraftClient.getInstance();
		MinecraftServer server = mc != null ? mc.getServer() : null;
		if (server == null) {
			warnNoIntegratedServerOnce();
			return null;
		}
		ServerWorld serverWorld = server.getWorld(referenceWorld.getRegistryKey());
		if (serverWorld == null) {
			LOGGER.warn("BeatBlock：未能解析到与当前维度 {} 对应的服务端世界，写入已跳过。",
				referenceWorld.getRegistryKey().getValue());
		}
		return serverWorld;
	}

	private static void warnNoIntegratedServerOnce() {
		if (warnedNoIntegratedServer) return;
		warnedNoIntegratedServer = true;
		LOGGER.warn(
			"BeatBlock：未检测到本地集成服务端（可能正连接到联机服务器）。"
			+ "BUILD / PLACE / CLEAR 写入暂不支持在该场景下持久化，本次及后续同类写入将被跳过，"
			+ "直到该限制被移除（需要新增网络包支持，见类注释）。");
	}

	static void resetWarnedForTests() {
		warnedNoIntegratedServer = false;
	}

	/**
	 * 返回当前活跃的权威世界传输模式：单人模式走本地集成服务端快路径，
	 * 专用多人服由 {@link com.beatblock.network.WorldMutationTransportRegistry} 提供远程传输状态。
	 */
	public static com.beatblock.network.WorldMutationTransport.Mode currentTransportMode() {
		MinecraftClient mc = MinecraftClient.getInstance();
		boolean hasIntegratedServer = mc != null && mc.getServer() != null;
		return com.beatblock.network.WorldMutationTransportRegistry.resolveMode(hasIntegratedServer);
	}

	/**
	 * 轻量 barrier：累计多个 Future，一次性 await。
	 * 超时后未完成任务仍留在 pending；仅移除已完成项。
	 * {@link #trackReceipt} merges real {@link MutationReceipt}s;
	 * {@link #track} is wait-only and never invents block-op counts.
	 */
	public static final class ServerMutationBarrier {
		private final List<CompletableFuture<?>> waitOnly =
			Collections.synchronizedList(new ArrayList<>());
		private final List<CompletableFuture<MutationReceipt>> receiptFutures =
			Collections.synchronizedList(new ArrayList<>());
		private MutationReceipt retainedFailures = MutationReceipt.noOp();
		/** Completed receipt stats retained across timeouts (success + failure). */
		private MutationReceipt retainedCompleted = MutationReceipt.noOp();
		/** Wait-only exceptional completions observed during the last harvest. */
		private final AtomicBoolean harvestedWaitOnlyFailure = new AtomicBoolean(false);

		/** Wait-only track — does not contribute fabricated block operation counts. */
		public void track(CompletableFuture<?> future) {
			if (future == null) return;
			synchronized (waitOnly) {
				for (CompletableFuture<?> existing : waitOnly) {
					if (existing == future) return;
				}
				waitOnly.add(future);
			}
		}

		/** Track a mutation receipt future for merge into {@link #awaitAllStrict}. */
		public void trackReceipt(CompletableFuture<MutationReceipt> future) {
			if (future == null) return;
			synchronized (receiptFutures) {
				for (CompletableFuture<MutationReceipt> existing : receiptFutures) {
					if (existing == future) return;
				}
				receiptFutures.add(future);
			}
		}

		public int pendingCount() {
			synchronized (waitOnly) {
				synchronized (receiptFutures) {
					return waitOnly.size() + receiptFutures.size();
				}
			}
		}

		/** Soft await used by realtime playback; failures are logged only. */
		public void awaitAll(Duration timeout) {
			awaitAllStrict(timeout);
		}

		/** Non-blocking harvest of completed futures (Seek / tick poll). */
		public BarrierResult poll() {
			return awaitAllStrict(Duration.ZERO);
		}

		/**
		 * Playback-tick reclaim: drop completed Futures and fold stats into retained
		 * counters without wiping retained on every call (BB-071).
		 *
		 * @return number of futures still pending after reclaim
		 */
		public int reclaimCompleted() {
			harvestedWaitOnlyFailure.set(false);
			MutationReceipt harvested = harvestCompletedReceipts();
			if (harvested.requested() > 0) {
				retainedCompleted = MutationReceipt.merge(retainedCompleted, harvested);
			}
			if (harvestedWaitOnlyFailure.get()) {
				retainedFailures = MutationReceipt.merge(
					retainedFailures, MutationReceipt.fromCounts(1, 0, 0, 0, 1));
			}
			return pendingCount();
		}

		/**
		 * Wait for currently tracked futures without dropping incomplete work on timeout.
		 * Wait outcome is separate from completed mutation counts (BB-054).
		 */
		public BarrierResult awaitAllStrict(Duration timeout) {
			Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
			List<CompletableFuture<?>> all;
			synchronized (waitOnly) {
				synchronized (receiptFutures) {
					all = new ArrayList<>(waitOnly.size() + receiptFutures.size());
					all.addAll(waitOnly);
					all.addAll(receiptFutures);
				}
			}
			if (all.isEmpty()) {
				MutationReceipt retained = MutationReceipt.merge(retainedCompleted, retainedFailures);
				retainedFailures = MutationReceipt.noOp();
				retainedCompleted = MutationReceipt.noOp();
				MutationReceipt completed = retained.requested() == 0 ? MutationReceipt.noOp() : retained;
				// Retained failures after reclaim must not report wait OK (BB-083).
				BarrierResult.WaitOutcome emptyWait = completed.failed() > 0
					? BarrierResult.WaitOutcome.FAILED
					: BarrierResult.WaitOutcome.OK;
				return new BarrierResult(emptyWait, completed, 0);
			}
			BarrierResult.WaitOutcome wait = BarrierResult.WaitOutcome.OK;
			if (!(effective.isZero() || effective.isNegative())) {
				try {
					@SuppressWarnings("unchecked")
					CompletableFuture<Void>[] array = all.toArray(new CompletableFuture[0]);
					awaitFutureOrThrow(CompletableFuture.allOf(array), effective, "mutation-barrier");
				} catch (TimeoutException ex) {
					LOGGER.warn("BeatBlock：mutation-barrier 超时 ({}ms)；未完成任务保留跟踪", effective.toMillis());
					wait = BarrierResult.WaitOutcome.TIMEOUT;
				} catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					wait = BarrierResult.WaitOutcome.CANCELLED;
				} catch (ExecutionException ex) {
					LOGGER.warn("BeatBlock：mutation-barrier 执行失败", ex);
					wait = BarrierResult.WaitOutcome.FAILED;
				}
			}
			harvestedWaitOnlyFailure.set(false);
			MutationReceipt harvested = harvestCompletedReceipts();
			// Fold harvested once into retainedCompleted — never double-merge into the return value.
			if (harvested.requested() > 0) {
				retainedCompleted = MutationReceipt.merge(retainedCompleted, harvested);
			}
			if (harvestedWaitOnlyFailure.get()) {
				retainedFailures = MutationReceipt.merge(
					retainedFailures, MutationReceipt.fromCounts(1, 0, 0, 0, 1));
				if (wait == BarrierResult.WaitOutcome.OK) {
					wait = BarrierResult.WaitOutcome.FAILED;
				}
			}
			MutationReceipt withRetained = MutationReceipt.merge(retainedCompleted, retainedFailures);
			int pending = pendingCount();
			// Non-blocking poll: decide after harvest so already-done futures count as OK.
			if ((effective.isZero() || effective.isNegative())
				&& wait == BarrierResult.WaitOutcome.OK
				&& pending > 0) {
				wait = BarrierResult.WaitOutcome.TIMEOUT;
			}
			if (pending == 0) {
				MutationReceipt result = withRetained.requested() == 0 ? MutationReceipt.noOp() : withRetained;
				retainedFailures = MutationReceipt.noOp();
				retainedCompleted = MutationReceipt.noOp();
				return new BarrierResult(wait, result, 0);
			}
			// Keep retainedCompleted across incomplete waits so later polls accumulate.
			return new BarrierResult(wait, withRetained, pending);
		}

		private MutationReceipt harvestCompletedReceipts() {
			MutationReceipt merged = MutationReceipt.noOp();
			synchronized (receiptFutures) {
				Iterator<CompletableFuture<MutationReceipt>> it = receiptFutures.iterator();
				while (it.hasNext()) {
					CompletableFuture<MutationReceipt> future = it.next();
					if (future == null || !future.isDone()) {
						continue;
					}
					it.remove();
					if (future.isCompletedExceptionally()) {
						merged = MutationReceipt.merge(merged, MutationReceipt.fromCounts(1, 0, 0, 0, 1));
						continue;
					}
					try {
						merged = MutationReceipt.merge(merged, future.join());
					} catch (Exception ex) {
						merged = MutationReceipt.merge(merged, MutationReceipt.fromCounts(1, 0, 0, 0, 1));
					}
				}
			}
			synchronized (waitOnly) {
				Iterator<CompletableFuture<?>> it = waitOnly.iterator();
				while (it.hasNext()) {
					CompletableFuture<?> future = it.next();
					if (future == null || !future.isDone()) {
						continue;
					}
					it.remove();
					if (future.isCompletedExceptionally()) {
						harvestedWaitOnlyFailure.set(true);
					}
				}
			}
			return merged;
		}
	}
}
