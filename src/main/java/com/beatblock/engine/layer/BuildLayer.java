package com.beatblock.engine.layer;

import com.beatblock.engine.RuntimeStageObject;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BUILD 专属图层：包裹一个 {@link RuntimeStageObject}，管理隐藏快照与轨道绑定。
 */
public final class BuildLayer {

	private final String id;
	private String name;
	private final RuntimeStageObject stageObject;
	private LayerVisibilityState state;
	private final Map<BlockPos, BlockState> capturedStates;
	private final Map<BlockPos, NbtCompound> capturedBlockEntityNbt;
	private String boundClipId;
	private String groupId;
	private int colorArgb;

	public BuildLayer(
		String id,
		String name,
		RuntimeStageObject stageObject,
		LayerVisibilityState state,
		Map<BlockPos, BlockState> capturedStates,
		String boundClipId
	) {
		this(id, name, stageObject, state, capturedStates, Map.of(), boundClipId);
	}

	public BuildLayer(
		String id,
		String name,
		RuntimeStageObject stageObject,
		LayerVisibilityState state,
		Map<BlockPos, BlockState> capturedStates,
		Map<BlockPos, NbtCompound> capturedBlockEntityNbt,
		String boundClipId
	) {
		this.id = id != null ? id : "";
		this.name = name != null && !name.isBlank() ? name : this.id;
		this.stageObject = stageObject;
		this.state = state != null ? state : LayerVisibilityState.FREE_VISIBLE;
		this.capturedStates = capturedStates != null ? new LinkedHashMap<>(capturedStates) : new LinkedHashMap<>();
		this.capturedBlockEntityNbt = capturedBlockEntityNbt != null
			? copyNbt(capturedBlockEntityNbt)
			: new LinkedHashMap<>();
		this.boundClipId = boundClipId;
	}

	private static Map<BlockPos, NbtCompound> copyNbt(Map<BlockPos, NbtCompound> source) {
		Map<BlockPos, NbtCompound> copy = new LinkedHashMap<>();
		for (Map.Entry<BlockPos, NbtCompound> entry : source.entrySet()) {
			if (entry.getKey() != null && entry.getValue() != null) {
				copy.put(entry.getKey().toImmutable(), entry.getValue().copy());
			}
		}
		return copy;
	}

	public String getGroupId() {
		return groupId;
	}

	public void setGroupId(String groupId) {
		this.groupId = groupId != null && !groupId.isBlank() ? groupId : null;
	}

	public int getColorArgb() {
		return colorArgb;
	}

	public void setColorArgb(int colorArgb) {
		this.colorArgb = colorArgb;
	}

	public String getId() { return id; }
	public String getName() { return name; }
	public void setName(String name) {
		if (name != null && !name.isBlank()) this.name = name.trim();
	}
	public RuntimeStageObject getStageObject() { return stageObject; }
	public String getStageObjectId() {
		return stageObject != null ? stageObject.getId() : "";
	}
	public LayerVisibilityState getState() { return state; }
	public void setState(LayerVisibilityState state) {
		if (state != null) this.state = state;
	}
	public Map<BlockPos, BlockState> getCapturedStates() {
		return Collections.unmodifiableMap(capturedStates);
	}
	Map<BlockPos, BlockState> mutableCapturedStates() { return capturedStates; }
	public Map<BlockPos, NbtCompound> getCapturedBlockEntityNbt() {
		return Collections.unmodifiableMap(copyNbt(capturedBlockEntityNbt));
	}
	Map<BlockPos, NbtCompound> mutableCapturedBlockEntityNbt() { return capturedBlockEntityNbt; }
	public String getBoundClipId() { return boundClipId; }
	public void setBoundClipId(String boundClipId) { this.boundClipId = boundClipId; }

	public boolean canToggleVisibility() {
		return state == LayerVisibilityState.FREE_VISIBLE || state == LayerVisibilityState.FREE_HIDDEN;
	}

	public boolean canDelete() {
		return state != LayerVisibilityState.BOUND_TO_TRACK;
	}

	public boolean canBindToTrack() {
		return state == LayerVisibilityState.FREE_HIDDEN;
	}
}
