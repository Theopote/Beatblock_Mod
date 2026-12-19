package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowKind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ee253aTrackHeightTest {

	@Test
	void heightCanDecreaseBelowDefaultAndStopsAtMinimum() {
		TimelineTrackListState state = new TimelineTrackListState();
		assertEquals(TimelineLayout.ROW_HEIGHT, state.getAudioRowHeight(), 1e-4f);
		state.adjustAudioRowHeight(-4f);
		assertEquals(18f, state.getAudioRowHeight(), 1e-4f);
		state.adjustAudioRowHeight(-100f);
		assertEquals(state.getAudioRowHeightMin(), state.getAudioRowHeight(), 1e-4f);
		state.adjustAudioRowHeight(2f);
		assertTrue(state.getAudioRowHeight() > state.getAudioRowHeightMin());
	}

	@Test
	void contentRowsShareHeightAndGroupHeadersStayFixed() {
		Timeline timeline = Timeline.createDefault();
		TimelineTrackListState state = new TimelineTrackListState();
		state.setAudioRowHeight(40f);
		var model = TimelineVisibleRowBuilder.build(
			timeline, state, List.of(), List.of(), List.of(), List.of());
		boolean sawContent = false;
		for (TimelineVisibleRow row : model.rowsInOrder()) {
			if (row.kind() == TimelineVisibleRowKind.GROUP_HEADER) {
				assertEquals(TimelineLayout.ROW_HEIGHT, row.rowHeightPx(), 1e-4f);
			} else {
				sawContent = true;
				assertEquals(40f, row.rowHeightPx(), 1e-4f);
			}
		}
		assertTrue(sawContent);
	}

	@Test
	void resetRestoresDefaultHeight() {
		TimelineTrackListState state = new TimelineTrackListState();
		state.setAudioRowHeight(48f);
		state.resetAudioRowHeight();
		assertTrue(state.isAudioRowHeightDefault());
	}
}
