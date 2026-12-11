package com.beatblock.engine.layer;

import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 管理所有 {@link BuildLayer} 及其世界写入（隐藏/显示/释放）。
 * <p>
 * 选择态、分组管理与世界同步分别委托给 {@link BuildLayerSelectionState}、
 * {@link BuildLayerGroupCoordinator} 与 {@link BuildLayerWorldSyncService}。
 */
public final class BuildLayerManager {

	private final StageObjectSystem stageObjectSystem;
	private final Map<String, BuildLayer> layers = new LinkedHashMap<>();
	/** 方块 → 所属图层 id，保证同一 BlockPos 只能归属一个图层。 */
	private final Map<BlockPos, String> blockOwnerByPos = new HashMap<>();

	private final BuildLayerSelectionState selectionState = new BuildLayerSelectionState();
	private final BuildLayerGroupCoordinator groupCoordinator = new BuildLayerGroupCoordinator();
	private final BuildLayerWorldSyncService worldSyncService = new BuildLayerWorldSyncService();
	private final java.util.concurrent.atomic.AtomicLong contentRevision =
		new java.util.concurrent.atomic.AtomicLong();
	/** Pending FREE_HIDDEN deletes — one record per layer (BB-204 / BB-231). */
	private final Map<String, PendingDelete> pendingDeletes = new ConcurrentHashMap<>();
	private final AtomicLong pendingDeleteOpSeq = new AtomicLong();

	/** Delete-after-restore lifecycle (BB-231). */
	public enum PendingDeleteState {
		RESTORING,
		READY,
		FAILED,
		CANCELLED,
		COMMITTED
	}

	/** Single pending-delete transaction (BB-231). */
	public static final class PendingDelete {
		private final long opId;
		private final String layerId;
		private final BuildLayer layer;
		private final boolean keepStageObject;
		private final long sessionGeneration;
		private volatile PendingDeleteState state;
		private @Nullable Consumer<Boolean> settleListener;

		PendingDelete(
			long opId,
			String layerId,
			BuildLayer layer,
			boolean keepStageObject,
			long sessionGeneration
		) {
			this.opId = opId;
			this.layerId = layerId;
			this.layer = layer;
			this.keepStageObject = keepStageObject;
			this.sessionGeneration = sessionGeneration;
			this.state = PendingDeleteState.RESTORING;
		}

		public long opId() { return opId; }
		public String layerId() { return layerId; }
		public boolean keepStageObject() { return keepStageObject; }
		public long sessionGeneration() { return sessionGeneration; }
		public PendingDeleteState state() { return state; }
	}

	public BuildLayerManager(StageObjectSystem stageObjectSystem) {
		this.stageObjectSystem = stageObjectSystem;
		worldSyncService.setContentChangedListener(this::bumpContentRevision);
		worldSyncService.setLayerRestoreSettledListener(this::onLayerRestoreSettled);
	}

	/** Monotone revision for compile dependency freshness (not a content hash). */
	public long getContentRevision() {
		return contentRevision.get();
	}

	public void bumpContentRevision() {
		contentRevision.incrementAndGet();
	}

	public StageObjectSystem getStageObjectSystem() {
		return stageObjectSystem;
	}

	public Collection<BuildLayer> getAll() {
		return List.copyOf(layers.values());
	}

	public BuildLayer get(String id) {
		return id != null ? layers.get(id) : null;
	}

	public List<String> getLayerOrderIds() {
		return new ArrayList<>(layers.keySet());
	}

	public void setLayerOrder(List<String> order) {
		if (order == null || order.isEmpty()) {
			return;
		}
		LinkedHashMap<String, BuildLayer> reordered = new LinkedHashMap<>();
		for (String id : order) {
			BuildLayer layer = layers.get(id);
			if (layer != null) {
				reordered.put(id, layer);
			}
		}
		for (Map.Entry<String, BuildLayer> entry : layers.entrySet()) {
			reordered.putIfAbsent(entry.getKey(), entry.getValue());
		}
		layers.clear();
		layers.putAll(reordered);
	}

	/**
	 * 将 movingId 移到 targetId 之前；仅允许同一分组（含未分组）内排序。
	 */
	public boolean moveLayerBefore(String movingId, String targetId) {
		if (movingId == null || targetId == null || movingId.equals(targetId)) {
			return false;
		}
		BuildLayer moving = layers.get(movingId);
		BuildLayer target = layers.get(targetId);
		if (moving == null || target == null) {
			return false;
		}
		if (!Objects.equals(moving.getGroupId(), target.getGroupId())) {
			return false;
		}
		List<String> ids = new ArrayList<>(layers.keySet());
		if (!ids.remove(movingId)) {
			return false;
		}
		int targetIndex = ids.indexOf(targetId);
		if (targetIndex < 0) {
			ids.add(movingId);
			setLayerOrder(ids);
			return false;
		}
		ids.add(targetIndex, movingId);
		setLayerOrder(ids);
		return true;
	}

	// ── Groups (delegated to BuildLayerGroupCoordinator) ─────────────────────

	public Collection<BuildLayerGroup> getAllGroups() {
		return groupCoordinator.getAll();
	}

	public BuildLayerGroup getGroup(String groupId) {
		return groupCoordinator.get(groupId);
	}

	public List<BuildLayer> getLayersInGroup(String groupId) {
		return groupCoordinator.getLayersInGroup(groupId, layers.values());
	}

	public List<BuildLayer> getUngroupedLayers() {
		return groupCoordinator.getUngroupedLayers(layers.values());
	}

	public BuildLayerGroup createGroup(String name, List<String> layerIds) {
		return groupCoordinator.createGroup(name, layerIds, layers);
	}

