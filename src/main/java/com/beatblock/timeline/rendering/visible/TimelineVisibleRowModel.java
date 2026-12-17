package com.beatblock.timeline.rendering.visible;

import com.beatblock.creator.timeline.CreatorTimelineProjection;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Immutable visible-row tree flattened to display order plus layout metrics. */
public final class TimelineVisibleRowModel {

	private final List<TimelineVisibleRow> rowsInOrder;
	private final Map<String, TimelineVisibleRow> byRowId;
	private final Map<String, String> trackIdToPrimaryRowId;
	private final TimelineVisibleRowLayout layout;

	private TimelineVisibleRowModel(
		List<TimelineVisibleRow> rowsInOrder,
		Map<String, TimelineVisibleRow> byRowId,
		Map<String, String> trackIdToPrimaryRowId,
		TimelineVisibleRowLayout layout
	) {
		this.rowsInOrder = rowsInOrder;
		this.byRowId = byRowId;
		this.trackIdToPrimaryRowId = trackIdToPrimaryRowId;
		this.layout = layout;
	}

	public static TimelineVisibleRowModel empty() {
		return new TimelineVisibleRowModel(List.of(), Map.of(), Map.of(), TimelineVisibleRowLayout.empty(TimelineLayout.ROW_GAP));
	}

	static TimelineVisibleRowModel fromRows(
		List<TimelineVisibleRow> rows,
		TimelineTrackListState state,
		int activeAudioSubRows,
		int activeAnimationSubRows,
		int activeDynamicAnimRows,
		int activeBuildLayerRows,
		Map<Integer, Integer> parentOverrides
	) {
		List<TimelineVisibleRow> copy = List.copyOf(rows);
		Map<String, TimelineVisibleRow> byId = new HashMap<>();
		Map<String, String> trackToRow = new HashMap<>();
		for (TimelineVisibleRow row : copy) {
			byId.put(row.rowId(), row);
			if (row.trackId() != null && !trackToRow.containsKey(row.trackId())) {
				trackToRow.put(row.trackId(), row.rowId());
			}
		}
		Map<Integer, Integer> parents = parentOverrides != null ? parentOverrides : Map.of();
		TimelineVisibleRowLayout layout = TimelineVisibleRowLayout.compute(
			copy,
			logicalIndex -> isRowVisible(
				copy.get(logicalIndex),
				state,
				activeAudioSubRows,
				activeAnimationSubRows,
				activeDynamicAnimRows,
				activeBuildLayerRows,
				parents,
				byId),
			TimelineLayout.ROW_GAP
		);
		return new TimelineVisibleRowModel(copy, Map.copyOf(byId), Map.copyOf(trackToRow), layout);
	}

	private static boolean isRowVisible(
		TimelineVisibleRow row,
		TimelineTrackListState state,
		int activeAudioSubRows,
		int activeAnimationSubRows,
		int activeDynamicAnimRows,
		int activeBuildLayerRows,
		Map<Integer, Integer> parentOverrides,
		Map<String, TimelineVisibleRow> byRowId
	) {
		int legacy = row.legacyRowIndex();
		if (legacy >= 0 && CreatorTimelineProjection.suppressesRow(legacy)) {
			return false;
		}
		if (legacy >= 0) {
			if (TimelineTrackMeta.isAudioSubRow(legacy)) {
				int slot = TimelineTrackMeta.audioSubRowSlot(legacy);
				if (slot >= activeAudioSubRows) {
					return false;
				}
			}
			if (TimelineTrackMeta.isAnimationFeatureSubRow(legacy)) {
				int slot = TimelineTrackMeta.animationFeatureSubRowSlot(legacy);
				if (slot >= activeAnimationSubRows) {
					return false;
				}
			}
			if (TimelineTrackMeta.isDynamicAnimationSubRow(legacy)) {
				int slot = TimelineTrackMeta.dynamicAnimationSubRowSlot(legacy);
				if (slot >= activeDynamicAnimRows) {
					return false;
				}
			}
			if (TimelineTrackMeta.isBuildLayerSubRow(legacy)) {
				int slot = TimelineTrackMeta.buildLayerSubRowSlot(legacy);
				if (slot >= activeBuildLayerRows) {
					return false;
				}
			}
			int parentLegacy = parentOverrides.getOrDefault(legacy, TimelineTrackMeta.getParentRowIndex(legacy));
			if (parentLegacy != TimelineTrackMeta.NO_PARENT && state.isGroupCollapsed(parentLegacy)) {
				return false;
			}
		} else if (row.parentRowId() != null) {
			TimelineVisibleRow parent = byRowId.get(row.parentRowId());
			if (parent != null && parent.hasLegacyRowIndex() && state.isGroupCollapsed(parent.legacyRowIndex())) {
				return false;
			}
		}
		return true;
	}

	public List<TimelineVisibleRow> rowsInOrder() {
		return List.copyOf(rowsInOrder);
	}

	public int logicalRowCount() {
		return rowsInOrder.size();
	}

	public int visibleRowCount() {
		return layout.visibleRowCount();
	}

	public float totalHeightPx() {
		return layout.totalHeightPx();
	}

	public TimelineVisibleRowLayout layout() {
		return layout;
	}

	public @Nullable TimelineVisibleRow findByRowId(@Nullable String rowId) {
		return rowId != null ? byRowId.get(rowId) : null;
	}

	public @Nullable TimelineVisibleRow findByTrackId(@Nullable String trackId) {
		if (trackId == null) {
			return null;
		}
		String rowId = trackIdToPrimaryRowId.get(trackId);
		return rowId != null ? byRowId.get(rowId) : null;
	}

	public @Nullable TimelineVisibleRow findByLegacyRowIndex(int legacyRowIndex) {
		if (legacyRowIndex < 0) {
			return null;
		}
		for (TimelineVisibleRow row : rowsInOrder) {
			if (row.legacyRowIndex() == legacyRowIndex) {
				return row;
			}
		}
		return null;
	}

	/** Document-backed dynamic rows beyond fixed legacy slots (EE.2.1). */
	public int extensionDynamicRowCount() {
		int count = 0;
		for (TimelineVisibleRow row : rowsInOrder) {
			if (!row.hasLegacyRowIndex()
				&& row.trackId() != null
				&& com.beatblock.timeline.DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
				count++;
			}
		}
		return count;
	}
}