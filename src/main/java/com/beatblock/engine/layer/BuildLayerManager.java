package com.beatblock.engine.layer;

import com.beatblock.client.BeatBlockAuthoritativeWorldMutator;
import com.beatblock.client.TimelineWorldMutationJournal;
import com.beatblock.engine.BlockControlExecutor;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 管理所有 {@link BuildLayer} 及其世界写入（隐藏/显示/释放）。
 */
public final class BuildLayerManager {

	private final StageObjectSystem stageObjectSystem;
	private final Map<String, BuildLayer> layers = new LinkedHashMap<>();
	private final Map<String, BuildLayerGroup> groups = new LinkedHashMap<>();
	/** 方块 → 所属图层 id，保证同一 BlockPos 只能归属一个图层。 */
	private final Map<BlockPos, String> blockOwnerByPos = new HashMap<>();
	/**
	 * UI layer selection (shared with Animation Library drop target resolution).
	 * Order is insertion/selection order; invalid ids are pruned on read.
	 */
	private final LinkedHashSet<String> selectedLayerIds = new LinkedHashSet<>();
	private String selectionAnchorLayerId;
	/** Standalone RuntimeStageObject ids (not owned by a BuildLayer). */
	private final LinkedHashSet<String> selectedStandaloneStageObjectIds = new LinkedHashSet<>();
	private String selectionAnchorStandaloneId;
	private @Nullable BuildLayerWorldWritePlan confirmedWorldWritePlan;
	private TimelineWorldMutationJournal layerWorldJournal = new TimelineWorldMutationJournal();
	private final List<TimelineWorldMutationJournal> restoringLayerWorldJournals = new ArrayList<>();
	private final Map<RestoreKey, TimelineWorldMutationJournal.OriginalState> pendingSnapshotRestores =
		new ConcurrentHashMap<>();

	private record RestoreKey(RegistryKey<World> dimension, BlockPos pos) {}

	public BuildLayerManager(StageObjectSystem stageObjectSystem) {
		this.stageObjectSystem = stageObjectSystem;
	}

	public StageObjectSystem getStageObjectSystem() {
		return stageObjectSystem;
	}

	public Collection<BuildLayer> getAll() {
		return List.copyOf(layers.values());
	}

	public Collection<BuildLayerGroup> getAllGroups() {
		return List.copyOf(groups.values());
	}

	public BuildLayerGroup getGroup(String groupId) {
		return groupId != null ? groups.get(groupId) : null;
	}

	public List<BuildLayer> getLayersInGroup(String groupId) {
		if (groupId == null || groupId.isBlank()) {
			return List.of();
		}
		List<BuildLayer> result = new ArrayList<>();
		for (BuildLayer layer : layers.values()) {
			if (groupId.equals(layer.getGroupId())) {
				result.add(layer);
			}
		}
		return result;
	}