	public boolean dissolveGroup(String groupId) {
		return groupCoordinator.dissolveGroup(groupId, layers.values());
	}

	public boolean ungroupLayers(List<String> layerIds) {
		return groupCoordinator.ungroupLayers(layerIds, layers);
	}

	public boolean renameGroup(BuildLayerGroup group, String newName) {
		return groupCoordinator.renameGroup(group, newName);
	}

	public boolean isGroupNameTaken(String name, String excludeGroupId) {
		return groupCoordinator.isGroupNameTaken(name, excludeGroupId);
	}

	public void registerGroup(BuildLayerGroup group) {
		groupCoordinator.register(group);
	}

	// ── Selection (delegated to BuildLayerSelectionState) ────────────────────

	public Set<String> getSelectedLayerIds() {
		return selectionState.getSelectedLayerIds(layers, stageObjectSystem);
	}

	public @Nullable String getSelectionAnchorLayerId() {
		return selectionState.getSelectionAnchorLayerId(layers, stageObjectSystem);
	}

	public boolean isLayerSelected(String layerId) {
		return selectionState.isLayerSelected(layerId);
	}

	public void selectLayer(String layerId, boolean ctrl, boolean shift, List<String> displayOrder) {
		selectionState.selectLayer(layerId, ctrl, shift, displayOrder, layers);
	}

	/** Replace selection with a single layer (e.g. after create/merge). */
	public void setSelectionTo(String layerId) {
		selectionState.setSelectionTo(layerId, layers);
	}

	public void removeFromSelection(String layerId) {
		selectionState.removeLayer(layerId);
	}

	public void clearSelection() {
		selectionState.clear();
	}

	public Set<String> getSelectedStandaloneStageObjectIds() {
		return selectionState.getSelectedStandaloneStageObjectIds(layers, stageObjectSystem);
	}

	public boolean isStandaloneStageObjectSelected(String stageObjectId) {
		return selectionState.isStandaloneStageObjectSelected(stageObjectId);
	}

	public void selectStandaloneStageObject(
		String stageObjectId,
		boolean ctrl,
		boolean shift,
		List<String> displayOrder
	) {
		selectionState.selectStandaloneStageObject(stageObjectId, ctrl, shift, displayOrder, stageObjectSystem);
	}

	/**
	 * RuntimeStageObject ids for currently selected layers — preferred targets for
	 * {@code AnimationDropTargetResolver} (Preset + Target + Time).
	 */
	public List<String> getSelectedStageObjectIds() {
		return selectionState.getSelectedStageObjectIds(layers, stageObjectSystem);
	}

	// ── Layer queries & lifecycle ────────────────────────────────────────────

	public BuildLayer getByClipId(String clipId) {
		if (clipId == null || clipId.isBlank()) {
			return null;
		}
		for (BuildLayer layer : layers.values()) {
			if (clipId.equals(layer.getBoundClipId())) {
				return layer;
			}
		}
		return null;
	}

	public @Nullable BuildLayer findLayerOwningStageObject(String stageObjectId) {
		if (stageObjectId == null || stageObjectId.isBlank()) {
			return null;
		}
		for (BuildLayer layer : layers.values()) {
			if (stageObjectId.equals(layer.getStageObjectId())) {
				return layer;
			}
		}
		return null;
	}

	/**
	 * 为已有 StageObject 附加 Build / Reveal 能力（捕获方块并隐藏）。
	 * <p>任一非空方块已被其它图层占用时整体拒绝，避免部分重叠时窃取属主并隐藏异层方块。
	 */
	public @Nullable BuildLayer attachBuildReveal(RuntimeStageObject stageObject, @Nullable String preferredLayerName) {
		if (stageObject == null || findLayerOwningStageObject(stageObject.getId()) != null) {
			return null;
		}
		List<BlockPos> blocks = stageObject.getBlocks();
		if (blocks == null || blocks.isEmpty()) {
			return null;
		}
		List<BlockPos> available = new ArrayList<>(blocks.size());
		for (BlockPos pos : blocks) {
			if (pos == null) {
				continue;
			}
			if (isBlockClaimed(pos)) {
				// Partial overlap: refuse entirely rather than steal claimed cells.
				return null;
			}
			available.add(pos.toImmutable());
		}
		if (available.isEmpty()) {
			return null;
		}

		String layerName = uniqueLayerName(
			preferredLayerName != null && !preferredLayerName.isBlank() ? preferredLayerName : stageObject.getName()
		);
		String id = uniqueLayerId(layerName);

		Map<BlockPos, BlockState> initialCapture = new LinkedHashMap<>();
		Map<BlockPos, NbtCompound> initialNbt = new LinkedHashMap<>();
		World world = currentWorld();
		if (world != null) {
			BuildLayerWorldSyncService.snapshotBlocksFromWorld(available, world, initialCapture, initialNbt);
		}

		BuildLayer layer = new BuildLayer(
			id, layerName, stageObject, LayerVisibilityState.FREE_HIDDEN, initialCapture, initialNbt, null);
		layers.put(id, layer);
		claimBlocks(layer);
		bumpContentRevision();
		if (world != null) {
			worldSyncService.applyHiddenBlocks(layer, world);
		}
		return layer;
	}

	/** 撤销「附加 BuildLayer」时使用：保留 StageObject，仅移除图层包装。 */
	public boolean removeLayerKeepStageObject(BuildLayer layer, @Nullable World world) {
		return removeLayerInternal(layer, world, true);
	}

