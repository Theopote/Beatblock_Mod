package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared legacy row ordering for layout and EE.2.1 visible-row builder. */
public final class TimelineContentRowOrder {

	private TimelineContentRowOrder() {}

	public static List<Integer> buildFeaturePairedRowOrder(
		List<TrackDefinition> audioDefs,
		List<TrackDefinition> controlDefs,
		List<TrackDefinition> dynamicAnimDefs,
		List<TrackDefinition> buildLayerDefs
	) {
		List<Integer> ordered = new ArrayList<>(TimelineLayout.CONTENT_ROW_COUNT);
		Set<Integer> addedRows = new HashSet<>();
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_AUDIO_GROUP);
		Map<String, Integer> audioFeatureRows = new HashMap<>();
		for (int slot = 0; slot < audioDefs.size() && slot < TimelineTrackMeta.MAX_AUDIO_SUB_ROWS; slot++) {
			TrackDefinition td = audioDefs.get(slot);
			int row = TimelineTrackMeta.ROW_AUDIO_SUBS_START + slot;
			if (td.getVisualType() == TrackDefinition.VisualType.IMPULSE) {
				audioFeatureRows.put(td.getKey(), row);
			} else {
				addRow(ordered, addedRows, row);
			}
		}
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_ANIMATION_GROUP);
		Map<String, Integer> controlFeatureRows = new HashMap<>();
		for (int slot = 0; slot < controlDefs.size() && slot < TimelineTrackMeta.MAX_ANIMATION_SUB_ROWS; slot++) {
			String featureKey = Timeline.blockAnimationFeatureKeyFromTrackId(controlDefs.get(slot).getKey());
			if (featureKey != null && !featureKey.isBlank()) {
				controlFeatureRows.put(featureKey, TimelineTrackMeta.ROW_ANIM_FEATURES_START + slot);
			}
		}
		for (int slot = 0; slot < audioDefs.size() && slot < TimelineTrackMeta.MAX_AUDIO_SUB_ROWS; slot++) {
			TrackDefinition td = audioDefs.get(slot);
			if (td.getVisualType() != TrackDefinition.VisualType.IMPULSE) {
				continue;
			}
			Integer audioRow = audioFeatureRows.get(td.getKey());
			Integer controlRow = controlFeatureRows.get(td.getKey());
			if (audioRow != null) {
				addRow(ordered, addedRows, audioRow);
			}
			if (controlRow != null) {
				addRow(ordered, addedRows, controlRow);
			}
		}
		for (int slot = 0; slot < controlDefs.size() && slot < TimelineTrackMeta.MAX_ANIMATION_SUB_ROWS; slot++) {
			addRow(ordered, addedRows, TimelineTrackMeta.ROW_ANIM_FEATURES_START + slot);
		}
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_ACTION_GROUP);
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_ANIM_BLOCK);
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_CAMERA);
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_ANIM_AUTO);
		for (int slot = 0; slot < dynamicAnimDefs.size() && slot < TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS; slot++) {
			addRow(ordered, addedRows, TimelineTrackMeta.ROW_DYNAMIC_ANIM_START + slot);
		}
		for (int slot = 0; slot < buildLayerDefs.size() && slot < TimelineTrackMeta.MAX_BUILD_LAYER_ROWS; slot++) {
			addRow(ordered, addedRows, TimelineTrackMeta.ROW_BUILD_LAYER_START + slot);
		}
		addRow(ordered, addedRows, TimelineTrackMeta.ROW_GLOBAL_EVENT);
		for (int row = 0; row < TimelineLayout.CONTENT_ROW_COUNT; row++) {
			addRow(ordered, addedRows, row);
		}
		return ordered;
	}

	public static Map<Integer, Integer> buildCustomRowParents(
		List<TrackDefinition> audioDefs,
		List<TrackDefinition> controlDefs
	) {
		Map<Integer, Integer> parents = new HashMap<>();
		for (int slot = 0; slot < audioDefs.size() && slot < TimelineTrackMeta.MAX_AUDIO_SUB_ROWS; slot++) {
			int row = TimelineTrackMeta.ROW_AUDIO_SUBS_START + slot;
			parents.put(row, audioDefs.get(slot).getVisualType() == TrackDefinition.VisualType.WAVEFORM
				? TimelineTrackMeta.ROW_AUDIO_GROUP : TimelineTrackMeta.ROW_ANIMATION_GROUP);
		}
		for (int slot = 0; slot < controlDefs.size() && slot < TimelineTrackMeta.MAX_ANIMATION_SUB_ROWS; slot++) {
			parents.put(TimelineTrackMeta.ROW_ANIM_FEATURES_START + slot, TimelineTrackMeta.ROW_ANIMATION_GROUP);
		}
		parents.put(TimelineTrackMeta.ROW_ACTION_GROUP, TimelineTrackMeta.NO_PARENT);
		parents.put(TimelineTrackMeta.ROW_ANIM_BLOCK, TimelineTrackMeta.ROW_ACTION_GROUP);
		parents.put(TimelineTrackMeta.ROW_CAMERA, TimelineTrackMeta.ROW_ACTION_GROUP);
		parents.put(TimelineTrackMeta.ROW_ANIM_AUTO, TimelineTrackMeta.ROW_ACTION_GROUP);
		for (int slot = 0; slot < TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS; slot++) {
			parents.put(TimelineTrackMeta.ROW_DYNAMIC_ANIM_START + slot, TimelineTrackMeta.ROW_ACTION_GROUP);
		}
		for (int slot = 0; slot < TimelineTrackMeta.MAX_BUILD_LAYER_ROWS; slot++) {
			parents.put(TimelineTrackMeta.ROW_BUILD_LAYER_START + slot, TimelineTrackMeta.ROW_ACTION_GROUP);
		}
		return parents;
	}

	static void addRow(List<Integer> ordered, Set<Integer> addedRows, int row) {
		if (row >= 0 && row < TimelineLayout.CONTENT_ROW_COUNT && addedRows.add(row)) {
			ordered.add(row);
		}
	}
}