	public List<BuildLayer> getUngroupedLayers() {
		List<BuildLayer> result = new ArrayList<>();
		for (BuildLayer layer : layers.values()) {
			if (layer.getGroupId() == null) {
				result.add(layer);
			}
		}
		return result;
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
		if (!java.util.Objects.equals(moving.getGroupId(), target.getGroupId())) {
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

	public BuildLayer get(String id) {
		return id != null ? layers.get(id) : null;
	}

	// ── Layer selection (preferred RuntimeStageObject targets for animation drops) ──

	public Set<String> getSelectedLayerIds() {
		pruneMissingSelection();
		return Set.copyOf(selectedLayerIds);
	}

	public @Nullable String getSelectionAnchorLayerId() {
		pruneMissingSelection();
		return selectionAnchorLayerId;
	}

	public boolean isLayerSelected(String layerId) {
		return layerId != null && selectedLayerIds.contains(layerId);
	}

	public void selectLayer(String layerId, boolean ctrl, boolean shift, List<String> displayOrder) {
		if (layerId == null || layerId.isBlank() || !layers.containsKey(layerId)) {
			return;
		}
		if (shift && selectionAnchorLayerId != null && displayOrder != null && !displayOrder.isEmpty()) {
			int anchorIndex = displayOrder.indexOf(selectionAnchorLayerId);
			int targetIndex = displayOrder.indexOf(layerId);
			if (anchorIndex >= 0 && targetIndex >= 0) {
				if (!ctrl) {
					selectedLayerIds.clear();
					selectedStandaloneStageObjectIds.clear();
					selectionAnchorStandaloneId = null;
				}
				int from = Math.min(anchorIndex, targetIndex);
				int to = Math.max(anchorIndex, targetIndex);
				for (int i = from; i <= to; i++) {
					String id = displayOrder.get(i);
					if (id != null && layers.containsKey(id)) {
						selectedLayerIds.add(id);
					}
				}
				return;
			}
		}
		if (!ctrl && !shift) {
			selectedLayerIds.clear();
			selectedStandaloneStageObjectIds.clear();
			selectionAnchorStandaloneId = null;
		}
		if (ctrl && selectedLayerIds.contains(layerId)) {
			selectedLayerIds.remove(layerId);
		} else {
			selectedLayerIds.add(layerId);
		}
		selectionAnchorLayerId = layerId;
	}

	/** Replace selection with a single layer (e.g. after create/merge). */
	public void setSelectionTo(String layerId) {
		selectedLayerIds.clear();
		selectedStandaloneStageObjectIds.clear();
		selectionAnchorLayerId = null;
		selectionAnchorStandaloneId = null;
		if (layerId != null && layers.containsKey(layerId)) {
			selectedLayerIds.add(layerId);
			selectionAnchorLayerId = layerId;
		}
	}

	public void removeFromSelection(String layerId) {
		if (layerId == null) return;
		selectedLayerIds.remove(layerId);
		if (layerId.equals(selectionAnchorLayerId)) {
			selectionAnchorLayerId = selectedLayerIds.isEmpty() ? null : selectedLayerIds.getFirst();
		}
	}

	public void clearSelection() {
		selectedLayerIds.clear();
		selectionAnchorLayerId = null;
		selectedStandaloneStageObjectIds.clear();
		selectionAnchorStandaloneId = null;
	}

	public Set<String> getSelectedStandaloneStageObjectIds() {
		pruneMissingSelection();
		return Set.copyOf(selectedStandaloneStageObjectIds);
	}

	public boolean isStandaloneStageObjectSelected(String stageObjectId) {
		return stageObjectId != null && selectedStandaloneStageObjectIds.contains(stageObjectId);
	}

	public void selectStandaloneStageObject(
		String stageObjectId,
		boolean ctrl,
		boolean shift,
		List<String> displayOrder
	) {
		if (stageObjectId == null || stageObjectId.isBlank() || stageObjectSystem.get(stageObjectId) == null) {
			return;
		}
		if (shift && selectionAnchorStandaloneId != null && displayOrder != null && !displayOrder.isEmpty()) {
			int anchorIndex = displayOrder.indexOf(selectionAnchorStandaloneId);
			int targetIndex = displayOrder.indexOf(stageObjectId);
			if (anchorIndex >= 0 && targetIndex >= 0) {
				if (!ctrl) {
					selectedStandaloneStageObjectIds.clear();
					selectedLayerIds.clear();
					selectionAnchorLayerId = null;
				}
				int from = Math.min(anchorIndex, targetIndex);
				int to = Math.max(anchorIndex, targetIndex);
				for (int i = from; i <= to; i++) {
					String id = displayOrder.get(i);
					if (id != null && stageObjectSystem.get(id) != null) {
						selectedStandaloneStageObjectIds.add(id);
					}
				}
				return;
			}
		}
		if (!ctrl && !shift) {
			selectedStandaloneStageObjectIds.clear();
			selectedLayerIds.clear();
			selectionAnchorLayerId = null;
		}
		if (ctrl && selectedStandaloneStageObjectIds.contains(stageObjectId)) {
			selectedStandaloneStageObjectIds.remove(stageObjectId);
		} else {
			selectedStandaloneStageObjectIds.add(stageObjectId);
		}
		selectionAnchorStandaloneId = stageObjectId;
	}

	/**
	 * RuntimeStageObject ids for currently selected layers — preferred targets for
	 * {@code AnimationDropTargetResolver} (Preset + Target + Time).
	 */
	public List<String> getSelectedStageObjectIds() {
		pruneMissingSelection();
		LinkedHashSet<String> stageIds = new LinkedHashSet<>();
		for (String layerId : selectedLayerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null) continue;
			String stageId = layer.getStageObjectId();
			if (stageId != null && !stageId.isBlank()) {
				stageIds.add(stageId);
			}
		}
		for (String stageObjectId : selectedStandaloneStageObjectIds) {
			if (stageObjectSystem.get(stageObjectId) != null) {
				stageIds.add(stageObjectId);
			}
		}
		return new ArrayList<>(stageIds);
	}

	private void pruneMissingSelection() {
		selectedLayerIds.removeIf(id -> id == null || !layers.containsKey(id));
		if (selectionAnchorLayerId != null && !layers.containsKey(selectionAnchorLayerId)) {
			selectionAnchorLayerId = selectedLayerIds.isEmpty() ? null : selectedLayerIds.getFirst();
		}
		selectedStandaloneStageObjectIds.removeIf(id -> id == null || stageObjectSystem.get(id) == null);
		if (selectionAnchorStandaloneId != null && stageObjectSystem.get(selectionAnchorStandaloneId) == null) {
			selectionAnchorStandaloneId = selectedStandaloneStageObjectIds.isEmpty()
				? null : selectedStandaloneStageObjectIds.getFirst();
		}
	}

	public BuildLayer getByClipId(String clipId) {
		if (clipId == null || clipId.isBlank()) return null;
		for (BuildLayer layer : layers.values()) {
			if (clipId.equals(layer.getBoundClipId())) return layer;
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
	 */
	public @Nullable BuildLayer attachBuildReveal(RuntimeStageObject stageObject, @Nullable String preferredLayerName) {
		if (stageObject == null || findLayerOwningStageObject(stageObject.getId()) != null) {
			return null;
		}
		List<BlockPos> blocks = stageObject.getBlocks();
		List<BlockPos> available = filterUnclaimedBlocks(blocks);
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
			snapshotBlocksFromWorld(available, world, initialCapture, initialNbt);
		}

		BuildLayer layer = new BuildLayer(
			id, layerName, stageObject, LayerVisibilityState.FREE_HIDDEN, initialCapture, initialNbt, null);
		layers.put(id, layer);
		claimBlocks(layer);
		if (world != null) {
			applyHiddenBlocks(layer, world);
		}
		return layer;
	}

	/** 撤销「附加 BuildLayer」时使用：保留 StageObject，仅移除图层包装。 */
	public boolean removeLayerKeepStageObject(BuildLayer layer, @Nullable World world) {
		if (layer == null) {
			return false;
		}
		if (layer.getState() == LayerVisibilityState.FREE_HIDDEN && world != null) {
			showLayer(layer, world);
		}
		String id = layer.getId();
		layers.remove(id);
		removeFromSelection(id);
		releaseBlocks(layer);
		return true;
	}

	public BuildLayer createFromSelection(String name, List<BlockPos> blocks) {
		if (blocks == null || blocks.isEmpty()) return null;
		List<BlockPos> available = filterUnclaimedBlocks(blocks);
		if (available.isEmpty()) return null;

		String layerName = uniqueLayerName(name);
		String id = uniqueLayerId(layerName);
		String stageId = id + "_stage";
		RuntimeStageObject stageObject = StageObjectSystem.fromSelectionSnapshot(
			stageId, layerName, available, com.beatblock.engine.GroupSortingStrategy.SEQUENTIAL, 0.0);
		stageObjectSystem.register(stageObject);

		Map<BlockPos, BlockState> initialCapture = new LinkedHashMap<>();
		Map<BlockPos, NbtCompound> initialNbt = new LinkedHashMap<>();
		World world = currentWorld();
		if (world != null) {
			snapshotBlocksFromWorld(available, world, initialCapture, initialNbt);
		}

		BuildLayer layer = new BuildLayer(
			id, layerName, stageObject, LayerVisibilityState.FREE_HIDDEN, initialCapture, initialNbt, null);
		layers.put(id, layer);
		claimBlocks(layer);
		if (world != null) {
			applyHiddenBlocks(layer, world);
		}
		return layer;
	}

	/** 选区中已被任意图层占用的方块数量。 */
	public int countClaimedBlocks(List<BlockPos> blocks) {
		if (blocks == null || blocks.isEmpty()) return 0;
		int count = 0;
		for (BlockPos pos : blocks) {
			if (isBlockClaimed(pos)) count++;
		}
		return count;
	}

	public boolean isBlockClaimed(BlockPos pos) {
		if (pos == null) return false;
		return blockOwnerByPos.containsKey(pos.toImmutable());
	}

	public BuildLayer getLayerOwningBlock(BlockPos pos) {
		if (pos == null) return null;
		String layerId = blockOwnerByPos.get(pos.toImmutable());
		return layerId != null ? layers.get(layerId) : null;
	}

	public List<BlockPos> filterUnclaimedBlocks(List<BlockPos> blocks) {
		if (blocks == null || blocks.isEmpty()) return List.of();
		List<BlockPos> out = new ArrayList<>(blocks.size());
		for (BlockPos pos : blocks) {
			if (pos == null || isBlockClaimed(pos)) continue;
			out.add(pos.toImmutable());
		}
		return out;
	}

	public boolean renameLayer(BuildLayer layer, String newName) {
		if (layer == null || newName == null || newName.isBlank()) return false;
		String trimmed = newName.trim();
		if (trimmed.equals(layer.getName())) return true;
		if (isNameTaken(trimmed, layer.getId())) return false;
		layer.setName(trimmed);
		return true;
	}

	public boolean isNameTaken(String name, String excludeLayerId) {
		if (name == null || name.isBlank()) return true;
		for (BuildLayer layer : layers.values()) {
			if (excludeLayerId != null && excludeLayerId.equals(layer.getId())) continue;
			if (layer.getName().equalsIgnoreCase(name.trim())) return true;
		}
		return false;
	}

	public void registerRestored(BuildLayer layer) {
		if (layer == null) return;
		confirmedWorldWritePlan = null;
		layers.put(layer.getId(), layer);
		if (layer.getStageObject() != null) {
			stageObjectSystem.register(layer.getStageObject());
		}
		claimBlocks(layer);
	}

	public boolean hideLayer(BuildLayer layer, World world) {
		if (layer == null || world == null || !layer.canToggleVisibility()) return false;
		if (layer.getState() == LayerVisibilityState.FREE_HIDDEN) return true;

		Map<BlockPos, BlockState> captured = new LinkedHashMap<>(layer.getCapturedStates());
		Map<BlockPos, NbtCompound> capturedNbt = new LinkedHashMap<>(layer.getCapturedBlockEntityNbt());
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) continue;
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
		layer.setState(LayerVisibilityState.FREE_HIDDEN);
		applyLayerMutations(world, mutations);
		return true;
	}

	public boolean showLayer(BuildLayer layer, World world) {
		if (layer == null || world == null || !layer.canToggleVisibility()) return false;
		if (layer.getState() == LayerVisibilityState.FREE_VISIBLE) return true;

		List<BlockPos> positions = new ArrayList<>();
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots = new LinkedHashMap<>();
		Map<BlockPos, NbtCompound> capturedNbt = layer.getCapturedBlockEntityNbt();
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) continue;
			BlockPos immutable = pos.toImmutable();
			positions.add(immutable);
			if (isPositionTracked(world.getRegistryKey(), immutable)) continue;
			BlockState target = layer.getCapturedStates().get(immutable);
			if (target != null) {
				snapshots.put(immutable, new TimelineWorldMutationJournal.OriginalState(
					target, capturedNbt.get(immutable)));
			}
		}
		layer.setState(LayerVisibilityState.FREE_VISIBLE);
		List<CompletableFuture<Void>> restores = new ArrayList<>();
		restores.add(BeatBlockAuthoritativeWorldMutator.restoreJournalPositionsAsync(
			layerWorldJournal, world, positions));
		restores.add(restoreLayerSnapshots(world, snapshots));
		CompletableFuture.allOf(restores.toArray(CompletableFuture[]::new));
		return true;
	}

	public boolean deleteLayer(BuildLayer layer, World world) {
		if (layer == null || !layer.canDelete()) return false;
		if (layer.getState() == LayerVisibilityState.FREE_HIDDEN && world != null) {
			showLayer(layer, world);
		}
		String id = layer.getId();
		layers.remove(id);
		removeFromSelection(id);
		releaseBlocks(layer);
		stageObjectSystem.remove(layer.getStageObjectId());
		return true;
	}

	public void bindToClip(BuildLayer layer, String clipId) {
		if (layer == null || !layer.canBindToTrack()) return;
		layer.setBoundClipId(clipId);
		layer.setState(LayerVisibilityState.BOUND_TO_TRACK);
	}

	public void unbindFromClip(BuildLayer layer) {
		if (layer == null) return;
		layer.setBoundClipId(null);
		if (layer.getState() == LayerVisibilityState.BOUND_TO_TRACK) {
			layer.setState(LayerVisibilityState.FREE_HIDDEN);
		}
	}

	public void restoreBinding(BuildLayer layer, String clipId, LayerVisibilityState state) {
		if (layer == null) return;
		layer.setBoundClipId(clipId);
		layer.setState(state != null ? state : LayerVisibilityState.FREE_HIDDEN);
	}

	public void clear() {
		confirmedWorldWritePlan = null;
		layers.clear();
		groups.clear();
		blockOwnerByPos.clear();
	}

	/** 删除全部图层并释放舞台对象与方块占用（用于切换世界/维度前卸载）。 */
	public void purgeAllLayers() {
		List<BuildLayer> snapshot = new ArrayList<>(layers.values());
		for (BuildLayer layer : snapshot) {
			dissolveLayer(layer);
		}
		clearSelection();
	}

	public BuildLayerGroup createGroup(String name, List<String> layerIds) {
		if (layerIds == null) {
			return null;
		}
		List<String> uniqueLayerIds = layerIds.stream().distinct().toList();
		if (uniqueLayerIds.isEmpty()) return null;
		List<BuildLayer> members = new ArrayList<>();
		Set<String> previousGroupIds = new HashSet<>();
		for (String layerId : uniqueLayerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null) {
				return null;
			}
			members.add(layer);
			if (layer.getGroupId() != null) previousGroupIds.add(layer.getGroupId());
		}
		String groupName = name != null && !name.isBlank() ? name.trim() : "group";
		String groupId = uniqueGroupId(groupName);
		BuildLayerGroup group = new BuildLayerGroup(groupId, groupName, 0);
		groups.put(groupId, group);
		for (BuildLayer layer : members) {
			layer.setGroupId(groupId);
		}
		removeEmptyGroups(previousGroupIds);
		return group;
	}

	public boolean dissolveGroup(String groupId) {
		if (groupId == null || !groups.containsKey(groupId)) {
			return false;
		}
		groups.remove(groupId);
		for (BuildLayer layer : layers.values()) {
			if (groupId.equals(layer.getGroupId())) {
				layer.setGroupId(null);
			}
		}
		return true;
	}

	public boolean ungroupLayers(List<String> layerIds) {
		if (layerIds == null || layerIds.isEmpty()) {
			return false;
		}
		Set<String> affectedGroups = new HashSet<>();
		for (String layerId : layerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null || layer.getGroupId() == null) {
				continue;
			}
			affectedGroups.add(layer.getGroupId());
			layer.setGroupId(null);
		}
		for (String groupId : affectedGroups) {
			boolean anyLeft = layers.values().stream().anyMatch(layer -> groupId.equals(layer.getGroupId()));
			if (!anyLeft) {
				groups.remove(groupId);
			}
		}
		return true;
	}

	public boolean renameGroup(BuildLayerGroup group, String newName) {
		if (group == null || newName == null || newName.isBlank()) {
			return false;
		}
		String trimmed = newName.trim();
		if (trimmed.equals(group.getName())) {
			return true;
		}
		if (isGroupNameTaken(trimmed, group.getId())) {
			return false;
		}
		group.setName(trimmed);
		return true;
	}

	public boolean isGroupNameTaken(String name, String excludeGroupId) {
		if (name == null || name.isBlank()) {
			return true;
		}
		for (BuildLayerGroup group : groups.values()) {
			if (excludeGroupId != null && excludeGroupId.equals(group.getId())) {
				continue;
			}
			if (group.getName().equalsIgnoreCase(name.trim())) {
				return true;
			}
		}
		return false;
	}

	public BuildLayer mergeLayers(List<String> layerIds, String requestedName) {
		if (layerIds == null) {
			return null;
		}
		List<String> uniqueLayerIds = layerIds.stream().distinct().toList();
		if (uniqueLayerIds.size() < 2) return null;
		List<BuildLayer> sources = new ArrayList<>(uniqueLayerIds.size());
		for (String layerId : uniqueLayerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null || !layer.canDelete()) {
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
			allInSameGroup &= java.util.Objects.equals(commonGroupId, layer.getGroupId());
			if (layer.getColorArgb() != 0) {
				mergedColor = layer.getColorArgb();
			}
		}

		BuildLayerGroup commonGroup = allInSameGroup ? groups.get(commonGroupId) : null;
		for (BuildLayer layer : sources) {
			dissolveLayer(layer);
		}

		String baseName = requestedName != null && !requestedName.isBlank()
			? requestedName.trim()
			: sources.getFirst().getName() + "_merged";
		String layerName = uniqueLayerName(baseName);
		String id = uniqueLayerId(layerName);
		RuntimeStageObject stageObject = StageObjectSystem.fromSelectionSnapshot(
			id + "_stage", layerName, mergedBlocks, com.beatblock.engine.GroupSortingStrategy.SEQUENTIAL, 0.0);
		stageObjectSystem.register(stageObject);
		BuildLayer merged = new BuildLayer(id, layerName, stageObject, state, mergedCapture, mergedNbt, null);
		if (commonGroup != null) {
			groups.putIfAbsent(commonGroupId, commonGroup);
			merged.setGroupId(commonGroupId);
		}
		merged.setColorArgb(mergedColor);
		layers.put(id, merged);
		claimBlocks(merged);
		return merged;
	}

	public void registerGroup(BuildLayerGroup group) {
		if (group != null) {
			groups.put(group.getId(), group);
		}
	}

	public void dissolveLayer(BuildLayer layer) {
		if (layer == null) {
			return;
		}
		confirmedWorldWritePlan = null;
		String groupId = layer.getGroupId();
		String id = layer.getId();
		layers.remove(id);
		removeFromSelection(id);
		releaseBlocks(layer);
		stageObjectSystem.remove(layer.getStageObjectId());
		if (groupId != null) {
			boolean anyLeft = layers.values().stream().anyMatch(candidate -> groupId.equals(candidate.getGroupId()));
			if (!anyLeft) {
				groups.remove(groupId);
			}
		}
	}

	private void removeEmptyGroups(Collection<String> groupIds) {
		if (groupIds == null) return;
		for (String groupId : groupIds) {
			if (groupId == null) continue;
			boolean hasMembers = layers.values().stream()
				.anyMatch(layer -> groupId.equals(layer.getGroupId()));
			if (!hasMembers) groups.remove(groupId);
		}
	}

	private void claimBlocks(BuildLayer layer) {
		if (layer == null || layer.getStageObject() == null) return;
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) continue;
			blockOwnerByPos.put(pos.toImmutable(), layer.getId());
		}
	}

	private void releaseBlocks(BuildLayer layer) {
		if (layer == null || layer.getStageObject() == null) return;
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) continue;
			BlockPos immutable = pos.toImmutable();
			String owner = blockOwnerByPos.get(immutable);
			if (layer.getId().equals(owner)) {
				blockOwnerByPos.remove(immutable);
			}
		}
	}

	/** Build a reviewable scope without reading chunks or mutating the world. */
	public @Nullable BuildLayerWorldWritePlan previewPersistedWorldState(World world) {
		if (world == null) return null;
		List<BlockPos> candidates = new ArrayList<>();
		int layerCount = 0;
		for (BuildLayer layer : layers.values()) {
			if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
				&& layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				continue;
			}
			layerCount++;
			if (layer.getStageObject() == null) continue;
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos != null) candidates.add(pos.toImmutable());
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

	/** Bind automatic writes to the exact scope approved by the user. */
	public boolean confirmPersistedWorldState(World world, @Nullable BuildLayerWorldWritePlan preview) {
		if (world == null || preview == null || !preview.canConfirm()) return false;
		BuildLayerWorldWritePlan current = previewPersistedWorldState(world);
		if (current == null || !current.canConfirm() || !current.sameScope(preview)) return false;
		confirmedWorldWritePlan = current;
		return true;
	}

	public void clearPersistedWorldStateConfirmation() {
		confirmedWorldWritePlan = null;
	}

	/** Apply only a previously confirmed, still-current scope. */
	public boolean applyPersistedWorldState(World world) {
		BuildLayerWorldWritePlan confirmed = confirmedWorldWritePlan;
		if (world == null || confirmed == null || !confirmed.dimension().equals(world.getRegistryKey())) {
			return false;
		}
		BuildLayerWorldWritePlan current = previewPersistedWorldState(world);
		if (current == null || !current.canConfirm() || !current.sameScope(confirmed)) {
			confirmedWorldWritePlan = null;
			return false;
		}
		applyConfirmedPlan(world, confirmed, null);
		return true;
	}

	/** 区块延迟加载后，仅重新应用已确认范围内的该区块隐藏方块。 */
	public void applyPersistedWorldStateForChunk(World world, int chunkX, int chunkZ) {
		BuildLayerWorldWritePlan confirmed = confirmedWorldWritePlan;
		if (world == null || confirmed == null || !confirmed.dimension().equals(world.getRegistryKey())) {
			return;
		}
		applyConfirmedPlan(world, confirmed, new ChunkPos(chunkX, chunkZ));
	}

	private void applyConfirmedPlan(
		World world,
		BuildLayerWorldWritePlan plan,
		@Nullable ChunkPos onlyChunk
	) {
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BlockPos pos : plan.positions()) {
			if (onlyChunk != null && (pos.getX() >> 4 != onlyChunk.x || pos.getZ() >> 4 != onlyChunk.z)) continue;
			if (!isBlockPosInLoadedChunk(world, pos)) continue;
			if (pos.getY() < world.getBottomY()
				|| pos.getY() >= world.getBottomY() + world.getHeight()
				|| !world.getWorldBorder().contains(pos)) {
				continue;
			}
			BuildLayer owner = getLayerOwningBlock(pos);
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

	private void applyHiddenBlocks(BuildLayer layer, World world) {
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BlockPos pos : layer.getStageObject().getBlocks()) {
			if (pos == null) continue;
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

	private static boolean isBlockPosInLoadedChunk(World world, BlockPos pos) {
		if (world == null || pos == null) return false;
		return world.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}

	private void applyLayerMutations(World world, List<BlockControlExecutor.BlockMutation> mutations) {
		if (mutations == null || mutations.isEmpty()) return;
		BlockControlExecutor executor = new BlockControlExecutor(null);
		BeatBlockAuthoritativeWorldMutator.applyJournaledAsync(layerWorldJournal, executor, world, mutations);
	}

	/** Restore loaded blocks now and retain unloaded restorations across the document swap. */
	public CompletableFuture<Void> restoreHiddenLayersForProjectSwitch() {
		World world = currentWorld();
		if (world == null) return CompletableFuture.completedFuture(null);
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots = new LinkedHashMap<>();
		boolean hasHiddenLayers = false;
		for (BuildLayer layer : layers.values()) {
			if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
				&& layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				continue;
			}
			hasHiddenLayers = true;
			Map<BlockPos, NbtCompound> capturedNbt = layer.getCapturedBlockEntityNbt();
			for (BlockPos pos : layer.getStageObject().getBlocks()) {
				if (pos == null) continue;
				BlockPos immutable = pos.toImmutable();
				if (isPositionTracked(world.getRegistryKey(), immutable)) continue;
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
		layerWorldJournal = new TimelineWorldMutationJournal();
		restoringLayerWorldJournals.add(previous);
		previous.beginRestore();
		return CompletableFuture.allOf(
			BeatBlockAuthoritativeWorldMutator.restoreJournalAsync(previous),
			restoreLayerSnapshots(world, snapshots)
		);
	}

	/** Re-hide the restored live document when the transactional swap itself fails. */
	public void reapplyHiddenLayersAfterFailedSwap() {
		World world = currentWorld();
		if (world == null) return;
		List<BlockControlExecutor.BlockMutation> mutations = new ArrayList<>();
		for (BuildLayer layer : layers.values()) {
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

	public boolean captureHiddenLayerStatesForChunk(World world, int chunkX, int chunkZ) {
		if (world == null) return false;
		boolean changed = false;
		for (BuildLayer layer : layers.values()) {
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

	public void retryLayerWorldMutations(World world) {
		if (world == null) return;
		for (TimelineWorldMutationJournal journal : List.copyOf(restoringLayerWorldJournals)) {
			BeatBlockAuthoritativeWorldMutator.retryJournaledAsync(journal, world);
			if (journal.isEmpty()) restoringLayerWorldJournals.remove(journal);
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
			BeatBlockAuthoritativeWorldMutator.restoreSnapshotsAsync(world, due)
				.whenComplete((ignored, error) -> {
					if (error == null) dueKeys.forEach(pendingSnapshotRestores::remove);
				});
		}
		BeatBlockAuthoritativeWorldMutator.retryJournaledAsync(layerWorldJournal, world);
	}

	public boolean needsLayerWorldRetry() {
		if (!pendingSnapshotRestores.isEmpty() || layerWorldJournal.needsRetry()) return true;
		return restoringLayerWorldJournals.stream().anyMatch(TimelineWorldMutationJournal::needsRetry);
	}

	public void discardLayerWorldMutations() {
		layerWorldJournal.discard();
		restoringLayerWorldJournals.forEach(TimelineWorldMutationJournal::discard);
		restoringLayerWorldJournals.clear();
		pendingSnapshotRestores.clear();
	}

	private boolean isPositionTracked(RegistryKey<World> dimension, BlockPos pos) {
		if (layerWorldJournal.tracksPosition(dimension, pos)) return true;
		return restoringLayerWorldJournals.stream().anyMatch(journal -> journal.tracksPosition(dimension, pos));
	}

	private TimelineWorldMutationJournal.@Nullable OriginalState trackedOriginalState(
		RegistryKey<World> dimension,
		BlockPos pos
	) {
		TimelineWorldMutationJournal.OriginalState state = layerWorldJournal.originalStateFor(dimension, pos);
		if (state != null) return state;
		for (TimelineWorldMutationJournal journal : restoringLayerWorldJournals) {
			state = journal.originalStateFor(dimension, pos);
			if (state != null) return state;
		}
		return null;
	}

	private CompletableFuture<Void> restoreLayerSnapshots(
		World world,
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> snapshots
	) {
		if (snapshots.isEmpty()) return CompletableFuture.completedFuture(null);
		Map<BlockPos, TimelineWorldMutationJournal.OriginalState> loaded = new LinkedHashMap<>();
		for (Map.Entry<BlockPos, TimelineWorldMutationJournal.OriginalState> item : snapshots.entrySet()) {
			if (isBlockPosInLoadedChunk(world, item.getKey())) {
				loaded.put(item.getKey(), item.getValue());
			} else {
				pendingSnapshotRestores.put(new RestoreKey(world.getRegistryKey(), item.getKey()), item.getValue());
			}
		}
		return BeatBlockAuthoritativeWorldMutator.restoreSnapshotsAsync(world, loaded);
	}

	private static void snapshotBlocksFromWorld(
		List<BlockPos> blocks,
		World world,
		Map<BlockPos, BlockState> target,
		Map<BlockPos, NbtCompound> blockEntityTarget
	) {
		if (blocks == null || world == null || target == null || blockEntityTarget == null) return;
		for (BlockPos pos : blocks) {
			if (pos == null || !isBlockPosInLoadedChunk(world, pos)) continue;
			BlockPos immutable = pos.toImmutable();
			target.put(immutable, world.getBlockState(immutable));
			NbtCompound nbt = captureBlockEntityNbt(world, immutable);
			if (nbt != null) blockEntityTarget.put(immutable, nbt);
		}
	}

	private static @Nullable NbtCompound captureBlockEntityNbt(World world, BlockPos pos) {
		BlockEntity blockEntity = world.getBlockEntity(pos);
		return blockEntity != null ? blockEntity.createNbt(world.getRegistryManager()) : null;
	}

	private String uniqueGroupId(String baseName) {
		String slug = baseName.toLowerCase().replaceAll("[^a-z0-9_\\-]", "_");
		if (slug.isBlank()) {
			slug = "group";
		}
		String candidate = "group_" + slug;
		if (!groups.containsKey(candidate)) {
			return candidate;
		}
		return candidate + "_" + UUID.randomUUID().toString().substring(0, 8);
	}

	private String uniqueLayerName(String requestedName) {
		String base = requestedName != null && !requestedName.isBlank() ? requestedName.trim() : "layer";
		if (!isNameTaken(base, null)) return base;
		for (int i = 2; i < 10_000; i++) {
			String candidate = base + "_" + i;
			if (!isNameTaken(candidate, null)) return candidate;
		}
		return base + "_" + UUID.randomUUID().toString().substring(0, 4);
	}

	private String uniqueLayerId(String baseName) {
		String slug = baseName.toLowerCase().replaceAll("[^a-z0-9_\\-]", "_");
		if (slug.isBlank()) slug = "layer";
		String candidate = "layer_" + slug;
		if (!layers.containsKey(candidate)) return candidate;
		return candidate + "_" + UUID.randomUUID().toString().substring(0, 8);
	}

	public static World currentWorld() {
		MinecraftClient mc = MinecraftClient.getInstance();
		return mc != null ? mc.world : null;
	}
}
