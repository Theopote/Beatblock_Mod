package com.beatblock.engine.layer;

import com.beatblock.BeatBlock;
import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.util.BoundedJsonReader;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** BuildLayer 列表 ↔ JSON（.osc 持久化）。 */
public final class BuildLayerPersistence {

	private BuildLayerPersistence() {}

	public static JsonArray toJson(BuildLayerManager manager) {
		JsonArray arr = new JsonArray();
		if (manager == null) return arr;
		for (BuildLayer layer : manager.getAll()) {
			arr.add(layerToJson(layer));
		}
		return arr;
	}

	public static JsonArray groupsToJson(BuildLayerManager manager) {
		JsonArray arr = new JsonArray();
		if (manager == null) {
			return arr;
		}
		for (BuildLayerGroup group : manager.getAllGroups()) {
			JsonObject root = new JsonObject();
			root.addProperty("id", group.getId());
			root.addProperty("name", group.getName());
			if (group.getColorArgb() != 0) {
				root.addProperty("colorArgb", group.getColorArgb());
			}
			arr.add(root);
		}
		return arr;
	}

	public static void loadInto(BuildLayerManager manager, JsonArray arr, JsonArray groupsArr) {
		if (manager == null) return;
		if (arr != null) {
			BoundedJsonReader.validateTree(arr, BoundedJsonReader.OSC_LIMITS);
		}
		if (groupsArr != null) {
			BoundedJsonReader.validateTree(groupsArr, BoundedJsonReader.OSC_LIMITS);
		}
		// Must purge (not clear): clear() leaves StageObjectSystem entries orphaned across .osc reload.
		manager.purgeAllLayers();
		if (groupsArr != null) {
			for (int i = 0; i < groupsArr.size(); i++) {
				BuildLayerGroup group = groupFromJson(groupsArr.get(i).getAsJsonObject());
				if (group != null) {
					manager.registerGroup(group);
				}
			}
		}
		if (arr == null) return;
		for (int i = 0; i < arr.size(); i++) {
			BuildLayer layer = layerFromJson(arr.get(i).getAsJsonObject());
			if (layer != null) manager.registerRestored(layer);
		}
	}

	public static void loadInto(BuildLayerManager manager, JsonArray arr) {
		loadInto(manager, arr, null);
	}

	private static JsonObject layerToJson(BuildLayer layer) {
		JsonObject root = new JsonObject();
		root.addProperty("id", layer.getId());
		root.addProperty("name", layer.getName());
		root.addProperty("state", layer.getState().name());
		if (layer.getBoundClipId() != null) {
			root.addProperty("boundClipId", layer.getBoundClipId());
		}
		if (layer.getGroupId() != null) {
			root.addProperty("groupId", layer.getGroupId());
		}
		if (layer.getColorArgb() != 0) {
			root.addProperty("colorArgb", layer.getColorArgb());
		}
		RuntimeStageObject stage = layer.getStageObject();
		root.addProperty("stageObjectId", stage.getId());
		root.addProperty("stageObjectName", stage.getName());

		JsonArray blocks = new JsonArray();
		for (BlockPos pos : stage.getBlocks()) {
			blocks.add(posToJson(pos));
		}
		root.add("blocks", blocks);

		JsonArray captured = new JsonArray();
		Map<BlockPos, net.minecraft.nbt.NbtCompound> capturedNbt = layer.getCapturedBlockEntityNbt();
		for (Map.Entry<BlockPos, BlockState> entry : layer.getCapturedStates().entrySet()) {
			JsonObject item = new JsonObject();
			item.add("pos", posToJson(entry.getKey()));
			item.add("state", BlockStateCodec.toJson(entry.getValue()));
			net.minecraft.nbt.NbtCompound blockEntityNbt = capturedNbt.get(entry.getKey());
			if (blockEntityNbt != null) {
				try {
					item.addProperty("blockEntityNbt", BlockEntitySnapshotCodec.encode(blockEntityNbt));
				} catch (java.io.IOException e) {
					throw new IllegalStateException("Failed to encode block-entity snapshot at " + entry.getKey(), e);
				}
			}
			captured.add(item);
		}
		root.add("capturedStates", captured);
		return root;
	}

