package com.beatblock.timeline.interaction;

import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineViewPanInteractionTest {

	private static TimelineLayout sampleLayout() {
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 160f;
		layout.contentWidth = 640f;
		layout.contentTop = 60f;
		layout.contentHeight = 200f;
		layout.rulerLeft = 160f;
		layout.rulerWidth = 640f;
		layout.rulerTop = 24f;
		layout.rulerHeight = 36f;
		layout.trackHeaderLeft = 0f;
		layout.trackHeaderWidth = 160f;
		return layout;
	}

	@Test
	void applyDuringDragPansByMouseDeltaAndAdvancesAnchor() {
		TimelineViewState view = new TimelineViewState();
		view.setZoom(10f);
		view.setViewStartTimeSeconds(5.0);
		InteractionState state = new InteractionState();
		state.setMode(InteractionMode.PAN_VIEW);
		state.setMouseStart(200f, 80f);

		TimelineViewPanInteraction.applyDuringDrag(view, state, 240f);

		assertEquals(1.0, view.getViewStartTimeSeconds(), 1e-9);
		assertEquals(240f, state.getMouseStartX(), 1e-3);
		assertEquals(InteractionMode.PAN_VIEW, state.getMode());
	}

	@Test
	void applyDuringDragIgnoresWhenNotPanMode() {
		TimelineViewState view = new TimelineViewState();
		view.setZoom(10f);
		view.setViewStartTimeSeconds(5.0);
		InteractionState state = new InteractionState();
		state.setMode(InteractionMode.NONE);
		state.setMouseStart(200f, 80f);

		TimelineViewPanInteraction.applyDuringDrag(view, state, 240f);

		assertEquals(5.0, view.getViewStartTimeSeconds(), 1e-9);
	}

	@Test
	void finishClearsPanModeOnly() {
		InteractionState pan = new InteractionState();
		pan.setMode(InteractionMode.PAN_VIEW);
		TimelineViewPanInteraction.finish(pan);
		assertEquals(InteractionMode.NONE, pan.getMode());

		InteractionState scrub = new InteractionState();
		scrub.setMode(InteractionMode.SCRUB_TIME);
		TimelineViewPanInteraction.finish(scrub);
		assertEquals(InteractionMode.SCRUB_TIME, scrub.getMode());
	}

	@Test
	void isOverPanAreaCoversRulerAndContentButNotHeaderOnly() {
		TimelineLayout layout = sampleLayout();
		assertTrue(TimelineViewPanInteraction.isOverPanArea(layout, 200f, 40f));
		assertTrue(TimelineViewPanInteraction.isOverPanArea(layout, 200f, 100f));
		assertFalse(TimelineViewPanInteraction.isOverPanArea(layout, 40f, 100f));
	}

	@Test
	void tryBeginRejectsAltSoHeightResetKeepsOwnership() {
		TimelineLayout layout = sampleLayout();
		InteractionState state = new InteractionState();
		boolean started = TimelineViewPanInteraction.tryBegin(state, layout, 200f, 100f, true);
		assertFalse(started);
		assertEquals(InteractionMode.NONE, state.getMode());
	}
}
