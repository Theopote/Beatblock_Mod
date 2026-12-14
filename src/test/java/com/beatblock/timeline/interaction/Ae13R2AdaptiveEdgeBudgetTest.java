package com.beatblock.timeline.interaction;

import com.beatblock.timeline.rendering.EventRenderer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Package-private adaptive edge budget checks for AE.1.3 R2 (BB-359 / BB-362). */
class Ae13R2AdaptiveEdgeBudgetTest {

	@Test
	void adaptiveEdgeBudgetCollapsesOnNarrowBars() {
		float marker = EventRenderer.impactMarkerHitPx();
		assertEquals(0f, AnimationEventBarHitTest.adaptiveEdgeBudget(4f, marker), 1e-3);
		assertEquals(0f, AnimationEventBarHitTest.adaptiveEdgeBudget(8f, marker), 1e-3);
		assertTrue(AnimationEventBarHitTest.adaptiveEdgeBudget(20f, marker) >= 2f);
		assertTrue(AnimationEventBarHitTest.adaptiveEdgeBudget(100f, marker) <= 6f);
	}
}