	public BuildLayer createFromSelection(String name, List<BlockPos> blocks) {
		if (blocks == null || blocks.isEmpty()) {
			return null;
		}
		List<BlockPos> available = filterUnclaimedBlocks(blocks);
		if (available.isEmpty()) {
			return null;
		}

		String layerName = uniqueLayerName(name);
		String id = uniqueLayerId(layerName);
		String stageId = id + "_stage";
		RuntimeStageObject stageObject = StageObjectSystem.fromSelectionSnapshot(
			stageId, layerName, available, GroupSortingStrategy.SEQUENTIAL, 0.0);
		stageObjectSystem.register(stageObject);

		Map<BlockPos, BlockState> initialCapture = new LinkedHashMap<>();
		Map<BlockPos, NbtCompound> initialNbt = new LinkedHashMap<>();
		World world = currentWorld();
		if (world != null) {
			BuildLayerWorldSyncService.snapshotBlocksFromWorld(available, world, initialCapture, initialNbt);
		}

		BuildLayer layer = new BuildLayer(
			id, layerName, stageObject, LayerVisibilityState.FREE_HIDDEN, initialCapture, initialNbt, null);
		layers.put(id, layer);
		claimBlocks(layer);
		bumpContentRevision();
		if (world != null) {
			worldSyncService.applyHiddenBlocks(layer, world);
		}
		return layer;
	}

	/** 选区中已被任意图层占用的方块数量。 */
	public int countClaimedBlocks(List<BlockPos> blocks) {
		if (blocks == null || blocks.isEmpty()) {
			return 0;
		}
		int count = 0;
		for (BlockPos pos : blocks) {
			if (isBlockClaimed(pos)) {
				count++;
			}
		}
		return count;
	}

	public boolean isBlockClaimed(BlockPos pos) {
		return pos != null && blockOwnerByPos.containsKey(pos.toImmutable());
	}

	public BuildLayer getLayerOwningBlock(BlockPos pos) {
		if (pos == null) {
			return null;
		}
		String layerId = blockOwnerByPos.get(pos.toImmutable());
		return layerId != null ? layers.get(layerId) : null;
	}

	public List<BlockPos> filterUnclaimedBlocks(List<BlockPos> blocks) {
		if (blocks == null || blocks.isEmpty()) {
			return List.of();
		}
		List<BlockPos> out = new ArrayList<>(blocks.size());
		for (BlockPos pos : blocks) {
			if (pos == null || isBlockClaimed(pos)) {
				continue;
			}
			out.add(pos.toImmutable());
		}
		return out;
	}

	public boolean renameLayer(BuildLayer layer, String newName) {
		if (layer == null || newName == null || newName.isBlank()) {
			return false;
		}
		String trimmed = newName.trim();
		if (trimmed.equals(layer.getName())) {
			return true;
		}
		if (isNameTaken(trimmed, layer.getId())) {
			return false;
		}
		layer.setName(trimmed);
		return true;
	}

