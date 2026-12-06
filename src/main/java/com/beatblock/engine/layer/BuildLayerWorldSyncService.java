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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Coordinates authoritative world mutations, snapshot capture (including BlockEntity NBT),
 * confirmed persisted write plans, and deferred chunk retry/restoration for {@link BuildLayer}s.
 */
final class BuildLayerWorldSyncService {

	private record RestoreKey(RegistryKey<World> dimension, BlockPos pos) {}

	private @Nullable BuildLayerWorldWritePlan confirmedWorldWritePlan;
		private TimelineWorldMutationJournal layerWorldJournal = newTimelineLayerJournal();
		private final List<TimelineWorldMutationJournal> restoringLayerWorldJournals = new ArrayList<>();
		private final List<TimelineWorldMutationJournal> quarantinedLayerJournals = new ArrayList<>();
		private final Map<RestoreKey, TimelineWorldMutationJournal.OriginalState> pendingSnapshotRestores =
			new ConcurrentHashMap<>();
		/** Per-layer restore tasks (BB-060) — not a single global boolean. */
		private final Map<String, LayerRestoreTask> layerRestoreTasks = new ConcurrentHashMap<>();
		private final java.util.concurrent.atomic.AtomicLong boundWorldSessionId =
			new java.util.concurrent.atomic.AtomicLong(0L);
		private @Nullable WorldArchiveId boundArchiveId;

		private record LayerRestoreTask(
			String layerId,
			long worldSessionId,
			long taskId,
			java.util.concurrent.atomic.AtomicBoolean completed
		) {}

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
			if (!layerWorldJournal.isEmpty() || layerWorldJournal.hasPendingRestores()
				|| layerWorldJournal.needsRetry()) {
				layerWorldJournal.unbindWorldSession();
				quarantinedLayerJournals.add(layerWorldJournal);
			} else {
				layerWorldJournal.discardAndUnbind();
			}
			for (TimelineWorldMutationJournal journal : restoringLayerWorldJournals) {
				if (!journal.isEmpty() || journal.hasPendingRestores()) {
					journal.unbindWorldSession();
					quarantinedLayerJournals.add(journal);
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
			Iterator<TimelineWorldMutationJournal> it = quarantinedLayerJournals.iterator();
			while (it.hasNext()) {
				TimelineWorldMutationJournal q = it.next();
				if (q.belongsToArchive(archive) && (!q.isEmpty() || q.hasPendingRestores())) {
					it.remove();
					layerWorldJournal = q;
					q.bindWorldSession(sessionId, archive);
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
		LayerRestoreTask task = new LayerRestoreTask(
			layer.getId(), sessionAtStart, taskId, new java.util.concurrent.atomic.AtomicBoolean(false));
		layerRestoreTasks.put(layer.getId(), task);
		List<CompletableFuture<Void>> restores = new ArrayList<>();
		restores.add(BeatBlockAuthoritativeWorldMutator.restoreJournalPositionsAsync(
			layerWorldJournal, world, positions));
		restores.add(restoreLayerSnapshots(world, snapshots));
		CompletableFuture<Void> all = CompletableFuture.allOf(restores.toArray(CompletableFuture[]::new));
		all.whenComplete((ignored, error) -> {
			MinecraftClient client = MinecraftClient.getInstance();
			Runnable finish = () -> completeLayerRestore(layer, task, error);
			if (client != null) {
				client.execute(finish);
			} else {
				finish.run();
			}
		});
		return !hasUnloaded && pendingSnapshotRestores.isEmpty();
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
			return;
		}
		if (error != null) {
			layerRestoreTasks.remove(task.layerId(), current);
			return;
		}
		if (!isLayerRestoreFullySettled(layer)) {
			// Keep task; chunk load / retry will re-evaluate (BB-060).
			return;
		}
		layer.setState(LayerVisibilityState.FREE_VISIBLE);
		layerRestoreTasks.remove(task.layerId(), current);
		current.completed().set(true);
	}

	private boolean isLayerRestoreFullySettled(BuildLayer layer) {
		if (layer == null || layer.getStageObject() == null) {
			return true;
		}
		World world = MinecraftClient.getInstance() != null ? MinecraftClient.getInstance().world : null;
		if (world == null) {
			return false;
		}
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) continue;
			BlockPos immutable = pos.toImmutable();
			if (!isBlockPosInLoadedChunk(world, immutable)) {
				return false;
			}
			if (pendingSnapshotRestores.containsKey(new RestoreKey(world.getRegistryKey(), immutable))) {
				return false;
			}
		}
		return !layerWorldJournal.needsRetry();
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
			if (isLayerRestoreFullySettled(layer)) {
				layer.setState(LayerVisibilityState.FREE_VISIBLE);
				layerRestoreTasks.remove(layer.getId(), task);
				task.completed().set(true);
			}
		}
	}

	boolean isLayerRestoreInProgress() {
		return !layerRestoreTasks.isEmpty();
	}

	void applyHiddenBlocks(BuildLayer layer, World world) {
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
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
					mutations.add(new BlockControlExecutor.BlockMutation(
						immutable, current, Blocks.AIR.getDefaultState()));
				}
			} else {
				mutations.add(new BlockControlExecutor.BlockMutation(
					immutable, Blocks.AIR.getDefaultState(), Blocks.AIR.getDefaultState()));
			}
		}
		applyLayerMutations(world, mutations);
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
			BeatBlockAuthoritativeWorldMutator.restoreSnapshotsAsync(world, due, boundWorldSessionId.get())
				.whenComplete((ignored, error) -> {
					if (error == null) {
						dueKeys.forEach(pendingSnapshotRestores::remove);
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
		applyLayerMutations(world, mutations);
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
