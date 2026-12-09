package com.beatblock.engine.layer;

import com.beatblock.client.BeatBlockAuthoritativeWorldMutator;
import com.beatblock.client.TimelineWorldMutationJournal;
import com.beatblock.client.WorldArchiveId;
import com.beatblock.engine.BlockControlExecutor;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Coordinates authoritative world mutations, snapshot capture (including BlockEntity NBT),
 * confirmed persisted write plans, and deferred chunk retry/restoration for {@link BuildLayer}s.
 */
final class BuildLayerWorldSyncService {

	private record RestoreKey(RegistryKey<World> dimension, BlockPos pos) {}

	/** Archive-scoped quarantine bag: journal + deferred snapshot restores (BB-067). */
	private record QuarantinedLayerBag(
		TimelineWorldMutationJournal journal,
		Map<RestoreKey, TimelineWorldMutationJournal.OriginalState> pendingSnapshots
	) {}

	private @Nullable BuildLayerWorldWritePlan confirmedWorldWritePlan;
	private TimelineWorldMutationJournal layerWorldJournal = newTimelineLayerJournal();
	private final List<TimelineWorldMutationJournal> restoringLayerWorldJournals = new ArrayList<>();
	private final List<QuarantinedLayerBag> quarantinedLayerBags = new ArrayList<>();
	private final Map<RestoreKey, TimelineWorldMutationJournal.OriginalState> pendingSnapshotRestores =
		new ConcurrentHashMap<>();
	/** Per-layer restore tasks (BB-060) — not a single global boolean. */
	private final Map<String, LayerRestoreTask> layerRestoreTasks = new ConcurrentHashMap<>();
	private final java.util.concurrent.atomic.AtomicLong boundWorldSessionId =
		new java.util.concurrent.atomic.AtomicLong(0L);
	private @Nullable WorldArchiveId boundArchiveId;
	/** Notifies BuildLayerManager when capture/NBT/visibility changes affect compile. */
	private Runnable contentChanged = () -> {};
	/**
	 * Fired when a layer restore task settles successfully or fails (BB-204).
	 * Arguments: layerId, success.
	 */
	private java.util.function.BiConsumer<String, Boolean> layerRestoreSettledListener =
		(layerId, success) -> {};

	void setContentChangedListener(@Nullable Runnable listener) {
		this.contentChanged = listener != null ? listener : () -> {};
	}

	void setLayerRestoreSettledListener(
		java.util.function.@Nullable BiConsumer<String, Boolean> listener
	) {
		this.layerRestoreSettledListener = listener != null ? listener : (layerId, success) -> {};
	}

	private void notifyLayerRestoreSettled(String layerId, boolean success) {
		if (layerId == null || layerId.isBlank()) {
			return;
		}
		layerRestoreSettledListener.accept(layerId, success);
	}

		private void notifyLayerContentChanged() {
			contentChanged.run();
		}

		/**
		 * Test helper: mutate frozen capture map through the same notify path as hide/chunk capture.
		 */
		void applyCaptureMutationForTests(
			@Nullable BuildLayer layer,
			@Nullable Map<BlockPos, BlockState> captured
		) {
			if (layer == null || captured == null) {
				return;
			}
			layer.mutableCapturedStates().clear();
			layer.mutableCapturedStates().putAll(captured);
			notifyLayerContentChanged();
		}

	private static final class LayerRestoreTask {
		private final String layerId;
		private final long worldSessionId;
		private final long taskId;
		private final java.util.concurrent.atomic.AtomicBoolean completed =
			new java.util.concurrent.atomic.AtomicBoolean(false);
		private final Set<BlockPos> ownedPositions;
		private volatile @Nullable CompletableFuture<?> restoreFuture;

		private LayerRestoreTask(String layerId, long worldSessionId, long taskId, Set<BlockPos> ownedPositions) {
			this.layerId = layerId;
			this.worldSessionId = worldSessionId;
			this.taskId = taskId;
			this.ownedPositions = ownedPositions;
		}

		String layerId() { return layerId; }
		long worldSessionId() { return worldSessionId; }
		long taskId() { return taskId; }
		java.util.concurrent.atomic.AtomicBoolean completed() { return completed; }
		Set<BlockPos> ownedPositions() { return ownedPositions; }
		@Nullable CompletableFuture<?> restoreFuture() { return restoreFuture; }
		void setRestoreFuture(CompletableFuture<?> future) { this.restoreFuture = future; }
	}

