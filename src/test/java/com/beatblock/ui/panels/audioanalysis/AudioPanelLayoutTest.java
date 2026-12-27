package com.beatblock.ui.panels.audioanalysis;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AudioPanelLayoutTest {
	@Test
	void collapsedListLeavesRoomForExpandButtonEvenInShortDock() {
		var layout = AudioAnalysisPanelRenderer.layout(240, -15, false, 0.5f);
		assertFalse(layout.stacked());
		assertTrue(layout.listHeight() > 0);
		assertEquals(240f, layout.listWidth() + AudioAnalysisPanelImGui.ICON_BTN);
	}

	@Test
	void narrowDockGivesBothSectionsFullWidth() {
		var layout = AudioAnalysisPanelRenderer.layout(280, 320, true, 0.7f);
		assertTrue(layout.stacked());
		assertEquals(280f, layout.listWidth());
		assertEquals(280f, layout.detailWidth());
		assertTrue(layout.detailHeight() + layout.listHeight() <= 320);
	}

	@Test
	void wideDockKeepsBothSidesAccessibleAtDragLimits() {
		for (float ratio : new float[]{-1f, 0.35f, 2f}) {
			var layout = AudioAnalysisPanelRenderer.layout(650, 400, true, ratio);
			assertFalse(layout.stacked());
			assertTrue(layout.listWidth() >= AudioAnalysisPanelImGui.MIN_LIST_PANEL_WIDTH);
			assertTrue(layout.detailWidth() >= AudioAnalysisPanelImGui.MIN_DETAIL_PANEL_WIDTH);
			assertEquals(650f, layout.listWidth() + layout.detailWidth() + AudioAnalysisPanelImGui.PANEL_GAP);
		}
	}
}