	private static BuildLayer layerFromJson(JsonObject root) {
		if (root == null || !root.has("id")) return null;
		String id = root.get("id").getAsString();
		String name = root.has("name") ? root.get("name").getAsString() : id;
		LayerVisibilityState state = LayerVisibilityState.FREE_VISIBLE;
		if (root.has("state")) {
			try {
				state = LayerVisibilityState.valueOf(root.get("state").getAsString());
			} catch (IllegalArgumentException e) {
				BeatBlock.LOGGER.debug("Unknown build layer state in .osc, using FREE_VISIBLE", e);
			}
		}
		String boundClipId = root.has("boundClipId") && !root.get("boundClipId").isJsonNull()
			? root.get("boundClipId").getAsString() : null;
		String groupId = root.has("groupId") && !root.get("groupId").isJsonNull()
			? root.get("groupId").getAsString() : null;
		int colorArgb = root.has("colorArgb") ? root.get("colorArgb").getAsInt() : 0;

		List<BlockPos> blocks = new ArrayList<>();
		if (root.has("blocks")) {
			JsonArray arr = root.getAsJsonArray("blocks");
			for (int i = 0; i < arr.size(); i++) {
				BlockPos pos = posFromJson(arr.get(i).getAsJsonObject());
				if (pos != null) blocks.add(pos);
			}
		}
		if (blocks.isEmpty()) return null;

		String stageId = root.has("stageObjectId") ? root.get("stageObjectId").getAsString() : id + "_stage";
		RuntimeStageObject stageObject = StageObjectSystem.fromSelectionSnapshot(
			stageId, name, blocks, GroupSortingStrategy.SEQUENTIAL, 0.0);

		Map<BlockPos, BlockState> captured = new LinkedHashMap<>();
		Map<BlockPos, net.minecraft.nbt.NbtCompound> capturedNbt = new LinkedHashMap<>();
		if (root.has("capturedStates")) {
			JsonArray arr = root.getAsJsonArray("capturedStates");
			for (int i = 0; i < arr.size(); i++) {
				JsonObject item = arr.get(i).getAsJsonObject();
				BlockPos pos = posFromJson(item.getAsJsonObject("pos"));
				BlockState blockState = BlockStateCodec.fromJson(item.getAsJsonObject("state"));
				if (pos != null && blockState != null) captured.put(pos.toImmutable(), blockState);
				if (pos != null && item.has("blockEntityNbt") && !item.get("blockEntityNbt").isJsonNull()) {
					try {
						capturedNbt.put(pos.toImmutable(), BlockEntitySnapshotCodec.decode(
							item.get("blockEntityNbt").getAsString()));
					} catch (java.io.IOException e) {
						throw new IllegalStateException("Invalid block-entity snapshot at " + pos, e);
					}
				}
			}
		}

		BuildLayer layer = new BuildLayer(id, name, stageObject, state, captured, capturedNbt, boundClipId);
		layer.setGroupId(groupId);
		layer.setColorArgb(colorArgb);
		return layer;
	}

	private static BuildLayerGroup groupFromJson(JsonObject root) {
		if (root == null || !root.has("id")) {
			return null;
		}
		String id = root.get("id").getAsString();
		String name = root.has("name") ? root.get("name").getAsString() : id;
		int colorArgb = root.has("colorArgb") ? root.get("colorArgb").getAsInt() : 0;
		return new BuildLayerGroup(id, name, colorArgb);
	}

	private static JsonObject posToJson(BlockPos pos) {
		JsonObject o = new JsonObject();
		o.addProperty("x", pos.getX());
		o.addProperty("y", pos.getY());
		o.addProperty("z", pos.getZ());
		return o;
	}

	private static BlockPos posFromJson(JsonObject o) {
		if (o == null || !o.has("x")) return null;
		return new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
	}
}