	private static final java.util.concurrent.atomic.AtomicLong LAYER_RESTORE_TASK_SEQ =
		new java.util.concurrent.atomic.AtomicLong();

	private static TimelineWorldMutationJournal newTimelineLayerJournal() {
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		journal.setOwnerTag("build-layer");
		return journal;
	}

	void clearConfirmation() {
		confirmedWorldWritePlan = null;
	}

	void bindWorldSession(long sessionId, @Nullable WorldArchiveId archiveId) {
		boundWorldSessionId.set(sessionId);
		boundArchiveId = archiveId;
		WorldArchiveId archive = archiveId != null
			? archiveId
			: WorldArchiveId.ephemeral();
		// Fresh active journal every join — never rebind unresolved data (BB-053).
		layerWorldJournal = newTimelineLayerJournal();
		layerWorldJournal.bindWorldSession(sessionId, archive);
		restoringLayerWorldJournals.clear();
		pendingSnapshotRestores.clear();
		layerRestoreTasks.clear();
		adoptQuarantine(archive, sessionId);
	}

	void releaseWorldSession() {
		Map<RestoreKey, TimelineWorldMutationJournal.OriginalState> snapshotsToKeep =
			new ConcurrentHashMap<>(pendingSnapshotRestores);
		boolean hasWork = !layerWorldJournal.isEmpty() || layerWorldJournal.hasPendingRestores()
			|| layerWorldJournal.needsRetry() || !snapshotsToKeep.isEmpty();
		if (hasWork) {
			layerWorldJournal.prepareQuarantinedRecovery();
			layerWorldJournal.unbindWorldSession();
			quarantinedLayerBags.add(new QuarantinedLayerBag(layerWorldJournal, snapshotsToKeep));
		} else {
			layerWorldJournal.discardAndUnbind();
		}
		for (TimelineWorldMutationJournal journal : restoringLayerWorldJournals) {
			if (!journal.isEmpty() || journal.hasPendingRestores()) {
				journal.prepareQuarantinedRecovery();
				journal.unbindWorldSession();
				quarantinedLayerBags.add(new QuarantinedLayerBag(journal, Map.of()));
			} else {
				journal.discardAndUnbind();
			}
		}
		restoringLayerWorldJournals.clear();
		pendingSnapshotRestores.clear();
		layerRestoreTasks.clear();
		boundWorldSessionId.set(0L);
		boundArchiveId = null;
		layerWorldJournal = newTimelineLayerJournal();
	}

	private void adoptQuarantine(WorldArchiveId archive, long sessionId) {
		if (archive.isEphemeral()) {
			return;
		}
		Iterator<QuarantinedLayerBag> it = quarantinedLayerBags.iterator();
		while (it.hasNext()) {
			QuarantinedLayerBag bag = it.next();
			TimelineWorldMutationJournal q = bag.journal();
			if (q.belongsToArchive(archive) && (!q.isEmpty() || q.hasPendingRestores() || q.mustRestore()
				|| !bag.pendingSnapshots().isEmpty())) {
				it.remove();
				q.prepareQuarantinedRecovery();
				layerWorldJournal = q;
				q.bindWorldSession(sessionId, archive);
				pendingSnapshotRestores.putAll(bag.pendingSnapshots());
				return;
			}
		}
	}

	void unbindWorldSession() {
		releaseWorldSession();
	}

