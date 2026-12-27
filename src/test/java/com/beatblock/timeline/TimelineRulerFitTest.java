package com.beatblock.timeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimelineRulerFitTest {
	@Test
	void oneMinuteShowKeepsManualZoomUntilExplicitFitUsesRulerWidth() {
		var editor = new TimelineEditor(Timeline.createDefault());
		var view = editor.getViewState();
		editor.applyRulerFit(60, 900);
		assertEquals(15f, view.getZoom());
		view.setZoom(40f);
		editor.applyRulerFit(60, 900);
		assertEquals(40f, view.getZoom());

		view.setViewStartTimeSeconds(12);
		editor.requestFitToDuration();
		editor.applyRulerFit(60, 0);
		assertEquals(40f, view.getZoom());
		editor.applyRulerFit(60, 1200);
		assertEquals(20f, view.getZoom());
		assertEquals(0.0, view.getViewStartTimeSeconds());
		view.setZoom(30f);
		editor.applyRulerFit(60, 1200);
		assertEquals(30f, view.getZoom());
	}
}
