package com.beatblock.client;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.5.1 settle leftovers: cumulative deferred stats vs journal/BUILD gates (BB-156 / BB-157).
 */
class Phase151SettleLeftoversTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private BeatBlockContext context;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(30.0);
		editor = new TimelineEditor(timeline);
		context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.blockAnimationEngine(new BlockAnimationEngine())
			.build();
		BeatBlockClientDriver.install(() -> context);
	}

	@AfterEach
	void tearDown() {
		BeatBlockClientDriver.stopDriving();
		BeatBlockClientDriver.resetForTests();
	}

	@Test
	void resolvedDeferredMutationsAllowTransportResume() {
		BeatBlockClientDriver.setReconstructAwaitingEngineTickForTests(false);
		// Cumulative deferred stats alone must not keep settle WAITING (BB-156).
		BeatBlockClientDriver.recordMutationReceiptForTests(
			MutationReceipt.fromCounts(4, 2, 0, 2, 0));
		assertFalse(BeatBlockClientDriver.activeJournalForTests().needsRetry());
		assertEquals(
			ReconstructSettle.READY,
			BeatBlockClientDriver.reconstructionSettleForTests(1.0));
	}

	@Test
	void failedReconstructStopsAuthoritativeWrites() {
		BeatBlockClientDriver.setReconstructAwaitingEngineTickForTests(true);
		BeatBlockClientDriver.onReconstructionSettleFailedForTests();

		assertEquals(WorldRestorePhase.FAILED, BeatBlockClientDriver.worldRestorePhaseForTests());
		assertFalse(BeatBlockClientDriver.reconstructAwaitingEngineTickForTests());
		assertTrue(
			BeatBlockClientDriver.blocksPerformanceMutationRetry(),
			"FAILED phase must gate authoritative performance writes");
		assertEquals(
			com.beatblock.timeline.playback.PlaybackPhase.FAILED,
			editor.getPlaybackSession().phase());
	}
}
