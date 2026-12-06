package com.beatblock.timeline.project;

import com.beatblock.timeline.Timeline;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineClipMetadataPersistenceTest {

	@Test
	void roundTripsAudioClipMetadataAndClearsStaleKeys() {
		Timeline original = Timeline.createDefault();
		original.setMetadata("clipLabel_a", "Intro");
		original.setMetadata("clipAudioPath_a", "C:/a.wav");
		original.setMetadata("clipAudioKey_a", "key-a");
		original.setMetadata("clipAudioSourceStartSeconds_a", "3.5");
		original.setMetadata("audioRootClipId", "a");
		original.setMetadata("audioAssetId", "asset-a");
		original.setMetadata("unrelated", "keep-me");

		JsonObject json = TimelineClipMetadataPersistence.toJson(original);
		assertTrue(json.has("clipLabel_a"));
		assertTrue(json.has("clipAudioSourceStartSeconds_a"));
		assertFalse(json.has("unrelated"));

		Timeline restored = Timeline.createDefault();
		restored.setMetadata("clipLabel_old", "stale");
		restored.setMetadata("clipAudioSourceStartSeconds_old", "9");
		restored.setMetadata("unrelated", "session");
		TimelineClipMetadataPersistence.loadInto(restored, json);

		assertEquals("Intro", restored.getMetadata("clipLabel_a"));
		assertEquals("C:/a.wav", restored.getMetadata("clipAudioPath_a"));
		assertEquals("key-a", restored.getMetadata("clipAudioKey_a"));
		assertEquals("3.5", restored.getMetadata("clipAudioSourceStartSeconds_a"));
		assertEquals("a", restored.getMetadata("audioRootClipId"));
		assertEquals("asset-a", restored.getMetadata("audioAssetId"));
		assertNull(restored.getMetadata("clipLabel_old"));
		assertNull(restored.getMetadata("clipAudioSourceStartSeconds_old"));
		assertEquals("session", restored.getMetadata("unrelated"));
	}

	@Test
	void absentNullAndEmptyMetadataClearPersistedKeysOnly() {
		JsonElement[] sparseInputs = {null, JsonNull.INSTANCE, new JsonObject()};
		for (JsonElement input : sparseInputs) {
			Timeline timeline = Timeline.createDefault();
			timeline.setMetadata("clipLabel_stale", "Stale");
			timeline.setMetadata("audioAssetId", "stale-asset");
			timeline.setMetadata("unrelated", "keep");

			TimelineClipMetadataPersistence.loadInto(timeline, input);

			assertNull(timeline.getMetadata("clipLabel_stale"));
			assertNull(timeline.getMetadata("audioAssetId"));
			assertEquals("keep", timeline.getMetadata("unrelated"));
		}
	}
}
