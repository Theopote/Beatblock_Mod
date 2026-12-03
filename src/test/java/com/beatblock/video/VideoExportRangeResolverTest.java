package com.beatblock.video;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportRangeResolverTest {

	@Test
	void entireTimelineUsesZeroToDuration() {
		var res = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.ENTIRE_TIMELINE,
			80.0, false, 0, 0, List.of(), 0, 0, 5.0, 15.0
		);
		assertTrue(res.valid());
		assertEquals(0.0, res.startSeconds(), 1e-6);
		assertEquals(80.0, res.endSeconds(), 1e-6);
		assertNull(res.unavailableReasonKey());
	}

	@Test
	void currentLoopResolvesValidRangeAndClampsToDuration() {
		var valid = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.CURRENT_LOOP,
			60.0, true, 12.5, 75.0, List.of(), 0, 0, 0.0, 60.0
		);
		assertTrue(valid.valid());
		assertEquals(12.5, valid.startSeconds(), 1e-6);
		assertEquals(60.0, valid.endSeconds(), 1e-6);

		var missing = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.CURRENT_LOOP,
			60.0, false, 0.0, 0.0, List.of(), 0, 0, 0.0, 60.0
		);
		assertFalse(missing.valid());
		assertEquals("beatblock.export.range_mode.loop_unavailable", missing.unavailableReasonKey());
	}

	@Test
	void betweenMarkersResolvesOrderedMarkersAndRejectsInvalidStates() {
		List<VideoExportRangeResolver.MarkerPoint> markers = List.of(
			new VideoExportRangeResolver.MarkerPoint("m1", "Intro", 4.0),
			new VideoExportRangeResolver.MarkerPoint("m2", "Chorus", 24.5),
			new VideoExportRangeResolver.MarkerPoint("m3", "Drop", 42.0)
		);

		var valid = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.BETWEEN_MARKERS,
			60.0, false, 0, 0, markers, 0, 2, 0.0, 60.0
		);
		assertTrue(valid.valid());
		assertEquals(4.0, valid.startSeconds(), 1e-6);
		assertEquals(42.0, valid.endSeconds(), 1e-6);

		var reversed = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.BETWEEN_MARKERS,
			60.0, false, 0, 0, markers, 2, 1, 0.0, 60.0
		);
		assertFalse(reversed.valid());
		assertEquals("beatblock.export.range_mode.markers_order_invalid", reversed.unavailableReasonKey());

		var tooFew = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.BETWEEN_MARKERS,
			60.0, false, 0, 0, List.of(markers.getFirst()), 0, 0, 0.0, 60.0
		);
		assertFalse(tooFew.valid());
		assertEquals("beatblock.export.range_mode.markers_need_two", tooFew.unavailableReasonKey());
	}

	@Test
	void customPassesThroughCustomBounds() {
		var res = VideoExportRangeResolver.resolve(
			VideoExportRangeMode.CUSTOM,
			60.0, false, 0, 0, List.of(), 0, 0, 10.25, 25.75
		);
		assertTrue(res.valid());
		assertEquals(10.25, res.startSeconds(), 1e-6);
		assertEquals(25.75, res.endSeconds(), 1e-6);
	}
}