	public boolean isNameTaken(String name, String excludeLayerId) {
		if (name == null || name.isBlank()) {
			return true;
		}
		String trimmed = name.trim();
		for (BuildLayer layer : layers.values()) {
			if (excludeLayerId != null && excludeLayerId.equals(layer.getId())) {
				continue;
			}
			if (layer.getName().equalsIgnoreCase(trimmed)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Re-register a previously snapshotted layer. Refuses to overwrite a different instance
	 * with the same id (BB-235).
	 *
	 * @return {@code true} when the layer is registered as {@code layer}
	 */
		public boolean registerRestored(BuildLayer layer) {
			if (layer == null) {
				return false;
			}
			BuildLayer existing = layers.get(layer.getId());
			if (existing != null && existing != layer) {
				return false;
			}
			RuntimeStageObject stageObject = layer.getStageObject();
			if (stageObject != null) {
				RuntimeStageObject registered = stageObjectSystem.get(stageObject.getId());
				if (registered != null && registered != stageObject) {
					return false;
				}
				BuildLayer stageOwner = findLayerOwningStageObject(stageObject.getId());
				if (stageOwner != null && stageOwner != layer && stageOwner != existing) {
					return false;
				}
			}
			if (!canClaimBlocksFor(layer)) {
				return false;
			}
			worldSyncService.clearConfirmation();
			layers.put(layer.getId(), layer);
			if (stageObject != null && !stageObjectSystem.register(stageObject)) {
				if (existing == null) {
					layers.remove(layer.getId());
				}
				return false;
			}
			claimBlocks(layer);
			bumpContentRevision();
			return true;
		}

		/**
		 * Drop a just-restored layer wrapper without removing its StageObject (BB-242).
		 * Used when Attach redo registers the layer then fails hide.
		 */
		public void discardRestoredKeepStageObject(@Nullable BuildLayer layer) {
			if (layer == null) {
				return;
			}
			BuildLayer registered = layers.get(layer.getId());
			if (registered != null && registered != layer) {
				return;
			}
			finishRemoveLayer(layer, true);
		}

		/** {@code true} when every block is free or already owned by {@code layer}. */
		private boolean canClaimBlocksFor(BuildLayer layer) {
			if (layer == null || layer.getStageObject() == null) {
				return true;
			}
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos == null) {
					continue;
				}
				String owner = blockOwnerByPos.get(pos.toImmutable());
				if (owner != null && !owner.equals(layer.getId())) {
					return false;
				}
			}
			return true;
		}

	public boolean deleteLayer(BuildLayer layer, @Nullable World world) {
		return removeLayerInternal(layer, world, false);
	}

	/** True while a FREE_HIDDEN delete is waiting or ready to commit (BB-204 / BB-216). */
	public boolean isDeletePending(@Nullable String layerId) {
		if (layerId == null) {
			return false;
		}
		PendingDelete pending = pendingDeletes.get(layerId);
		return pending != null
			&& (pending.state == PendingDeleteState.RESTORING || pending.state == PendingDeleteState.READY);
	}

	/** {@code true} when restore finished and {@link #commitPendingDelete} may run (BB-231). */
	public boolean isPendingDeleteReady(@Nullable String layerId) {
		PendingDelete pending = layerId != null ? pendingDeletes.get(layerId) : null;
		return pending != null && pending.state == PendingDeleteState.READY;
	}

	public @Nullable PendingDelete pendingDelete(@Nullable String layerId) {
		return layerId != null ? pendingDeletes.get(layerId) : null;
	}

	/**
	 * Register the sole settle listener for a pending delete-after-restore (BB-204 / BB-220).
	 * {@code success} means world restore finished and {@link #commitPendingDelete} may run —
	 * the layer is still registered until that commit (BB-216).
	 * Replaces any previous listener for this layer id.
	 */
	public void onDeleteSettled(@Nullable String layerId, @Nullable Consumer<Boolean> listener) {
		if (layerId == null || layerId.isBlank() || listener == null) {
			return;
		}
		PendingDelete pending = pendingDeletes.get(layerId);
		if (pending == null) {
			return;
		}
		pending.settleListener = listener;
		if (pending.state == PendingDeleteState.READY) {
			pending.settleListener = null;
			listener.accept(true);
		} else if (pending.state == PendingDeleteState.FAILED) {
			pendingDeletes.remove(layerId, pending);
			listener.accept(false);
		}
	}

	/**
	 * Bind a settle listener only when a pending delete has no owner yet (BB-220).
	 * Used when tests arm restore-delete via {@link #queueHiddenLayerDeleteForTests}.
	 *
	 * @return {@code true} when this listener became the sole owner
	 */
	public boolean tryBindDeleteSettledListener(
		@Nullable String layerId,
		@Nullable Consumer<Boolean> listener
	) {
		if (layerId == null || layerId.isBlank() || listener == null) {
			return false;
		}
		PendingDelete pending = pendingDeletes.get(layerId);
		if (pending == null) {
			return false;
		}
		if (pending.settleListener != null) {
			return false;
		}
		pending.settleListener = listener;
		if (pending.state == PendingDeleteState.READY) {
			pending.settleListener = null;
			listener.accept(true);
		}
		return true;
	}

	/**
	 * Final remove after restore readiness and a validated history commit (BB-216 / BB-231).
	 * Only {@link PendingDeleteState#READY} may commit — never RESTORING.
	 *
	 * @return {@code true} when the layer was removed
	 */
	public boolean commitPendingDelete(@Nullable String layerId) {
		if (layerId == null || layerId.isBlank()) {
			return false;
		}
		PendingDelete pending = pendingDeletes.get(layerId);
		if (pending == null) {
			return false;
		}
		if (!isPendingDeleteSessionCurrent(pending)) {
			cancelPendingDelete(layerId);
			return false;
		}
		if (pending.state != PendingDeleteState.READY) {
			return false;
		}
		BuildLayer layer = layers.get(layerId);
		if (layer == null || layer != pending.layer) {
			cancelPendingDelete(layerId);
			return false;
		}
		pending.state = PendingDeleteState.COMMITTED;
		pendingDeletes.remove(layerId, pending);
		return finishRemoveLayer(layer, pending.keepStageObject);
	}

	/** Drop a pending delete arm without removing the layer (history refused / restore failed). */
	public void cancelPendingDelete(@Nullable String layerId) {
		if (layerId == null || layerId.isBlank()) {
			return;
		}
		PendingDelete pending = pendingDeletes.remove(layerId);
		if (pending != null) {
			pending.state = PendingDeleteState.CANCELLED;
			pending.settleListener = null;
		}
	}

	/** Cancel every pending delete — project switch drops old-session commit duty (BB-228). */
	public void cancelAllPendingDeletes() {
		for (PendingDelete pending : pendingDeletes.values()) {
			pending.state = PendingDeleteState.CANCELLED;
			pending.settleListener = null;
		}
		pendingDeletes.clear();
	}

	private PendingDelete armPendingDelete(BuildLayer layer, boolean keepStageObject) {
		long session = com.beatblock.timeline.project.ProjectSessionState.get().sessionGeneration();
		PendingDelete pending = new PendingDelete(
			pendingDeleteOpSeq.incrementAndGet(),
			layer.getId(),
			layer,
			keepStageObject,
			session
		);
		pendingDeletes.put(layer.getId(), pending);
		return pending;
	}

	private boolean isPendingDeleteSessionCurrent(PendingDelete pending) {
		return pending.sessionGeneration
			== com.beatblock.timeline.project.ProjectSessionState.get().sessionGeneration();
	}

	/**
	 * Test hook: queue delete-after-restore without Minecraft world writes (BB-204).
	 * Pair with {@link #installOpenLayerRestoreTaskForTests} + {@link #forceSettleLayerRestoreForTests}.
	 * Settle only signals readiness — call {@link #commitPendingDelete} to remove (BB-216).
	 */
	public boolean queueHiddenLayerDeleteForTests(@Nullable BuildLayer layer, boolean keepStageObject) {
		if (layer == null || !layer.canDelete()) {
			return false;
		}
		if (layer.getState() != LayerVisibilityState.FREE_HIDDEN) {
			return false;
		}
		if (pendingDeletes.containsKey(layer.getId())) {
			return false;
		}
		armPendingDelete(layer, keepStageObject);
		return true;
	}

	public boolean forceSettleLayerRestoreForTests(@Nullable BuildLayer layer, boolean success) {
		return worldSyncService.forceSettleLayerRestoreForTests(layer, success);
	}

	/**
	 * Test hook: replace the registered instance for {@code replacement.getId()} while an armed
	 * {@link PendingDelete} still references the prior instance (BB-235 identity guard).
	 */
	public boolean replaceLayerInstanceKeepingPendingForTests(@Nullable BuildLayer replacement) {
		if (replacement == null || replacement.getId() == null || replacement.getId().isBlank()) {
			return false;
		}
		PendingDelete pending = pendingDeletes.get(replacement.getId());
		if (pending == null || pending.layer == replacement) {
			return false;
		}
		BuildLayer current = layers.get(replacement.getId());
		if (current == null || current != pending.layer) {
			return false;
		}
		releaseBlocks(current);
		layers.put(replacement.getId(), replacement);
		if (replacement.getStageObject() != null) {
			stageObjectSystem.register(replacement.getStageObject());
		}
		claimBlocks(replacement);
		bumpContentRevision();
		return true;
	}

	/**
	 * BB-204: FREE_HIDDEN must wait for restore confirmation before remove/release.
	 * {@code showLayer} returning false is never treated as delete success.
	 */
	private boolean removeLayerInternal(
		@Nullable BuildLayer layer,
		@Nullable World world,
		boolean keepStageObject
	) {
		if (layer == null || !layer.canDelete()) {
			return false;
		}
		if (layer.getState() != LayerVisibilityState.FREE_HIDDEN) {
			return finishRemoveLayer(layer, keepStageObject);
		}
		if (world == null
			|| !com.beatblock.client.AuthoritativeConstructionGate.allowsAuthoritativeWrites(world)) {
			if (world != null) {
				com.beatblock.client.AuthoritativeConstructionGate.notifyUnsupportedOnce();
			}
			return false;
		}
		String id = layer.getId();
		if (pendingDeletes.containsKey(id)) {
			return false;
		}
		PendingDelete pending = armPendingDelete(layer, keepStageObject);
		// Bypass public showLayer gate — restore is part of the pending-delete transaction.
		boolean alreadyVisible = worldSyncService.showLayer(layer, world);
		if (alreadyVisible || layer.getState() == LayerVisibilityState.FREE_VISIBLE) {
			pendingDeletes.remove(id, pending);
			pending.state = PendingDeleteState.COMMITTED;
			return finishRemoveLayer(layer, keepStageObject);
		}
		if (!worldSyncService.hasOpenLayerRestoreTaskForTests(id)) {
			pendingDeletes.remove(id, pending);
			pending.state = PendingDeleteState.CANCELLED;
			return false;
		}
		return false;
	}

	private boolean finishRemoveLayer(BuildLayer layer, boolean keepStageObject) {
		String id = layer.getId();
		pendingDeletes.remove(id);
		layers.remove(id);
		removeFromSelection(id);
		releaseBlocks(layer);
		if (!keepStageObject) {
			stageObjectSystem.remove(layer.getStageObjectId());
		}
		bumpContentRevision();
		return true;
	}

	/**
	 * Restore settle only advances RESTORING → READY (or FAILED). Final remove is
	 * {@link #commitPendingDelete} (BB-216 / BB-231).
	 */
	private void onLayerRestoreSettled(String layerId, boolean success) {
		PendingDelete pending = pendingDeletes.get(layerId);
		if (pending == null || pending.state != PendingDeleteState.RESTORING) {
			return;
		}
		if (!isPendingDeleteSessionCurrent(pending)) {
			cancelPendingDelete(layerId);
			return;
		}
		if (!success) {
			pending.state = PendingDeleteState.FAILED;
			Consumer<Boolean> listener = pending.settleListener;
			pending.settleListener = null;
			pendingDeletes.remove(layerId, pending);
			if (listener != null) {
				listener.accept(false);
			}
			return;
		}
		pending.state = PendingDeleteState.READY;
		Consumer<Boolean> listener = pending.settleListener;
		pending.settleListener = null;
		if (listener != null) {
			listener.accept(true);
		}
	}

	/** Outcome of a bind / transfer / restore attempt (BB-200 / BB-207). */
	public enum BindOutcome {
		OK,
		REJECTED_NULL,
		REJECTED_UNREGISTERED,
		REJECTED_LAYER_STATE,
		REJECTED_PENDING_DELETE,
		REJECTED_CLIP_ID,
		REJECTED_CLIP_MISSING,
		REJECTED_TRACK,
		REJECTED_DUPLICATE,
		REJECTED_STAGE_OBJECT,
		REJECTED_BINDING_EVENT
	}

	/**
	 * Binds {@code layer} to {@code clipId} without timeline validation.
	 * Prefer {@link #bindToClip(BuildLayer, String, Timeline)} when a timeline is available.
	 */
	public void bindToClip(BuildLayer layer, String clipId) {
		bindToClip(layer, clipId, null);
	}

	/**
	 * Authoritative bind entry (BB-186 / BB-200 / BB-207): rejects unregistered layers,
	 * missing StageObject, blank ids, incompatible tracks, missing clips, missing binding
	 * events (when {@code timeline} is provided), and duplicate clip bindings.
	 */
	public BindOutcome bindToClip(
		BuildLayer layer,
		String clipId,
		@Nullable Timeline timeline
	) {
		BindOutcome gate = validateBindingInvariants(
			layer, clipId, timeline, /*requireBindingEvent*/ timeline != null);
		if (gate != BindOutcome.OK) {
			return gate;
		}
		BuildLayer bound = Objects.requireNonNull(layer);
		if (isDeletePending(bound.getId())) {
			return BindOutcome.REJECTED_PENDING_DELETE;
		}
		if (!bound.canBindToTrack()) {
			return BindOutcome.REJECTED_LAYER_STATE;
		}
		bound.setBoundClipId(clipId);
		bound.setState(LayerVisibilityState.BOUND_TO_TRACK);
		bumpContentRevision();
		return BindOutcome.OK;
	}

	/**
	 * Moves an already-bound layer to another clip id (e.g. Split right half).
	 * Bumps content revision; does not require {@link BuildLayer#canBindToTrack()}.
	 */
	public BindOutcome transferBoundClip(
		BuildLayer layer,
		String newClipId,
		@Nullable Timeline timeline
	) {
		if (layer == null) {
			return BindOutcome.REJECTED_NULL;
		}
		if (layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
			return BindOutcome.REJECTED_LAYER_STATE;
		}
		BindOutcome gate = validateBindingInvariants(
			layer, newClipId, timeline, /*requireBindingEvent*/ timeline != null);
		if (gate != BindOutcome.OK) {
			return gate;
		}
		layer.setBoundClipId(newClipId);
		bumpContentRevision();
		return BindOutcome.OK;
	}

	public void unbindFromClip(BuildLayer layer) {
		if (layer == null) {
			return;
		}
		layer.setBoundClipId(null);
		if (layer.getState() == LayerVisibilityState.BOUND_TO_TRACK) {
			layer.setState(LayerVisibilityState.FREE_HIDDEN);
		}
		bumpContentRevision();
	}

	/**
	 * Persistence / undo restore without timeline (best-effort). Prefer
	 * {@link #restoreBinding(BuildLayer, String, LayerVisibilityState, Timeline)}.
	 */
	public void restoreBinding(BuildLayer layer, String clipId, LayerVisibilityState state) {
		restoreBinding(layer, clipId, state, null);
	}

	/**
	 * Shared restore path for undo, load, and AutoMap snapshots (BB-207).
	 * Bound restores share the same core invariants as bind/transfer.
	 */
	public BindOutcome restoreBinding(
		BuildLayer layer,
		String clipId,
		LayerVisibilityState state,
		@Nullable Timeline timeline
	) {
		if (layer == null) {
			return BindOutcome.REJECTED_NULL;
		}
		BuildLayer registered = get(layer.getId());
		if (registered == null || registered != layer) {
			return BindOutcome.REJECTED_UNREGISTERED;
		}
		LayerVisibilityState targetState = state != null ? state : LayerVisibilityState.FREE_HIDDEN;
		if (targetState == LayerVisibilityState.BOUND_TO_TRACK
			&& clipId != null && !clipId.isBlank()) {
			BindOutcome gate = validateBindingInvariants(
				layer, clipId, timeline, /*requireBindingEvent*/ timeline != null);
			if (gate != BindOutcome.OK) {
				return gate;
			}
		} else if (clipId != null && !clipId.isBlank()) {
			BuildLayer existing = getByClipId(clipId);
			if (existing != null && existing != layer) {
				return BindOutcome.REJECTED_DUPLICATE;
			}
		}
		layer.setBoundClipId(clipId);
		layer.setState(targetState);
		bumpContentRevision();
		return BindOutcome.OK;
	}

	/** Core invariants shared by bind, transfer, and bound restore (BB-207). */
	private BindOutcome validateBindingInvariants(
		BuildLayer layer,
		String clipId,
		@Nullable Timeline timeline,
		boolean requireBindingEvent
	) {
		if (layer == null) {
			return BindOutcome.REJECTED_NULL;
		}
		BuildLayer registered = get(layer.getId());
		if (registered == null || registered != layer) {
			return BindOutcome.REJECTED_UNREGISTERED;
		}
		if (clipId == null || clipId.isBlank()) {
			return BindOutcome.REJECTED_CLIP_ID;
		}
		String stageObjectId = layer.getStageObjectId();
		if (stageObjectId != null && !stageObjectId.isBlank()
			&& stageObjectSystem.get(stageObjectId) == null) {
			return BindOutcome.REJECTED_STAGE_OBJECT;
		}
		BuildLayer existing = getByClipId(clipId);
		if (existing != null && existing != layer) {
			return BindOutcome.REJECTED_DUPLICATE;
		}
		if (timeline != null) {
			Track track = findTrackContainingClip(timeline, clipId);
			if (track == null) {
				return BindOutcome.REJECTED_CLIP_MISSING;
			}
			if (!BuildLayerTrackSupport.isBuildLayerTrack(track)) {
				return BindOutcome.REJECTED_TRACK;
			}
			if (requireBindingEvent) {
				Clip clip = track.getClip(clipId);
				if (BuildLayerBindingSupport.findBindingEvent(clip, layer) == null) {
					return BindOutcome.REJECTED_BINDING_EVENT;
				}
			}
		}
		return BindOutcome.OK;
	}

	private static @Nullable Track findTrackContainingClip(Timeline timeline, String clipId) {
		if (timeline == null || clipId == null || clipId.isBlank()) {
			return null;
		}
		for (Track track : timeline.getTracks()) {
			if (track == null) continue;
			Clip clip = track.getClip(clipId);
			if (clip != null) {
				return track;
			}
		}
		return null;
	}

	public void clear() {
		worldSyncService.clearConfirmation();
		cancelAllPendingDeletes();
		clearSelection();
		// Drop StageObjects with the layers — otherwise load/registerRestored sees stale
		// same-id instances and refuses identity restore (BB-241).
		for (BuildLayer layer : new ArrayList<>(layers.values())) {
			releaseBlocks(layer);
			stageObjectSystem.remove(layer.getStageObjectId());
		}
		layers.clear();
		groupCoordinator.clear();
		blockOwnerByPos.clear();
		bumpContentRevision();
	}

	/** 删除全部图层并释放舞台对象与方块占用（用于切换世界/维度前卸载）。 */
	public void purgeAllLayers() {
		List<BuildLayer> snapshot = new ArrayList<>(layers.values());
		for (BuildLayer layer : snapshot) {
			dissolveLayer(layer);
		}
		clearSelection();
	}

	public BuildLayer mergeLayers(List<String> layerIds, String requestedName) {
		if (layerIds == null) {
			return null;
		}
		List<String> uniqueLayerIds = layerIds.stream().distinct().toList();
		if (uniqueLayerIds.size() < 2) {
			return null;
		}
		List<BuildLayer> sources = new ArrayList<>(uniqueLayerIds.size());
		for (String layerId : uniqueLayerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null || !layer.canDelete() || isDeletePending(layerId)) {
				return null;
			}
			sources.add(layer);
		}

		LayerVisibilityState state = sources.getFirst().getState();
		if (state == LayerVisibilityState.BOUND_TO_TRACK) {
			return null;
		}
		for (BuildLayer layer : sources) {
			if (layer.getState() != state) {
				return null;
			}
		}

		List<BlockPos> mergedBlocks = new ArrayList<>();
		Map<BlockPos, BlockState> mergedCapture = new LinkedHashMap<>();
		Map<BlockPos, NbtCompound> mergedNbt = new LinkedHashMap<>();
		String commonGroupId = sources.getFirst().getGroupId();
		boolean allInSameGroup = commonGroupId != null;
		int mergedColor = 0;
		for (BuildLayer layer : sources) {
			mergedBlocks.addAll(layer.getStageObject().getBlocks());
			mergedCapture.putAll(layer.getCapturedStates());
			mergedNbt.putAll(layer.getCapturedBlockEntityNbt());
			allInSameGroup &= Objects.equals(commonGroupId, layer.getGroupId());
			if (layer.getColorArgb() != 0) {
				mergedColor = layer.getColorArgb();
			}
		}

		BuildLayerGroup commonGroup = allInSameGroup ? groupCoordinator.get(commonGroupId) : null;
		for (BuildLayer layer : sources) {
			dissolveLayer(layer);
		}

		String baseName = requestedName != null && !requestedName.isBlank()
			? requestedName.trim()
			: sources.getFirst().getName() + "_merged";
		String layerName = uniqueLayerName(baseName);
		String id = uniqueLayerId(layerName);
		RuntimeStageObject stageObject = StageObjectSystem.fromSelectionSnapshot(
			id + "_stage", layerName, mergedBlocks, GroupSortingStrategy.SEQUENTIAL, 0.0);
		stageObjectSystem.register(stageObject);
		BuildLayer merged = new BuildLayer(id, layerName, stageObject, state, mergedCapture, mergedNbt, null);
		if (commonGroup != null) {
			groupCoordinator.putIfAbsent(commonGroupId, commonGroup);
			merged.setGroupId(commonGroupId);
		}
		merged.setColorArgb(mergedColor);
		layers.put(id, merged);
		claimBlocks(merged);
		bumpContentRevision();
		return merged;
	}

