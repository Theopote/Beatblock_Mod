package com.beatblock.timeline.interaction;

import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowKind;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;
import imgui.ImGui;

/**
 * Alt+wheel content-row height. Height is UI state, not document undo.
 * Group headers keep a fixed height.
 */
final class TimelineTrackHeightInteraction {

	private TimelineTrackHeightInteraction() {}

	static boolean isContentRowAt(TimelineLayout layout, float screenY) {
		TimelineVisibleRow row = rowAt(layout, screenY);
		return row != null && row.kind() != TimelineVisibleRowKind.GROUP_HEADER;
	}

	static void adjust(TimelineTrackListState state, TimelineLayout layout, float screenY, float delta) {
		if (state == null || layout == null || delta == 0f) {
			return;
		}
		float before = state.getAudioRowHeight();
		int rowsAbove = contentRowsAbove(layout, screenY);
		state.adjustAudioRowHeight(delta);
		float applied = state.getAudioRowHeight() - before;
		anchorScroll(applied, rowsAbove);
	}

	static void reset(TimelineTrackListState state, TimelineLayout layout, float screenY) {
		if (state == null || layout == null) {
			return;
		}
		float before = state.getAudioRowHeight();
		int rowsAbove = contentRowsAbove(layout, screenY);
		state.resetAudioRowHeight();
		anchorScroll(state.getAudioRowHeight() - before, rowsAbove);
	}

	private static void anchorScroll(float heightDelta, int contentRowsAbove) {
		if (heightDelta == 0f || contentRowsAbove <= 0) {
			return;
		}
		ImGui.setScrollY(ImGui.getScrollY() + heightDelta * contentRowsAbove);
	}

	private static int contentRowsAbove(TimelineLayout layout, float screenY) {
		TimelineVisibleRowModel model = layout.visibleRowModel();
		if (model == null || model.visibleRowCount() <= 0) {
			return 0;
		}
		float localY = screenY - layout.contentTop;
		int vis = model.layout().findVisibleRowAtY(localY);
		if (vis <= 0) {
			return 0;
		}
		int count = 0;
		for (int i = 0; i < vis; i++) {
			int logical = model.layout().logicalIndexForVisible(i);
			if (logical < 0 || logical >= model.rowsInOrder().size()) {
				continue;
			}
			TimelineVisibleRow row = model.rowsInOrder().get(logical);
			if (row != null && row.kind() != TimelineVisibleRowKind.GROUP_HEADER) {
				count++;
			}
		}
		return count;
	}

	private static TimelineVisibleRow rowAt(TimelineLayout layout, float screenY) {
		if (layout == null) {
			return null;
		}
		TimelineVisibleRowModel model = layout.visibleRowModel();
		if (model == null || model.visibleRowCount() <= 0) {
			return null;
		}
		float localY = screenY - layout.contentTop;
		int vis = model.layout().findVisibleRowAtY(localY);
		if (vis < 0) {
			return null;
		}
		int logical = model.layout().logicalIndexForVisible(vis);
		if (logical < 0 || logical >= model.rowsInOrder().size()) {
			return null;
		}
		return model.rowsInOrder().get(logical);
	}
}
