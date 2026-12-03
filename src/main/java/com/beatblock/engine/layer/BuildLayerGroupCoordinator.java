package com.beatblock.engine.layer;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Coordinates {@link BuildLayerGroup} lifecycle, naming uniqueness, membership updates,
 * and automatic cleanup of emptied groups.
 */
final class BuildLayerGroupCoordinator {

	private final Map<String, BuildLayerGroup> groups = new LinkedHashMap<>();

	Collection<BuildLayerGroup> getAll() {
		return List.copyOf(groups.values());
	}

	@Nullable BuildLayerGroup get(@Nullable String groupId) {
		return groupId != null ? groups.get(groupId) : null;
	}

	void register(@Nullable BuildLayerGroup group) {
		if (group != null) {
			groups.put(group.getId(), group);
		}
	}

	void putIfAbsent(@Nullable String groupId, @Nullable BuildLayerGroup group) {
		if (groupId != null && group != null) {
			groups.putIfAbsent(groupId, group);
		}
	}

	void clear() {
		groups.clear();
	}

	List<BuildLayer> getLayersInGroup(@Nullable String groupId, Collection<BuildLayer> layers) {
		if (groupId == null || groupId.isBlank()) {
			return List.of();
		}
		List<BuildLayer> result = new ArrayList<>();
		for (BuildLayer layer : layers) {
			if (groupId.equals(layer.getGroupId())) {
				result.add(layer);
			}
		}
		return result;
	}

	List<BuildLayer> getUngroupedLayers(Collection<BuildLayer> layers) {
		List<BuildLayer> result = new ArrayList<>();
		for (BuildLayer layer : layers) {
			if (layer.getGroupId() == null) {
				result.add(layer);
			}
		}
		return result;
	}

	@Nullable BuildLayerGroup createGroup(
		@Nullable String name,
		@Nullable List<String> layerIds,
		Map<String, BuildLayer> layers
	) {
		if (layerIds == null) {
			return null;
		}
		List<String> uniqueLayerIds = layerIds.stream().distinct().toList();
		if (uniqueLayerIds.isEmpty()) {
			return null;
		}
		List<BuildLayer> members = new ArrayList<>();
		Set<String> previousGroupIds = new HashSet<>();
		for (String layerId : uniqueLayerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null) {
				return null;
			}
			members.add(layer);
			if (layer.getGroupId() != null) {
				previousGroupIds.add(layer.getGroupId());
			}
		}
		String groupName = name != null && !name.isBlank() ? name.trim() : "group";
		String groupId = uniqueGroupId(groupName);
		BuildLayerGroup group = new BuildLayerGroup(groupId, groupName, 0);
		groups.put(groupId, group);
		for (BuildLayer layer : members) {
			layer.setGroupId(groupId);
		}
		removeEmptyGroups(previousGroupIds, layers.values());
		return group;
	}

	boolean dissolveGroup(@Nullable String groupId, Collection<BuildLayer> layers) {
		if (groupId == null || !groups.containsKey(groupId)) {
			return false;
		}
		groups.remove(groupId);
		for (BuildLayer layer : layers) {
			if (groupId.equals(layer.getGroupId())) {
				layer.setGroupId(null);
			}
		}
		return true;
	}

	boolean ungroupLayers(@Nullable List<String> layerIds, Map<String, BuildLayer> layers) {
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
		removeEmptyGroups(affectedGroups, layers.values());
		return true;
	}

	boolean renameGroup(@Nullable BuildLayerGroup group, @Nullable String newName) {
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

	boolean isGroupNameTaken(@Nullable String name, @Nullable String excludeGroupId) {
		if (name == null || name.isBlank()) {
			return true;
		}
		String trimmed = name.trim();
		for (BuildLayerGroup group : groups.values()) {
			if (excludeGroupId != null && excludeGroupId.equals(group.getId())) {
				continue;
			}
			if (group.getName().equalsIgnoreCase(trimmed)) {
				return true;
			}
		}
		return false;
	}

	void pruneIfEmpty(@Nullable String groupId, Collection<BuildLayer> layers) {
		if (groupId == null) {
			return;
		}
		boolean anyLeft = layers.stream().anyMatch(candidate -> groupId.equals(candidate.getGroupId()));
		if (!anyLeft) {
			groups.remove(groupId);
		}
	}

	private void removeEmptyGroups(@Nullable Collection<String> groupIds, Collection<BuildLayer> layers) {
		if (groupIds == null) {
			return;
		}
		for (String groupId : groupIds) {
			pruneIfEmpty(groupId, layers);
		}
	}

	private String uniqueGroupId(String baseName) {
		String slug = baseName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
		if (slug.isBlank()) {
			slug = "group";
		}
		String candidate = "group_" + slug;
		if (!groups.containsKey(candidate)) {
			return candidate;
		}
		return candidate + "_" + UUID.randomUUID().toString().substring(0, 8);
	}
}