	public void dissolveLayer(BuildLayer layer) {
		if (layer == null) {
			return;
		}
		if (isDeletePending(layer.getId())) {
			return;
		}
		worldSyncService.clearConfirmation();
		String groupId = layer.getGroupId();
		String id = layer.getId();
		layers.remove(id);
		removeFromSelection(id);
		releaseBlocks(layer);
		stageObjectSystem.remove(layer.getStageObjectId());
		groupCoordinator.pruneIfEmpty(groupId, layers.values());
		bumpContentRevision();
	}

	// ── World synchronization (delegated to BuildLayerWorldSyncService) ──────

	public boolean hideLayer(BuildLayer layer, World world) {
		if (layer != null && isDeletePending(layer.getId())) {
			return false;
		}
		return worldSyncService.hideLayer(layer, world);
	}

	public boolean showLayer(BuildLayer layer, World world) {
		if (layer != null && isDeletePending(layer.getId())) {
			return false;
		}
		return worldSyncService.showLayer(layer, world);
	}

	/** Build a reviewable scope without reading chunks or mutating the world. */
	public @Nullable BuildLayerWorldWritePlan previewPersistedWorldState(World world) {
		return worldSyncService.previewPersistedWorldState(world, layers.values());
	}

	/** Bind automatic writes to the exact scope approved by the user. */
	public boolean confirmPersistedWorldState(World world, @Nullable BuildLayerWorldWritePlan preview) {
		return worldSyncService.confirmPersistedWorldState(world, preview, layers.values());
	}

