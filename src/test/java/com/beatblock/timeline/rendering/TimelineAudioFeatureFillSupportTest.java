package com.beatblock.timeline.rendering;

import com.beatblock.BeatBlock;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatmapMeta;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineAudioFeatureFillSupportTest {

	@TempDir
	Path temp;

	@BeforeEach
	void setUp() {
		AudioAssetManager.getInstance().bindContext(() -> BeatBlockContext.builder().build());
	}

	@AfterEach
	void tearDown() {
		AudioAssetManager manager = AudioAssetManager.getInstance();
		for (AudioAsset asset : java.util.List.copyOf(manager.getAssets())) {
			manager.remove(asset.getId());
		}
		manager.bindContext(BeatBlock::getContext);
	}

	@Test
	void computeNextClipStartOffsetUsesMaxClipEnd() {
		Timeline timeline = Timeline.createDefault();
		TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0, 3.0);
		TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 5.0, 8.0);

		assertEquals(8.0, TimelineAudioFeatureFillSupport.computeNextClipStartOffset(timeline), 1e-9);
	}

	@Test
	void shiftFeatureEventsByOffsetMovesEvents() {
		Timeline timeline = Timeline.createDefault();
		timeline.addFeatureEvent("kick", new FeatureEvent(1.0, 0.5f));

		TimelineAudioFeatureFillSupport.shiftFeatureEventsByOffset(timeline, 2.0);

		assertEquals(3.0, timeline.getFeatureTracks().get("kick").getEvents().getFirst().getTimeSeconds(), 1e-9);
	}

	@Test
	void trimmedClipFeatureEventsUseSourceRange() throws Exception {
		Path audio = Files.write(temp.resolve("trim-map.wav"), new byte[]{1, 2, 3});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		asset.setDurationSeconds(20.0);

		Timeline timeline = Timeline.createDefault();
		var clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 5.0, 9.0);
		TimelineAudioBindingSupport.bindClipAudio(timeline, clip.getId(), asset, audio.toString(), true);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 2.0);

		timeline.addFeatureEvent("kick", new FeatureEvent(1.0, 0.4f)); // before window
		timeline.addFeatureEvent("kick", new FeatureEvent(3.0, 0.8f)); // in window
		timeline.addFeatureEvent("kick", new FeatureEvent(7.0, 0.6f)); // after window

		TimelineAudioFeatureFillSupport.remapFeatureEventsForAudioClips(
			timeline, asset.getId(), TimelineAudioFeatureFillSupport.buildAudioAssetKey(asset));

		var events = timeline.getFeatureTracks().get("kick").getEvents();
		assertEquals(1, events.size());
		assertEquals(6.0, events.getFirst().getTimeSeconds(), 1e-9); // 5 + 3 - 2
	}

	@Test
	void repeatedAssetClipsMapFeaturesIndependently() throws Exception {
		Path audio = Files.write(temp.resolve("multi-clip.wav"), new byte[]{1, 2, 3});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		asset.setDurationSeconds(30.0);
		String key = TimelineAudioFeatureFillSupport.buildAudioAssetKey(asset);

		Timeline timeline = Timeline.createDefault();
		var left = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 4.0);
		var right = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 10.0, 14.0);
		TimelineAudioBindingSupport.bindClipAudio(timeline, left.getId(), asset, audio.toString(), true);
		TimelineAudioBindingSupport.bindClipAudio(timeline, right.getId(), asset, audio.toString(), true);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, left.getId(), 0.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, right.getId(), 4.0);

		timeline.addFeatureEvent("kick", new FeatureEvent(1.0, 0.5f));
		timeline.addFeatureEvent("kick", new FeatureEvent(5.0, 0.7f));

		TimelineAudioFeatureFillSupport.remapFeatureEventsForAudioClips(timeline, asset.getId(), key);

		var events = timeline.getFeatureTracks().get("kick").getEvents();
		assertEquals(2, events.size());
		assertEquals(1.0, events.get(0).getTimeSeconds(), 1e-9); // left: 0 + 1 - 0
		assertEquals(11.0, events.get(1).getTimeSeconds(), 1e-9); // right: 10 + 5 - 4
	}

	@Test
	void normalizeAudioPathPreservesCaseAndTrims() {
		String raw = "  " + temp.resolve("Music").resolve("Track.WAV") + "  ";
		String normalized = TimelineAudioFeatureFillSupport.normalizeAudioPath(raw);
		assertNotNull(normalized);
		assertTrue(normalized.contains("Track.WAV"), "case must be preserved: " + normalized);
		assertFalse(normalized.startsWith(" ") || normalized.endsWith(" "));
	}

	@Test
	void saveAndRestoreFeatureEventsRoundTrip() {
		Timeline timeline = Timeline.createDefault();
		timeline.addFeatureEvent("snare", new FeatureEvent(2.0, 0.7f));
		var saved = TimelineAudioFeatureFillSupport.saveFeatureEvents(timeline);
		timeline.clearFeatureTracks();
		assertTrue(timeline.getFeatureTracks().isEmpty());

		TimelineAudioFeatureFillSupport.restoreFeatureEvents(timeline, saved);

		assertEquals(1, timeline.getFeatureTracks().get("snare").getEvents().size());
		assertEquals(2.0, timeline.getFeatureTracks().get("snare").getEvents().getFirst().getTimeSeconds(), 1e-9);
	}

	@Test
	void buildBeatmapApplySignatureIncludesPathAndGeneratedAt() {
		BeatmapMeta meta = new BeatmapMeta(
			"song.wav", 60_000, 120, 1.0, "4/4", 44_100, "2026-01-01T00:00:00Z", "", null, null, null);
		Beatmap beatmap = new Beatmap(
			1, meta, java.util.List.of(), java.util.List.of(), null, null);
		beatmap.beatmapFilePath = Path.of("C:/music/song.beatmap.json");

		String sig = TimelineAudioFeatureFillSupport.buildBeatmapApplySignature("c:/music/song.wav", beatmap);

		assertTrue(sig.startsWith("c:/music/song.wav|"));
		assertTrue(sig.endsWith("|2026-01-01T00:00:00Z"));
		assertTrue(sig.contains("song.beatmap.json"));
	}

	@Test
	void timelineRenderingDoesNotProbeFilesystem() throws Exception {
		Path audio = Files.write(temp.resolve("render.wav"), new byte[]{1, 2, 3});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		Files.deleteIfExists(audio);

		String key = TimelineAudioFeatureFillSupport.buildAudioAssetKey(asset);
		assertNotNull(key);
		for (int i = 0; i < 50; i++) {
			assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByAudioKey(key));
			assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByIdOrKey(asset.getId(), null));
			assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByIdOrKey(asset.getId(), key));
			assertNull(TimelineAudioFeatureFillSupport.findAssetByIdOrKey(asset.getId(), "missing-key"));
		}
	}

	@Test
	void missingAssetDoesNotTriggerRepeatedFilesystemQueries() {
		String missing = TimelineAudioFeatureFillSupport.normalizeAudioPath(temp.resolve("gone.wav").toString());
		assertNotNull(missing);
		for (int i = 0; i < 100; i++) {
			assertNull(TimelineAudioFeatureFillSupport.findAssetByAudioKey(missing));
			assertNull(TimelineAudioFeatureFillSupport.findAssetByIdOrKey("no-such-id", missing));
		}
	}

	@Test
	void caseDistinctAudioFilesRemainDistinct() throws Exception {
		Path upper = Files.write(temp.resolve("CaseA.wav"), new byte[]{1});
		Path lower = temp.resolve("casea.wav");
		boolean createdDistinct;
		try {
			createdDistinct = !Files.isSameFile(upper, Files.write(lower, new byte[]{2}));
		} catch (Exception ex) {
			createdDistinct = false;
		}
		org.junit.jupiter.api.Assumptions.assumeTrue(createdDistinct,
			"filesystem cannot host case-distinct siblings");

		AudioAsset a = AudioAssetManager.getInstance().addFromPath(upper.toString());
		AudioAsset b = AudioAssetManager.getInstance().addFromPath(lower.toString());
		assertNotNull(a);
		assertNotNull(b);
		assertNotEquals(a.getId(), b.getId());

		String keyA = TimelineAudioFeatureFillSupport.buildAudioAssetKey(a);
		String keyB = TimelineAudioFeatureFillSupport.buildAudioAssetKey(b);
		assertNotEquals(keyA, keyB);
		assertSame(a, TimelineAudioFeatureFillSupport.findAssetByAudioKey(keyA));
		assertSame(b, TimelineAudioFeatureFillSupport.findAssetByAudioKey(keyB));
	}

	@Test
	void pathAliasRegisteredByImportWithoutManualRegistration() throws Exception {
		Path audio = Files.write(temp.resolve("alias.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);

		String lexical = TimelineAudioFeatureFillSupport.normalizeAudioPath(audio.toString());
		String real = TimelineAudioFeatureFillSupport.normalizeAudioPath(audio.toRealPath().toString());
		assertNotNull(lexical);
		assertNotNull(real);
		assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByAudioKey(lexical));
		assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByAudioKey(real));
	}

	@Test
	void fileUriResolvesThroughProductionBinding() throws Exception {
		Path audio = Files.write(temp.resolve("uri.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);

		String plain = TimelineAudioFeatureFillSupport.normalizeAudioPath(audio.toString());
		String uriForm = TimelineAudioFeatureFillSupport.normalizeAudioPath(audio.toUri().toString());
		assertNotNull(plain);
		assertNotNull(uriForm);
		TimelineAudioBindingSupport.bindMainAudio(
			Timeline.createDefault(), asset, audio.toUri().toString(), null, true);
		assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByAudioKey(plain));
		assertSame(asset, TimelineAudioFeatureFillSupport.findAssetByAudioKey(uriForm));
	}

	@Test
	void conflictingAssetIdAndAudioPathDoesNotUseWrongBeatmap() throws Exception {
		Path first = Files.write(temp.resolve("first.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("second.wav"), new byte[]{2});
		AudioAsset a = AudioAssetManager.getInstance().addFromPath(first.toString());
		AudioAsset b = AudioAssetManager.getInstance().addFromPath(second.toString());
		assertNotNull(a);
		assertNotNull(b);

		BeatmapMeta meta = new BeatmapMeta(
			"first.wav", 1_000, 120, 1.0, "4/4", 44_100, "2026-01-01T00:00:00Z", "", null, null, null);
		Beatmap beatmap = new Beatmap(1, meta, java.util.List.of(), java.util.List.of(), null, null);
		a.setBeatmap(beatmap);

		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", second.toString());
		timeline.setMetadata("audioAssetId", a.getId());

		AudioAsset matched = TimelineAudioFeatureFillSupport.findAssetByIdOrKey(
			String.valueOf(timeline.getMetadata("audioAssetId")),
			TimelineAudioFeatureFillSupport.getTimelineAudioPathKey(timeline)
		);
		assertNull(matched, "conflicting id/path must not return the wrong beatmap asset");
	}

	@Test
	void projectRelativeAudioPathResolvesCorrectly() throws Exception {
		Path project = Files.createDirectory(temp.resolve("proj"));
		Path song = Files.write(project.resolve("song.wav"), new byte[]{1});
		Files.write(temp.resolve("escape.wav"), new byte[]{9});
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", "song.wav");
		TimelineAudioBindingSupport.rebuildRuntimeBindings(timeline, project);

		String assetId = String.valueOf(timeline.getMetadata("audioAssetId"));
		assertNotNull(AudioAssetManager.getInstance().findById(assetId));
		AudioAsset bound = TimelineAudioFeatureFillSupport.findAssetByIdOrKey(
			assetId, TimelineAudioFeatureFillSupport.getTimelineAudioPathKey(timeline));
		assertNotNull(bound);
		assertTrue(Files.isSameFile(bound.getPath(), song), "relative song.wav must resolve inside project");

		timeline.setMetadata("audioPath", "../escape.wav");
		timeline.setMetadata("audioAssetId", assetId);
		TimelineAudioBindingSupport.rebuildRuntimeBindings(timeline, project);
		assertNull(timeline.getMetadata("audioAssetId"), "path outside project root must not bind");
	}

	@Test
	void projectReloadRebuildsRuntimeAssetBinding() throws Exception {
		Path project = Files.createDirectory(temp.resolve("reload-proj"));
		Path audio = Files.write(project.resolve("reload.wav"), new byte[]{1});
		AudioAsset first = AudioAssetManager.getInstance().addFromEmbeddedPath(audio.toString(), project);
		assertNotNull(first);
		String staleId = first.getId();
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", "reload.wav");
		TimelineAudioBindingSupport.rebuildRuntimeBindings(timeline, project);
		assertEquals(staleId, String.valueOf(timeline.getMetadata("audioAssetId")));

		AudioAssetManager.getInstance().remove(staleId);
		assertNull(AudioAssetManager.getInstance().findById(staleId));
		TimelineAudioBindingSupport.rebuildRuntimeBindings(timeline, project);
		String rebuiltId = String.valueOf(timeline.getMetadata("audioAssetId"));
		assertNotEquals(staleId, rebuiltId);
		assertNotNull(AudioAssetManager.getInstance().findById(rebuiltId));
	}

	@Test
	void unverifiedPathDoesNotAcceptAssetIdAlone() throws Exception {
		Path audio = Files.write(temp.resolve("known.wav"), new byte[]{1});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		assertNotNull(asset);
		assertNull(TimelineAudioBindingSupport.resolveBoundAsset(asset.getId(), "unregistered-new-path.wav"));
		assertSame(asset, TimelineAudioBindingSupport.resolveBoundAsset(asset.getId(), null));
	}
}
