package com.beatblock.timeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineMetadataTest {

	@Test
	void getBpmReadsNumericMetadata() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 128.0);
		assertEquals(128.0, timeline.getBpm(), 1e-9);
	}

	@Test
	void getBpmReturnsZeroWhenUnset() {
		assertEquals(0.0, Timeline.createDefault().getBpm(), 1e-9);
	}

	@Test
	void blockAnimationFeatureTrackHelpers() {
		String trackId = Timeline.blockAnimationFeatureTrackId("kick");
		assertTrue(Timeline.isBlockAnimationFeatureTrackId(trackId));
		assertEquals("kick", Timeline.blockAnimationFeatureKeyFromTrackId(trackId));
	}

	@Test
	void unchangedMetadataDoesNotBumpRevision() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 120.0);
		long gen = timeline.getDocumentGeneration();
		timeline.setMetadata("bpm", 120.0);
		assertEquals(gen, timeline.getDocumentGeneration());
		timeline.setMetadata("bpm", 128.0);
		assertTrue(timeline.getDocumentGeneration() > gen);
	}

	@Test
	void runtimeMetadataDoesNotBumpRevision() {
		Timeline timeline = Timeline.createDefault();
		long gen = timeline.getDocumentGeneration();
		timeline.setMetadata("activeAudioClipId", "clip-a");
		timeline.setMetadata("awaitingAnalyzedBeatmap", "key");
		timeline.setMetadata("clipLabel_clip-a", "Intro");
		assertEquals(gen, timeline.getDocumentGeneration());
		assertEquals("clip-a", timeline.getMetadata("activeAudioClipId"));
	}
}