	public void clearPersistedWorldStateConfirmation() {
		worldSyncService.clearConfirmation();
	}

	/** Apply only a previously confirmed, still-current scope. */
	public boolean applyPersistedWorldState(World world) {
		return worldSyncService.applyPersistedWorldState(world, layers.values(), this::getLayerOwningBlock);
	}

	/** 区块延迟加载后，仅重新应用已确认范围内的该区块隐藏方块。 */
	public void applyPersistedWorldStateForChunk(World world, int chunkX, int chunkZ) {
		worldSyncService.applyPersistedWorldStateForChunk(world, chunkX, chunkZ, this::getLayerOwningBlock);
	}

	/** Restore loaded blocks now and retain unloaded restorations across the document swap. */
	public CompletableFuture<Void> restoreHiddenLayersForProjectSwitch() {
		return worldSyncService.restoreHiddenLayersForProjectSwitch(currentWorld(), layers.values());
	}

	/** Re-hide the restored live document when the transactional swap itself fails. */
	public void reapplyHiddenLayersAfterFailedSwap() {
		worldSyncService.reapplyHiddenLayersAfterFailedSwap(currentWorld(), layers.values());
	}

	public boolean captureHiddenLayerStatesForChunk(World world, int chunkX, int chunkZ) {
		return worldSyncService.captureHiddenLayerStatesForChunk(world, chunkX, chunkZ, layers.values());
	}