	boolean hideLayer(@Nullable BuildLayer layer, @Nullable World world) {
		if (layer == null || world == null || !layer.canToggleVisibility()) {
			return false;
		}
		if (layer.getState() == LayerVisibilityState.FREE_HIDDEN) {
			return true;
		}
		if (!com.beatblock.client.WorldMutationCapability.resolve(world).allowsAuthoritativeWrites()) {
			com.beatblock.client.AuthoritativeConstructionGate.notifyUnsupportedOnce();
			return false;
		}

		Map<BlockPos, BlockState> captured = new LinkedHashMap<>(layer.getCapturedStates());
		Map<BlockPos, NbtCompound> capturedNbt = new LinkedHashMap<>(layer.getCapturedBlockEntityNbt());
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) {
				continue;
			}
			BlockPos immutable = pos.toImmutable();
			if (isBlockPosInLoadedChunk(world, pos)) {
				BlockState current = world.getBlockState(pos);
				captured.put(immutable, current);
				NbtCompound nbt = captureBlockEntityNbt(world, immutable);
				if (nbt != null) {
					capturedNbt.put(immutable, nbt);
				} else {
					capturedNbt.remove(immutable);
				}
				if (!current.isAir()) {
					mutations.add(new BlockControlExecutor.BlockMutation(immutable, current, Blocks.AIR.getDefaultState()));
				}
			} else {
				mutations.add(new BlockControlExecutor.BlockMutation(
					immutable, Blocks.AIR.getDefaultState(), Blocks.AIR.getDefaultState()));
			}
		}
		layer.mutableCapturedStates().clear();
		layer.mutableCapturedStates().putAll(captured);
		layer.mutableCapturedBlockEntityNbt().clear();
		layer.mutableCapturedBlockEntityNbt().putAll(capturedNbt);
		applyLayerMutations(world, mutations);
		// Optimistic UI; journal needsRetry keeps recovery responsibility until writes settle (BB-061).
		layer.setState(LayerVisibilityState.FREE_HIDDEN);
		notifyLayerContentChanged();
		return true;
	}

	boolean showLayer(@Nullable BuildLayer layer, @Nullable World world) {
		if (layer == null || world == null || !layer.canToggleVisibility()) {
			return false;
		}
		if (layer.getState() == LayerVisibilityState.FREE_VISIBLE
			&& !layerRestoreTasks.containsKey(layer.getId())) {
			return true;
		}
		if (!com.beatblock.client.WorldMutationCapability.resolve(world).allowsAuthoritativeWrites()) {
			com.beatblock.client.AuthoritativeConstructionGate.notifyUnsupportedOnce();
			return false;
		}

		List<BlockPos> positions = new ArrayList<>();
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots = new LinkedHashMap<>();
		Map<BlockPos, NbtCompound> capturedNbt = layer.getCapturedBlockEntityNbt();
		boolean hasUnloaded = false;
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) {
				continue;
			}
			BlockPos immutable = pos.toImmutable();
			positions.add(immutable);
			if (!isBlockPosInLoadedChunk(world, immutable)) {
				hasUnloaded = true;
			}
			if (isPositionTracked(world.getRegistryKey(), immutable)) {
				continue;
			}
			BlockState target = layer.getCapturedStates().get(immutable);
			if (target != null) {
				snapshots.put(immutable, new TimelineWorldMutationJournal.OriginalState(
					target, capturedNbt.get(immutable)));
			}
		}
		long sessionAtStart = boundWorldSessionId.get();
		long taskId = LAYER_RESTORE_TASK_SEQ.incrementAndGet();
		Set<BlockPos> owned = new HashSet<>(positions);
		LayerRestoreTask task = new LayerRestoreTask(layer.getId(), sessionAtStart, taskId, owned);
		layerRestoreTasks.put(layer.getId(), task);
		List<CompletableFuture<Void>> restores = new ArrayList<>();
		restores.add(BeatBlockAuthoritativeWorldMutator.restoreJournalPositionsAsync(
			layerWorldJournal, world, positions));
		restores.add(restoreLayerSnapshots(world, snapshots));
		CompletableFuture<Void> all = CompletableFuture.allOf(restores.toArray(CompletableFuture[]::new));
		task.setRestoreFuture(all);
		all.whenComplete((ignored, error) -> {
			MinecraftClient client = MinecraftClient.getInstance();
			Runnable finish = () -> completeLayerRestore(layer, task, error);
			if (client != null) {
				client.execute(finish);
			} else {
				finish.run();
			}
		});
		// Never FREE_VISIBLE before the restore future settles (BB-066).
		return false;
	}

	private void completeLayerRestore(
		BuildLayer layer,
		LayerRestoreTask task,
		@Nullable Throwable error
	) {
		LayerRestoreTask current = layerRestoreTasks.get(task.layerId());
		if (current == null || current.taskId() != task.taskId()) {
			return; // stale completion
		}
		if (boundWorldSessionId.get() != task.worldSessionId()) {
			layerRestoreTasks.remove(task.layerId(), current);
			notifyLayerRestoreSettled(task.layerId(), false);
			return;
		}
		if (error != null) {
			layerRestoreTasks.remove(task.layerId(), current);
			notifyLayerRestoreSettled(task.layerId(), false);
			return;
		}
		if (!isLayerRestoreFullySettled(task)) {
			// Keep task; chunk load / retry will re-evaluate (BB-060).
			return;
		}
		layer.setState(LayerVisibilityState.FREE_VISIBLE);
		layerRestoreTasks.remove(task.layerId(), current);
		current.completed().set(true);
		notifyLayerRestoreSettled(layer.getId(), true);
	}

	/**
	 * Settle only when the task future is done and owned positions have no pending
	 * snapshot restores / journal retry needs for those positions (BB-066).
	 */
	private boolean isLayerRestoreFullySettled(LayerRestoreTask task) {
		CompletableFuture<?> future = task.restoreFuture();
		if (future == null || !future.isDone() || future.isCompletedExceptionally()) {
			return false;
		}
		World world = MinecraftClient.getInstance() != null ? MinecraftClient.getInstance().world : null;
		if (world == null) {
			return false;
		}
		RegistryKey<World> dimension = world.getRegistryKey();
		for (BlockPos pos : task.ownedPositions()) {
			if (pos == null) continue;
			BlockPos immutable = pos.toImmutable();
			if (!isBlockPosInLoadedChunk(world, immutable)) {
				return false;
			}
			if (pendingSnapshotRestores.containsKey(new RestoreKey(dimension, immutable))) {
				return false;
			}
			if (layerWorldJournal.tracksPosition(dimension, immutable)
				&& layerWorldJournal.hasPendingRestores()) {
				return false;
			}
		}
		return true;
	}

	/** Re-evaluate pending layer restores after chunk load / retry. */
	void reevaluatePendingLayerRestores(@Nullable World world, Collection<BuildLayer> layers) {
		if (world == null || layers == null || layerRestoreTasks.isEmpty()) {
			return;
		}
		for (BuildLayer layer : layers) {
			if (layer == null) continue;
			LayerRestoreTask task = layerRestoreTasks.get(layer.getId());
			if (task == null) continue;
			if (boundWorldSessionId.get() != task.worldSessionId()) {
				layerRestoreTasks.remove(layer.getId(), task);
				continue;
			}
			if (isLayerRestoreFullySettled(task)) {
				layer.setState(LayerVisibilityState.FREE_VISIBLE);
				layerRestoreTasks.remove(layer.getId(), task);
				task.completed().set(true);
			}
		}
	}

	boolean isLayerRestoreInProgress() {
		return !layerRestoreTasks.isEmpty();
	}

	/** Test hook: whether a layer restore task is still open. */
	boolean hasOpenLayerRestoreTaskForTests(String layerId) {
		return layerId != null && layerRestoreTasks.containsKey(layerId);
	}

	/** Test hook: pending deferred snapshot restore count. */
	int pendingSnapshotRestoreCountForTests() {
		return pendingSnapshotRestores.size();
	}

	/**
	 * Test hook: simulate a chunk-retry callback that must not clobber a newer OriginalState (BB-068).
	 */
	boolean conditionalRemovePendingSnapshotForTests(
		RegistryKey<World> dimension,
		BlockPos pos,
		TimelineWorldMutationJournal.OriginalState expectedIdentity,
		long expectedWorldSession
	) {
		if (boundWorldSessionId.get() != expectedWorldSession) {
			return false;
		}
		RestoreKey key = new RestoreKey(dimension, pos.toImmutable());
		TimelineWorldMutationJournal.OriginalState[] removed = {null};
		pendingSnapshotRestores.computeIfPresent(key, (k, current) -> {
			if (current == expectedIdentity) {
				removed[0] = current;
				return null;
			}
			return current;
		});
		return removed[0] != null;
	}

	void putPendingSnapshotForTests(
		RegistryKey<World> dimension,
		BlockPos pos,
		TimelineWorldMutationJournal.OriginalState state
	) {
		pendingSnapshotRestores.put(new RestoreKey(dimension, pos.toImmutable()), state);
	}

	TimelineWorldMutationJournal.OriginalState pendingSnapshotForTests(
		RegistryKey<World> dimension,
		BlockPos pos
	) {
		return pendingSnapshotRestores.get(new RestoreKey(dimension, pos.toImmutable()));
	}

	int quarantinedLayerBagCountForTests() {
		return quarantinedLayerBags.size();
	}

	/** Test hook: open a restore task whose future has not completed (BB-066). */
	void installOpenLayerRestoreTaskForTests(String layerId, Set<BlockPos> ownedPositions) {
		long session = boundWorldSessionId.get();
		long taskId = LAYER_RESTORE_TASK_SEQ.incrementAndGet();
		LayerRestoreTask task = new LayerRestoreTask(
			layerId, session, taskId, new HashSet<>(ownedPositions));
		task.setRestoreFuture(new CompletableFuture<>());
		layerRestoreTasks.put(layerId, task);
	}

	/** Test hook: attempt settle; returns true only when FREE_VISIBLE was applied. */
	boolean trySettleLayerRestoreForTests(BuildLayer layer) {
		if (layer == null) return false;
		LayerRestoreTask task = layerRestoreTasks.get(layer.getId());
		if (task == null) return false;
		if (!isLayerRestoreFullySettled(task)) {
			return false;
		}
		layer.setState(LayerVisibilityState.FREE_VISIBLE);
		layerRestoreTasks.remove(layer.getId(), task);
		task.completed().set(true);
		notifyLayerRestoreSettled(layer.getId(), true);
		return true;
	}

	/**
	 * Test hook: force restore settle without Minecraft writes (BB-204).
	 * Removes the open task (later async callbacks become stale) and notifies listeners.
	 */
	boolean forceSettleLayerRestoreForTests(@Nullable BuildLayer layer, boolean success) {
		if (layer == null) {
			return false;
		}
		String layerId = layer.getId();
		LayerRestoreTask task = layerRestoreTasks.remove(layerId);
		if (task != null && success) {
			layer.setState(LayerVisibilityState.FREE_VISIBLE);
			task.completed().set(true);
		}
		notifyLayerRestoreSettled(layerId, success);
		return true;
	}

	void applyHiddenBlocks(BuildLayer layer, World world) {
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		boolean captureChanged = false;
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) {
				continue;
			}
			BlockPos immutable = pos.toImmutable();
			if (isBlockPosInLoadedChunk(world, immutable)) {
				BlockState current = world.getBlockState(immutable);
				if (!current.isAir()) {
					layer.mutableCapturedStates().put(immutable, current);
					NbtCompound nbt = captureBlockEntityNbt(world, immutable);
					if (nbt != null) {
						layer.mutableCapturedBlockEntityNbt().put(immutable, nbt);
					} else {
						layer.mutableCapturedBlockEntityNbt().remove(immutable);
					}
					captureChanged = true;
					mutations.add(new BlockControlExecutor.BlockMutation(
						immutable, current, Blocks.AIR.getDefaultState()));
				}
			} else {
				mutations.add(new BlockControlExecutor.BlockMutation(
					immutable, Blocks.AIR.getDefaultState(), Blocks.AIR.getDefaultState()));
			}
		}
		applyLayerMutations(world, mutations);
		if (captureChanged) {
			notifyLayerContentChanged();
		}
	}

	@Nullable BuildLayerWorldWritePlan previewPersistedWorldState(
		@Nullable World world,
		Collection<BuildLayer> layers
	) {
		if (world == null) {
			return null;
		}
		List<BlockPos> candidates = new ArrayList<>();
		int layerCount = 0;
		for (BuildLayer layer : layers) {
			if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
				&& layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				continue;
			}
			layerCount++;
			if (layer.getStageObject() == null) {
				continue;
			}
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos != null) {
					candidates.add(pos.toImmutable());
				}
			}
		}
		return BuildLayerWorldWritePlan.create(
			world.getRegistryKey(),
			candidates,
			layerCount,
			world.getBottomY(),
			world.getBottomY() + world.getHeight() - 1,
			world.getWorldBorder()::contains
		);
	}

	boolean confirmPersistedWorldState(
		@Nullable World world,
		@Nullable BuildLayerWorldWritePlan preview,
		Collection<BuildLayer> layers
	) {
		if (world == null || preview == null || !preview.canConfirm()) {
			return false;
		}
		BuildLayerWorldWritePlan current = previewPersistedWorldState(world, layers);
		if (current == null || !current.canConfirm() || !current.sameScope(preview)) {
			return false;
		}
		confirmedWorldWritePlan = current;
		return true;
	}

	boolean applyPersistedWorldState(
		@Nullable World world,
		Collection<BuildLayer> layers,
		Function<BlockPos, @Nullable BuildLayer> ownerLookup
	) {
		BuildLayerWorldWritePlan confirmed = confirmedWorldWritePlan;
		if (world == null || confirmed == null || !confirmed.dimension().equals(world.getRegistryKey())) {
			return false;
		}
		BuildLayerWorldWritePlan current = previewPersistedWorldState(world, layers);
		if (current == null || !current.canConfirm() || !current.sameScope(confirmed)) {
			confirmedWorldWritePlan = null;
			return false;
		}
		applyConfirmedPlan(world, confirmed, null, ownerLookup);
		return true;
	}

	void applyPersistedWorldStateForChunk(
		@Nullable World world,
		int chunkX,
		int chunkZ,
		Function<BlockPos, @Nullable BuildLayer> ownerLookup
	) {
		BuildLayerWorldWritePlan confirmed = confirmedWorldWritePlan;
		if (world == null || confirmed == null || !confirmed.dimension().equals(world.getRegistryKey())) {
			return;
		}
		applyConfirmedPlan(world, confirmed, new ChunkPos(chunkX, chunkZ), ownerLookup);
	}

	CompletableFuture<Void> restoreHiddenLayersForProjectSwitch(
		@Nullable World world,
		Collection<BuildLayer> layers
	) {
		if (world == null) {
			return CompletableFuture.completedFuture(null);
		}
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots = new LinkedHashMap<>();
		boolean hasHiddenLayers = false;
		for (BuildLayer layer : layers) {
			if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
				&& layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				continue;
			}
			hasHiddenLayers = true;
			Map<BlockPos, NbtCompound> capturedNbt = layer.getCapturedBlockEntityNbt();
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos == null) {
					continue;
				}
				BlockPos immutable = pos.toImmutable();
				if (isPositionTracked(world.getRegistryKey(), immutable)) {
					continue;
				}
				BlockState target = layer.getCapturedStates().get(immutable);
				if (target == null) {
					throw new IllegalStateException("Missing captured state for hidden layer position " + immutable);
				}
				snapshots.put(immutable, new TimelineWorldMutationJournal.OriginalState(
					target, capturedNbt.get(immutable)));
			}
		}
		if (!hasHiddenLayers && layerWorldJournal.isEmpty()) {
			return CompletableFuture.completedFuture(null);
		}
		if (!BeatBlockAuthoritativeWorldMutator.isAuthoritativeWorldAvailable(world)) {
			throw new IllegalStateException("Authoritative server world is unavailable for layer restoration");
		}
		restoringLayerWorldJournals.removeIf(TimelineWorldMutationJournal::isEmpty);
		TimelineWorldMutationJournal previous = layerWorldJournal;
		layerWorldJournal = newTimelineLayerJournal();
		long sessionId = boundWorldSessionId.get();
		if (sessionId != 0L) {
			WorldArchiveId archive = boundArchiveId != null
				? boundArchiveId
				: WorldArchiveId.ephemeral();
			layerWorldJournal.bindWorldSession(sessionId, archive);
		}
		restoringLayerWorldJournals.add(previous);
		previous.beginRestore();
		return CompletableFuture.allOf(
			BeatBlockAuthoritativeWorldMutator.restoreJournalAsync(previous),
			restoreLayerSnapshots(world, snapshots)
		);
	}

	void reapplyHiddenLayersAfterFailedSwap(@Nullable World world, Collection<BuildLayer> layers) {
		if (world == null) {
			return;
		}
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BuildLayer layer : layers) {
			if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
				&& layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				continue;
			}
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos != null) {
					mutations.add(new BlockControlExecutor.BlockMutation(
						pos.toImmutable(), Blocks.AIR.getDefaultState(), Blocks.AIR.getDefaultState()));
				}
			}
		}
		applyLayerMutations(world, mutations);
	}

	boolean captureHiddenLayerStatesForChunk(
		@Nullable World world,
		int chunkX,
		int chunkZ,
		Collection<BuildLayer> layers
	) {
		if (world == null) {
			return false;
		}
		boolean changed = false;
		for (BuildLayer layer : layers) {
			if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
				&& layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				continue;
			}
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos == null || (pos.getX() >> 4) != chunkX || (pos.getZ() >> 4) != chunkZ
					|| !isBlockPosInLoadedChunk(world, pos)) {
					continue;
				}
				BlockPos immutable = pos.toImmutable();
				BlockState current = world.getBlockState(immutable);
				if (current.isAir() && !layer.getCapturedStates().containsKey(immutable)) {
					TimelineWorldMutationJournal.OriginalState tracked = trackedOriginalState(
						world.getRegistryKey(), immutable);
					if (tracked != null) {
						layer.mutableCapturedStates().put(immutable, tracked.state());
						if (tracked.blockEntityNbt() != null) {
							layer.mutableCapturedBlockEntityNbt().put(immutable, tracked.blockEntityNbt());
						}
						changed = true;
						continue;
					}
				}
				if (!current.isAir() || !layer.getCapturedStates().containsKey(immutable)) {
					if (!current.equals(layer.getCapturedStates().get(immutable))) {
						changed = true;
					}
					layer.mutableCapturedStates().put(immutable, current);
					NbtCompound nbt = captureBlockEntityNbt(world, immutable);
					if (nbt != null) {
						if (!nbt.equals(layer.mutableCapturedBlockEntityNbt().get(immutable))) {
							changed = true;
						}
						layer.mutableCapturedBlockEntityNbt().put(immutable, nbt);
					} else if (!current.isAir()) {
						if (layer.mutableCapturedBlockEntityNbt().remove(immutable) != null) {
							changed = true;
						}
					}
				}
			}
		}
		if (changed) {
			notifyLayerContentChanged();
		}
		return changed;
	}

	void retryLayerWorldMutations(@Nullable World world) {
		if (world == null) {
			return;
		}
		for (TimelineWorldMutationJournal journal : List.copyOf(restoringLayerWorldJournals)) {
			BeatBlockAuthoritativeWorldMutator.retryJournaledAsync(journal, world);
			if (journal.isEmpty()) {
				restoringLayerWorldJournals.remove(journal);
			}
		}
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> due = new LinkedHashMap<>();
		List<RestoreKey> dueKeys = new ArrayList<>();
		for (Map.Entry<RestoreKey, TimelineWorldMutationJournal.OriginalState> item : pendingSnapshotRestores.entrySet()) {
			if (item.getKey().dimension().equals(world.getRegistryKey())
				&& isBlockPosInLoadedChunk(world, item.getKey().pos())) {
				due.put(item.getKey().pos(), item.getValue());
				dueKeys.add(item.getKey());
			}
		}
		if (!due.isEmpty()) {
			long sessionAtSubmit = boundWorldSessionId.get();
			Map<RestoreKey, TimelineWorldMutationJournal.OriginalState> expectedByKey = new LinkedHashMap<>();
			for (RestoreKey key : dueKeys) {
				TimelineWorldMutationJournal.OriginalState expected = due.get(key.pos());
				if (expected != null) {
					expectedByKey.put(key, expected);
				}
			}
			BeatBlockAuthoritativeWorldMutator.restoreSnapshotsAsync(world, due, sessionAtSubmit)
				.whenComplete((ignored, error) -> {
					if (error != null) {
						return;
					}
					// Conditional delete: session must still match and value identity unchanged (BB-068).
					if (boundWorldSessionId.get() != sessionAtSubmit) {
						return;
					}
					for (Map.Entry<RestoreKey, TimelineWorldMutationJournal.OriginalState> entry
						: expectedByKey.entrySet()) {
						pendingSnapshotRestores.computeIfPresent(entry.getKey(), (k, current) ->
							current == entry.getValue() ? null : current);
					}
				});
		}
		BeatBlockAuthoritativeWorldMutator.retryJournaledAsync(layerWorldJournal, world);
	}

	void retryLayerWorldMutations(@Nullable World world, Collection<BuildLayer> layers) {
		retryLayerWorldMutations(world);
		reevaluatePendingLayerRestores(world, layers);
	}

	boolean needsLayerWorldRetry() {
		if (!pendingSnapshotRestores.isEmpty() || layerWorldJournal.needsRetry()) {
			return true;
		}
		return restoringLayerWorldJournals.stream().anyMatch(TimelineWorldMutationJournal::needsRetry);
	}

	void discardLayerWorldMutations() {
		layerWorldJournal.discard();
		restoringLayerWorldJournals.forEach(TimelineWorldMutationJournal::discard);
		restoringLayerWorldJournals.clear();
		pendingSnapshotRestores.clear();
	}

	static void snapshotBlocksFromWorld(
		@Nullable List<BlockPos> blocks,
		@Nullable World world,
		@Nullable Map<BlockPos, BlockState> target,
		@Nullable Map<BlockPos, NbtCompound> blockEntityTarget
	) {
		if (blocks == null || world == null || target == null || blockEntityTarget == null) {
			return;
		}
		for (BlockPos pos : blocks) {
			if (pos == null || !isBlockPosInLoadedChunk(world, pos)) {
				continue;
			}
			BlockPos immutable = pos.toImmutable();
			target.put(immutable, world.getBlockState(immutable));
			NbtCompound nbt = captureBlockEntityNbt(world, immutable);
			if (nbt != null) {
				blockEntityTarget.put(immutable, nbt);
			}
		}
	}

	private void applyConfirmedPlan(
		World world,
		BuildLayerWorldWritePlan plan,
		@Nullable ChunkPos onlyChunk,
		Function<BlockPos, @Nullable BuildLayer> ownerLookup
	) {
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BlockPos pos : plan.positions()) {
			if (onlyChunk != null && (pos.getX() >> 4 != onlyChunk.x || pos.getZ() >> 4 != onlyChunk.z)) {
				continue;
			}
			if (!isBlockPosInLoadedChunk(world, pos)) {
				continue;
			}
			if (pos.getY() < world.getBottomY()
				|| pos.getY() >= world.getBottomY() + world.getHeight()
				|| !world.getWorldBorder().contains(pos)) {
				continue;
			}
			BuildLayer owner = ownerLookup.apply(pos);
			if (owner == null || (owner.getState() != LayerVisibilityState.FREE_HIDDEN
				&& owner.getState() != LayerVisibilityState.BOUND_TO_TRACK)) {
				continue;
			}
			BlockState current = world.getBlockState(pos);
			if (!current.isAir()) {
				owner.mutableCapturedStates().put(pos.toImmutable(), current);
				NbtCompound nbt = captureBlockEntityNbt(world, pos);
				if (nbt != null) {
					owner.mutableCapturedBlockEntityNbt().put(pos.toImmutable(), nbt);
				} else {
					owner.mutableCapturedBlockEntityNbt().remove(pos.toImmutable());
				}
				mutations.add(new BlockControlExecutor.BlockMutation(
					pos.toImmutable(), current, Blocks.AIR.getDefaultState()));
			}
		}
		boolean captureChanged = !mutations.isEmpty();
		applyLayerMutations(world, mutations);
		if (captureChanged) {
			notifyLayerContentChanged();
		}
	}

	private static boolean isBlockPosInLoadedChunk(@Nullable World world, @Nullable BlockPos pos) {
		if (world == null || pos == null) {
			return false;
		}
		return world.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}

	private void applyLayerMutations(World world, List<BlockControlExecutor.BlockMutation> mutations) {
		if (mutations == null || mutations.isEmpty()) {
			return;
		}
		BlockControlExecutor executor = new BlockControlExecutor(null);
		BeatBlockAuthoritativeWorldMutator.applyJournaledAsync(layerWorldJournal, executor, world, mutations);
	}

	private boolean isPositionTracked(RegistryKey<World> dimension, BlockPos pos) {
		if (layerWorldJournal.tracksPosition(dimension, pos)) {
			return true;
		}
		return restoringLayerWorldJournals.stream().anyMatch(journal -> journal.tracksPosition(dimension, pos));
	}

	private TimelineWorldMutationJournal.@Nullable OriginalState trackedOriginalState(
		RegistryKey<World> dimension,
		BlockPos pos
	) {
		TimelineWorldMutationJournal.OriginalState state = layerWorldJournal.originalStateFor(dimension, pos);
		if (state != null) {
			return state;
		}
		for (TimelineWorldMutationJournal journal : restoringLayerWorldJournals) {
			state = journal.originalStateFor(dimension, pos);
			if (state != null) {
				return state;
			}
		}
		return null;
	}

	private CompletableFuture<Void> restoreLayerSnapshots(
		World world,
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots
	) {
		if (snapshots.isEmpty()) {
			return CompletableFuture.completedFuture(null);
		}
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> loaded = new LinkedHashMap<>();
		for (Map.Entry<BlockPos, TimelineWorldMutationJournal.OriginalState> item : snapshots.entrySet()) {
			if (isBlockPosInLoadedChunk(world, item.getKey())) {
				loaded.put(item.getKey(), item.getValue());
			} else {
				pendingSnapshotRestores.put(new RestoreKey(world.getRegistryKey(), item.getKey()), item.getValue());
			}
		}
			return BeatBlockAuthoritativeWorldMutator.restoreSnapshotsAsync(
				world, loaded, boundWorldSessionId.get());
		}

	private static @Nullable NbtCompound captureBlockEntityNbt(World world, BlockPos pos) {
		BlockEntity blockEntity = world.getBlockEntity(pos);
		return blockEntity != null ? blockEntity.createNbt(world.getRegistryManager()) : null;
	}
}
