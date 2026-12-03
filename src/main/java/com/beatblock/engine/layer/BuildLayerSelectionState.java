package com.beatblock.engine.layer;

import com.beatblock.engine.StageObjectSystem;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Manages UI selection state across {@link BuildLayer} entries and standalone
 * {@link com.beatblock.engine.RuntimeStageObject} instances, including Ctrl/Shift range
 * selection and stale-id pruning.
 */
final class BuildLayerSelectionState {

	private final LinkedHashSet<String> selectedLayerIds = new LinkedHashSet<>();
	private @Nullable String selectionAnchorLayerId;
	private final LinkedHashSet<String> selectedStandaloneStageObjectIds = new LinkedHashSet<>();
	private @Nullable String selectionAnchorStandaloneId;

	Set<String> getSelectedLayerIds(Map<String, BuildLayer> layers, StageObjectSystem stageObjectSystem) {
		pruneMissing(layers, stageObjectSystem);
		return Set.copyOf(selectedLayerIds);
	}

	@Nullable String getSelectionAnchorLayerId(Map<String, BuildLayer> layers, StageObjectSystem stageObjectSystem) {
		pruneMissing(layers, stageObjectSystem);
		return selectionAnchorLayerId;
	}

	boolean isLayerSelected(@Nullable String layerId) {
		return layerId != null && selectedLayerIds.contains(layerId);
	}

	void selectLayer(
		@Nullable String layerId,
		boolean ctrl,
		boolean shift,
		@Nullable List<String> displayOrder,
		Map<String, BuildLayer> layers
	) {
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

	void setSelectionTo(@Nullable String layerId, Map<String, BuildLayer> layers) {
		selectedLayerIds.clear();
		selectedStandaloneStageObjectIds.clear();
		selectionAnchorLayerId = null;
		selectionAnchorStandaloneId = null;
		if (layerId != null && layers.containsKey(layerId)) {
			selectedLayerIds.add(layerId);
			selectionAnchorLayerId = layerId;
		}
	}

	void removeLayer(@Nullable String layerId) {
		if (layerId == null) {
			return;
		}
		selectedLayerIds.remove(layerId);
		if (layerId.equals(selectionAnchorLayerId)) {
			selectionAnchorLayerId = selectedLayerIds.isEmpty() ? null : selectedLayerIds.getFirst();
		}
	}

	void clear() {
		selectedLayerIds.clear();
		selectionAnchorLayerId = null;
		selectedStandaloneStageObjectIds.clear();
		selectionAnchorStandaloneId = null;
	}

	Set<String> getSelectedStandaloneStageObjectIds(Map<String, BuildLayer> layers, StageObjectSystem stageObjectSystem) {
		pruneMissing(layers, stageObjectSystem);
		return Set.copyOf(selectedStandaloneStageObjectIds);
	}

	boolean isStandaloneStageObjectSelected(@Nullable String stageObjectId) {
		return stageObjectId != null && selectedStandaloneStageObjectIds.contains(stageObjectId);
	}

	void selectStandaloneStageObject(
		@Nullable String stageObjectId,
		boolean ctrl,
		boolean shift,
		@Nullable List<String> displayOrder,
		StageObjectSystem stageObjectSystem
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

	List<String> getSelectedStageObjectIds(Map<String, BuildLayer> layers, StageObjectSystem stageObjectSystem) {
		pruneMissing(layers, stageObjectSystem);
		LinkedHashSet<String> stageIds = new LinkedHashSet<>();
		for (String layerId : selectedLayerIds) {
			BuildLayer layer = layers.get(layerId);
			if (layer == null) {
				continue;
			}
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

	private void pruneMissing(Map<String, BuildLayer> layers, StageObjectSystem stageObjectSystem) {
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
}