	/**
	 * Test helper: mutate captures through the sync-service notify path (same as hide/chunk capture).
	 */
	public void applyCaptureMutationForTests(BuildLayer layer, Map<BlockPos, BlockState> captured) {
		worldSyncService.applyCaptureMutationForTests(layer, captured);
	}

	public void retryLayerWorldMutations(World world) {
		worldSyncService.retryLayerWorldMutations(world, layers.values());
	}

	public boolean needsLayerWorldRetry() {
		return worldSyncService.needsLayerWorldRetry();
	}

	public void discardLayerWorldMutations() {
		worldSyncService.discardLayerWorldMutations();
	}

	public void bindLayerWorldSession(long sessionId) {
		worldSyncService.bindWorldSession(sessionId, null);
	}

	public void bindLayerWorldSession(long sessionId, com.beatblock.client.WorldArchiveId archiveId) {
		worldSyncService.bindWorldSession(sessionId, archiveId);
	}

	/** Leave world: quarantine unresolved layer journals; never discard OriginalState (BB-053). */
	public void releaseLayerWorldSession() {
		cancelAllPendingDeletes();
		worldSyncService.releaseWorldSession();
	}

	public void unbindLayerWorldSession() {
		worldSyncService.unbindWorldSession();
	}

	/** Test hook: open layer restore task. */
	public boolean hasOpenLayerRestoreTaskForTests(String layerId) {
		return worldSyncService.hasOpenLayerRestoreTaskForTests(layerId);
	}

