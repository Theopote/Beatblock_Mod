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
import java.util.concurrent.atomic.AtomicLong;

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

	/**
	 * 构造一个绑定到「当前权威世界」的 {@link WorldMutationSink}（异步 enqueue，不阻塞）。
	 */
	public static WorldMutationSink sinkFor(BlockControlExecutor executor, World referenceWorld) {
		if (executor == null || referenceWorld == null) return WorldMutationSink.NO_OP;
		return mutations -> applyAuthoritative(executor, referenceWorld, mutations);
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
		return mutations -> applyAuthoritativeAndAwait(executor, referenceWorld, mutations, effective);
	}

	public static WorldMutationSink journaledSinkFor(
		TimelineWorldMutationJournal journal,
		BlockControlExecutor executor,
		World referenceWorld
	) {
		if (journal == null || executor == null || referenceWorld == null) return WorldMutationSink.NO_OP;
		return mutations -> applyJournaledAsync(journal, executor, referenceWorld, mutations);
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
		return mutations -> awaitReceiptStrict(
			applyJournaledAsync(journal, executor, referenceWorld, mutations),
			effective,
			"journaled-world-mutation"
		);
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
			return CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			return CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
		}
		long session = currentMutationSession();
		if (server.isOnThread()) {
			return CompletableFuture.completedFuture(
				runJournaledIfSessionCurrent(journal, serverWorld, mutations, session, requested));
		}
		CompletableFuture<MutationReceipt> future = new CompletableFuture<>();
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
		if (session != currentMutationSession()) {
			return MutationReceipt.cancelled(requested);
		}
		return journal.applyWithReceipt(worldAccess(serverWorld), mutations);
	}

	public static CompletableFuture<Void> retryJournaledAsync(
		TimelineWorldMutationJournal journal,
		World referenceWorld
	) {
		if (journal == null || referenceWorld == null || !journal.needsRetry()) {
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
		Runnable task = () -> journal.retry(worldAccess(serverWorld));
		if (server.isOnThread()) {
			task.run();
			return CompletableFuture.completedFuture(null);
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

	public static CompletableFuture<Void> restoreJournalPositionsAsync(
		TimelineWorldMutationJournal journal,
		World referenceWorld,
		Collection<BlockPos> positions
	) {
		if (journal == null || referenceWorld == null || positions == null || positions.isEmpty()) {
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
		Runnable task = () -> {
			TimelineWorldMutationJournal.WorldAccess access = worldAccess(serverWorld);
			journal.restorePositions(access, positions);
			if (journal.hasLoadedRestores(access)) {
				throw new IllegalStateException("Failed to restore tracked block entities");
			}
		};
		if (server.isOnThread()) {
			task.run();
			return CompletableFuture.completedFuture(null);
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
		if (referenceWorld == null || snapshots == null || snapshots.isEmpty()) {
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
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> requested =
			new LinkedHashMap<>(snapshots);
		Runnable task = () -> {
			for (var entry : requested.entrySet()) {
				if (!serverWorld.isChunkLoaded(entry.getKey())) {
					throw new IllegalStateException("Chunk unloaded before restoring block snapshot at " + entry.getKey());
				}
				if (!restoreSnapshot(serverWorld, entry.getKey(), entry.getValue())) {
					throw new IllegalStateException("Failed to restore block snapshot at " + entry.getKey());
				}
			}
		};
		if (server.isOnThread()) {
			task.run();
			return CompletableFuture.completedFuture(null);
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
		MinecraftClient mc = MinecraftClient.getInstance();
		MinecraftServer server = mc != null ? mc.getServer() : null;
		if (server == null) {
			return CompletableFuture.completedFuture(null);
		}
		Runnable task = () -> {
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
			task.run();
			return CompletableFuture.completedFuture(null);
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
				return world.isChunkLoaded(pos);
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
		if (!world.isChunkLoaded(pos)) return true;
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
			return CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
		}
		MinecraftServer server = serverWorld.getServer();
		if (server == null) {
			return CompletableFuture.completedFuture(MutationReceipt.unsupported(requested));
		}
		long session = currentMutationSession();
		if (server.isOnThread()) {
			return CompletableFuture.completedFuture(
				runAuthoritativeIfSessionCurrent(executor, serverWorld, mutations, session, requested));
		}
		CompletableFuture<MutationReceipt> future = new CompletableFuture<>();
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
		if (session != currentMutationSession()) {
			return MutationReceipt.cancelled(requested);
		}
		return executor.applyMutations(serverWorld, mutations);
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
	 */
	public static final class ServerMutationBarrier {
		private final List<CompletableFuture<?>> pending =
			Collections.synchronizedList(new ArrayList<>());

		public void track(CompletableFuture<?> future) {
			if (future == null) return;
			pending.add(future);
		}

		public int pendingCount() {
			synchronized (pending) {
				return pending.size();
			}
		}

		/** Soft await used by realtime playback; failures are logged only. */
		public void awaitAll(Duration timeout) {
			awaitAllStrict(timeout);
		}

		/**
		 * Wait for currently tracked futures without dropping incomplete work on timeout.
		 *
		 * @return receipt summarizing barrier wait (FAILED on timeout / exception)
		 */
		public MutationReceipt awaitAllStrict(Duration timeout) {
			Duration effective = timeout != null ? timeout : DEFAULT_AWAIT_TIMEOUT;
			List<CompletableFuture<?>> copy;
			synchronized (pending) {
				copy = List.copyOf(pending);
			}
			if (copy.isEmpty()) {
				return MutationReceipt.noOp();
			}
			@SuppressWarnings("unchecked")
			CompletableFuture<Void>[] array = copy.toArray(new CompletableFuture[0]);
			try {
				awaitFutureOrThrow(CompletableFuture.allOf(array), effective, "mutation-barrier");
				pruneCompleted();
				return MutationReceipt.fromCounts(copy.size(), copy.size(), 0, 0, 0);
			} catch (TimeoutException ex) {
				LOGGER.warn("BeatBlock：mutation-barrier 超时 ({}ms)；未完成任务保留跟踪", effective.toMillis());
				pruneCompleted();
				return MutationReceipt.fromCounts(copy.size(), 0, 0, 0, 1);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				pruneCompleted();
				return MutationReceipt.cancelled(copy.size());
			} catch (ExecutionException ex) {
				LOGGER.warn("BeatBlock：mutation-barrier 执行失败", ex);
				pruneCompleted();
				return MutationReceipt.fromCounts(copy.size(), 0, 0, 0, 1);
			}
		}

		private void pruneCompleted() {
			synchronized (pending) {
				Iterator<CompletableFuture<?>> it = pending.iterator();
				while (it.hasNext()) {
					CompletableFuture<?> future = it.next();
					if (future != null && future.isDone()) {
						it.remove();
					}
				}
			}
		}
	}
}
