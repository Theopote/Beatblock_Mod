package com.beatblock.timeline.interaction;

import com.beatblock.ui.panels.TimelinePanel;
import imgui.flag.ImGuiWindowFlags;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineWheelArbitrationTest {

	@Test
	void plainWheelOnlyScrolls() {
		assertEquals(
			TimelineWheelArbitration.Action.VERTICAL_SCROLL,
			TimelineWheelArbitration.decide(false, false, false, 1f, 0f));
	}

	@Test
	void altWheelOnlyChangesHeightIncludingAtLimits() {
		assertEquals(
			TimelineWheelArbitration.Action.TRACK_HEIGHT,
			TimelineWheelArbitration.decide(false, true, false, -1f, 0f));
		assertEquals(
			TimelineWheelArbitration.Action.TRACK_HEIGHT,
			TimelineWheelArbitration.decide(false, true, false, 1f, 0f));
	}

	@Test
	void ctrlAndShiftDoNotChangeHeight() {
		assertEquals(
			TimelineWheelArbitration.Action.TIME_ZOOM,
			TimelineWheelArbitration.decide(true, false, false, 1f, 0f));
		assertEquals(
			TimelineWheelArbitration.Action.TIME_PAN,
			TimelineWheelArbitration.decide(false, false, true, 1f, 0f));
	}

	@Test
	void overlappingModifiersPickOneAction() {
		assertEquals(
			TimelineWheelArbitration.Action.TIME_ZOOM,
			TimelineWheelArbitration.decide(true, true, true, 1f, 1f));
		assertEquals(
			TimelineWheelArbitration.Action.TRACK_HEIGHT,
			TimelineWheelArbitration.decide(false, true, true, -1f, 1f));
	}

	@Test
	void releasingAltRestoresVerticalScroll() {
		assertEquals(
			TimelineWheelArbitration.Action.VERTICAL_SCROLL,
			TimelineWheelArbitration.decide(false, false, false, 1f, 0f));
	}

	@Test
	void timelineChildOptsOutOfNativeWheelScroll() {
		int flags = TimelinePanel.trackAreaChildFlags();
		assertTrue((flags & ImGuiWindowFlags.NoScrollWithMouse) != 0);
	}

	@Test
	void verticalDeltaFollowsImGuiFontStep() {
		assertEquals(65f, TimelineWheelArbitration.verticalScrollDelta(1f, 13f), 1e-4f);
	}
}
