package com.beatblock.timeline.playback;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable build-layer snapshot for formal playback.
 * <p>
 * Captures layer identity, block positions, captured block states, and encoded
 * block-entity NBT at compile time so playback does not observe live
 * {@code BuildLayerManager} mutations.
 */
public record CompiledBuildLayer(
	String layerId,
	String name,
	String stageObjectId,
	@Nullable String boundClipId,
	String visibilityState,
	@Nullable String groupId,
	List<BlockPos> blocks,
	Map<BlockPos, BlockState> capturedStates,
	Map<BlockPos, String> capturedBlockEntityNbt
) {
	public CompiledBuildLayer(
		String layerId,
		String name,
		String stageObjectId,
		@Nullable String boundClipId,
		String visibilityState,
		@Nullable String groupId,
		List<BlockPos> blocks
	) {
		this(layerId, name, stageObjectId, boundClipId, visibilityState, groupId, blocks,
			Map.of(), Map.of());
	}

	public CompiledBuildLayer {
		layerId = layerId != null ? layerId : "";
		name = name != null ? name : layerId;
		stageObjectId = stageObjectId != null ? stageObjectId : "";
		if (boundClipId != null && boundClipId.isBlank()) {
			boundClipId = null;
		}
		visibilityState = visibilityState != null && !visibilityState.isBlank()
			? visibilityState
			: "FREE_VISIBLE";
		if (groupId != null && groupId.isBlank()) {
			groupId = null;
		}
		blocks = blocks != null ? List.copyOf(blocks) : List.of();
		Map<BlockPos, BlockState> capturedStateCopy = new LinkedHashMap<>();
		Map<BlockPos, String> capturedNbtCopy = new LinkedHashMap<>();
		if (capturedStates != null) {
			for (Map.Entry<BlockPos, BlockState> entry : capturedStates.entrySet()) {
				if (entry.getKey() != null && entry.getValue() != null) {
					capturedStateCopy.put(entry.getKey().toImmutable(), entry.getValue());
				}
			}
		}
		if (capturedBlockEntityNbt != null) {
			for (Map.Entry<BlockPos, String> entry : capturedBlockEntityNbt.entrySet()) {
				if (entry.getKey() != null && entry.getValue() != null) {
					capturedNbtCopy.put(entry.getKey().toImmutable(), entry.getValue());
				}
			}
		}
		capturedStates = Map.copyOf(capturedStateCopy);
		capturedBlockEntityNbt = Map.copyOf(capturedNbtCopy);
	}

	public Map<BlockPos, BlockState> capturedStates() {
		return new LinkedHashMap<>(capturedStates);
	}

	public Map<BlockPos, String> capturedBlockEntityNbt() {
		return new LinkedHashMap<>(capturedBlockEntityNbt);
	}

	public int blockCount() {
		return blocks.size();
	}
}
