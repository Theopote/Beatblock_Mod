package com.beatblock.timeline.project.migration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.Set;

/**
 * Creator schema 4 → 5：确立顶层 {@code stageObjects[]} 为唯一 {@code StageObject} 实体真源；
 * 将 {@code buildLayers[]} 中内嵌的 {@code blocks[]} 提升至顶层 {@code stageObjects[]}，
 * 并使 {@code buildLayers[]} 仅保留 {@code stageObjectId} 引用与 {@code capturedStates} 快照。
 */
final class CreatorSchemaV4ToV5Migration implements CreatorSchemaMigration {

	@Override
	public int fromSchema() {
		return 4;
	}

	@Override
	public int toSchema() {
		return 5;
	}

	@Override
	public String describeStep() {
		return "Creator schemaVersion 4 → 5 (unified top-level stageObjects)";
	}

	@Override
	public JsonObject migrate(JsonObject source) {
		JsonObject root = source.deepCopy();

		JsonArray stageObjects = root.has("stageObjects") && root.get("stageObjects").isJsonArray()
			? root.getAsJsonArray("stageObjects")
			: new JsonArray();

		Set<String> existingStageIds = new HashSet<>();
		for (int i = 0; i < stageObjects.size(); i++) {
			JsonElement elem = stageObjects.get(i);
			if (elem.isJsonObject()) {
				JsonObject obj = elem.getAsJsonObject();
				if (obj.has("id") && !obj.get("id").isJsonNull()) {
					existingStageIds.add(obj.get("id").getAsString());
				}
			}
		}

		if (root.has("buildLayers") && root.get("buildLayers").isJsonArray()) {
			JsonArray layers = root.getAsJsonArray("buildLayers");
			for (int i = 0; i < layers.size(); i++) {
				JsonElement elem = layers.get(i);
				if (!elem.isJsonObject()) {
					continue;
				}
				JsonObject layer = elem.getAsJsonObject();
				String layerId = layer.has("id") && !layer.get("id").isJsonNull()
					? layer.get("id").getAsString()
					: "";
				String layerName = layer.has("name") && !layer.get("name").isJsonNull()
					? layer.get("name").getAsString()
					: layerId;
				String stageId = layer.has("stageObjectId") && !layer.get("stageObjectId").isJsonNull()
					? layer.get("stageObjectId").getAsString()
					: (!layerId.isBlank() ? layerId + "_stage" : "");
				String stageName = layer.has("stageObjectName") && !layer.get("stageObjectName").isJsonNull()
					? layer.get("stageObjectName").getAsString()
					: layerName;

				if (!stageId.isBlank()) {
					layer.addProperty("stageObjectId", stageId);
				}

				if (layer.has("blocks") && layer.get("blocks").isJsonArray()) {
					JsonArray blocks = layer.getAsJsonArray("blocks");
					if (!stageId.isBlank() && !blocks.isEmpty() && existingStageIds.add(stageId)) {
						JsonObject promoted = new JsonObject();
						promoted.addProperty("id", stageId);
						promoted.addProperty("name", stageName);
						promoted.add("blocks", blocks.deepCopy());
						JsonObject groupSpec = new JsonObject();
						groupSpec.addProperty("sourceType", "selection_snapshot");
						groupSpec.addProperty("sortingStrategy", "SEQUENTIAL");
						groupSpec.addProperty("staggerDelaySeconds", 0.0);
						promoted.add("groupSpec", groupSpec);
						stageObjects.add(promoted);
					}
					layer.remove("blocks");
				}
				layer.remove("stageObjectName");
			}
		}

		if (!stageObjects.isEmpty()) {
			root.add("stageObjects", stageObjects);
		}
		root.addProperty("schemaVersion", toSchema());
		return root;
	}
}