	/** Test hook: deferred snapshot restore map. */
	public int pendingSnapshotRestoreCountForTests() {
		return worldSyncService.pendingSnapshotRestoreCountForTests();
	}

	public void putPendingSnapshotForTests(
		net.minecraft.registry.RegistryKey<net.minecraft.world.World> dimension,
		net.minecraft.util.math.BlockPos pos,
		com.beatblock.client.TimelineWorldMutationJournal.OriginalState state
	) {
		worldSyncService.putPendingSnapshotForTests(dimension, pos, state);
	}

	public com.beatblock.client.TimelineWorldMutationJournal.OriginalState pendingSnapshotForTests(
		net.minecraft.registry.RegistryKey<net.minecraft.world.World> dimension,
		net.minecraft.util.math.BlockPos pos
	) {
		return worldSyncService.pendingSnapshotForTests(dimension, pos);
	}

	public boolean conditionalRemovePendingSnapshotForTests(
		net.minecraft.registry.RegistryKey<net.minecraft.world.World> dimension,
		net.minecraft.util.math.BlockPos pos,
		com.beatblock.client.TimelineWorldMutationJournal.OriginalState expectedIdentity,
		long expectedWorldSession
	) {
		return worldSyncService.conditionalRemovePendingSnapshotForTests(
			dimension, pos, expectedIdentity, expectedWorldSession);
	}

	public int quarantinedLayerBagCountForTests() {
		return worldSyncService.quarantinedLayerBagCountForTests();
	}

	public void installOpenLayerRestoreTaskForTests(
		String layerId,
		java.util.Set<net.minecraft.util.math.BlockPos> ownedPositions
	) {
		worldSyncService.installOpenLayerRestoreTaskForTests(layerId, ownedPositions);
	}

	public boolean trySettleLayerRestoreForTests(BuildLayer layer) {
		return worldSyncService.trySettleLayerRestoreForTests(layer);
	}

	// ── Internal helpers ─────────────────────────────────────────────────────

	private void claimBlocks(BuildLayer layer) {
		if (layer == null || layer.getStageObject() == null) {
			return;
		}
		List<BlockPos> newlyClaimed = new ArrayList<>();
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) {
				continue;
			}
			BlockPos immutable = pos.toImmutable();
			String previous = blockOwnerByPos.putIfAbsent(immutable, layer.getId());
			if (previous != null && !previous.equals(layer.getId())) {
				for (BlockPos claimed : newlyClaimed) {
					blockOwnerByPos.remove(claimed, layer.getId());
				}
				throw new IllegalStateException(
					"block already claimed by layer \"" + previous + "\" at " + immutable);
			}
			if (previous == null) {
				newlyClaimed.add(immutable);
			}
		}
	}

	private void releaseBlocks(BuildLayer layer) {
		if (layer == null || layer.getStageObject() == null) {
			return;
		}
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) {
				continue;
			}
			BlockPos immutable = pos.toImmutable();
			String owner = blockOwnerByPos.get(immutable);
			if (layer.getId().equals(owner)) {
				blockOwnerByPos.remove(immutable);
			}
		}
	}

	private String uniqueLayerName(String requestedName) {
		String base = requestedName != null && !requestedName.isBlank() ? requestedName.trim() : "layer";
		if (!isNameTaken(base, null)) {
			return base;
		}
		for (int i = 2; i < 10_000; i++) {
			String candidate = base + "_" + i;
			if (!isNameTaken(candidate, null)) {
				return candidate;
			}
		}
		return base + "_" + UUID.randomUUID().toString().substring(0, 4);
	}

	private String uniqueLayerId(String baseName) {
		String slug = baseName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
		if (slug.isBlank()) {
			slug = "layer";
		}
		String candidate = "layer_" + slug;
		if (!layers.containsKey(candidate)) {
			return candidate;
		}
		return candidate + "_" + UUID.randomUUID().toString().substring(0, 8);
	}

	public static World currentWorld() {
		MinecraftClient mc = MinecraftClient.getInstance();
		return mc != null ? mc.world : null;
	}
}
