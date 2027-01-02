package com.beatblock.timeline.project;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.DensityCurve;
import com.beatblock.automap.choreography.SectionEditProfile;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.GlobalEvent;
import com.beatblock.timeline.GlobalEventType;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.project.migration.OscSchemaVersions;
import com.beatblock.util.BoundedJsonReader;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.GsonBuilder;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OscProjectStoreTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@TempDir
	Path tempDir;

	@Test
	void malformedMarkerDoesNotDiscardFollowingValidMarkers() throws Exception {
		Path file = tempDir.resolve("partially-damaged-markers.osc");
		Files.writeString(file, """
			{"format":"beatblock.osc","schemaVersion":5,"markers":[
			  {"id":"later","timeSeconds":8},
			  null,
			  {"timeSeconds":"invalid"},
			  {"id":"earlier","timeSeconds":2}
			]}
			""");

		assertEquals(List.of("earlier", "later"), OscProjectStore.load(file).getMarkers()
			.stream().map(TimelineMarker::getId).toList());
	}

	@Test
	void nonFiniteMarkerTimesAreSkippedWithoutDiscardingValidMarkers() throws Exception {
		Path file = tempDir.resolve("non-finite-markers.osc");
		Files.writeString(file, """
			{"format":"beatblock.osc","schemaVersion":5,"markers":[
			  {"timeSeconds":"NaN"},
			  {"timeSeconds":1e309},
			  {"id":"valid","timeSeconds":3}
			]}
			""");

		assertEquals(List.of("valid"), OscProjectStore.load(file).getMarkers()
			.stream().map(TimelineMarker::getId).toList());
	}

	@Test
	void saveWritesSchemaVersion4NotLegacyVersion() throws Exception {
		Path file = tempDir.resolve("schema.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.setName("Schema");
		OscProjectStore.save(file, timeline);

		JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		assertEquals(OscSchemaVersions.FORMAT, root.get("format").getAsString());
		assertEquals(OscSchemaVersions.CURRENT, root.get("schemaVersion").getAsInt());
		assertFalse(root.has("version"));
	}

	@Test
	void roundTripsProjectMetadataAndMarkers() throws Exception {
		Path file = tempDir.resolve("demo.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.setName("Demo Show");
		timeline.setMetadata("audioPath", "C:/music/track.mp3");
		timeline.setMetadata("projectId", "proj-123");
		timeline.addMarker(new TimelineMarker("mk1", 12.5, "Drop", MarkerType.DROP));

		OscProjectStore.save(file, timeline);

		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);

		assertEquals("proj-123", loaded.getProjectId());
		assertEquals("Demo Show", loaded.getTimelineName());
		assertTrue(loaded.getAudioPath().replace('\\', '/').endsWith("track.mp3"));
		assertEquals(1, loaded.getMarkers().size());
		assertEquals("mk1", loaded.getMarkers().getFirst().getId());
		assertEquals(12.5, loaded.getMarkers().getFirst().getTimeSeconds(), 1e-6);
		assertEquals(MarkerType.DROP, loaded.getMarkers().getFirst().getType());
		assertEquals(com.beatblock.timeline.MarkerOrigin.MANUAL, loaded.getMarkers().getFirst().getOrigin());
		assertEquals(com.beatblock.timeline.MarkerEditState.USER_EDITED, loaded.getMarkers().getFirst().getEditState());
	}

	@Test
	void roundTripsMarkerOriginAndEditState() throws Exception {
		Path file = tempDir.resolve("marker-provenance.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.addMarker(new TimelineMarker(
			"sec1",
			4.0,
			"SECTION INTRO",
			MarkerType.SECTION,
			com.beatblock.timeline.MarkerOrigin.AUDIO_ANALYSIS,
			com.beatblock.timeline.MarkerEditState.GENERATED
		));
		OscProjectStore.save(file, timeline);

		JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		JsonObject markerJson = root.getAsJsonArray("markers").get(0).getAsJsonObject();
		assertEquals("AUDIO_ANALYSIS", markerJson.get("origin").getAsString());
		assertEquals("GENERATED", markerJson.get("editState").getAsString());

		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);
		assertEquals(com.beatblock.timeline.MarkerOrigin.AUDIO_ANALYSIS, loaded.getMarkers().getFirst().getOrigin());
		assertEquals(com.beatblock.timeline.MarkerEditState.GENERATED, loaded.getMarkers().getFirst().getEditState());
	}

	@Test
	void legacyMarkersWithoutOriginDefaultToManualUserEdited() throws Exception {
		Path file = tempDir.resolve("legacy-marker.osc");
		Files.writeString(file, """
			{
			  "format": "beatblock.osc",
			  "schemaVersion": 3,
			  "projectId": "legacy",
			  "timelineName": "Legacy",
			  "audioPath": "",
			  "durationSeconds": 10,
			  "bpm": 120,
			  "markers": [
			    { "id": "old", "timeSeconds": 1.0, "name": "SECTION A", "type": "SECTION" }
			  ]
			}
			""", StandardCharsets.UTF_8);

		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);
		assertEquals(1, loaded.getMarkers().size());
		assertEquals(com.beatblock.timeline.MarkerOrigin.MANUAL, loaded.getMarkers().getFirst().getOrigin());
		assertEquals(com.beatblock.timeline.MarkerEditState.USER_EDITED, loaded.getMarkers().getFirst().getEditState());
	}

	@Test
	void roundTripsAudioClipsAndClipMetadata() throws Exception {
		Path file = tempDir.resolve("audio-clips.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.setName("Audio Show");
		timeline.setMetadata("audioPath", "C:/music/show.wav");
		timeline.setMetadata("audioAssetId", "asset-show");
		Track audio = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		Clip clip = new Clip("clip-a", 0.0, 12.0);
		audio.addClip(clip);
		timeline.setMetadata("audioRootClipId", clip.getId());
			timeline.setMetadata("clipLabel_" + clip.getId(), "Verse");
			timeline.setMetadata("clipAudioPath_" + clip.getId(), "C:/music/show.wav");
			timeline.setMetadata("clipAudioKey_" + clip.getId(), "key-show");
			timeline.setMetadata("clipAudioSourceStartSeconds_" + clip.getId(), "2.25");

			OscProjectStore.save(file, timeline);

			JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
			assertTrue(root.has("clipMetadata"));
			assertTrue(root.has("animationTracks"));
			assertEquals("2.25", root.getAsJsonObject("clipMetadata")
				.get("clipAudioSourceStartSeconds_clip-a").getAsString());

			Timeline restored = Timeline.createDefault();
			restored.getTrack(Timeline.TRACK_ID_AUDIO).addClip(new Clip("stale", 0.0, 1.0));
			restored.setMetadata("clipLabel_stale", "gone");
			OscProjectStore.load(file, null, restored);

			Track restoredAudio = restored.getTrack(Timeline.TRACK_ID_AUDIO);
			assertEquals(1, restoredAudio.getClips().size());
			Clip restoredClip = restoredAudio.getClips().getFirst();
			assertEquals("clip-a", restoredClip.getId());
			assertEquals(0.0, restoredClip.getStartTimeSeconds(), 1e-9);
			assertEquals(12.0, restoredClip.getEndTimeSeconds(), 1e-9);
			assertEquals("Verse", restored.getMetadata("clipLabel_clip-a"));
			assertEquals("C:/music/show.wav", String.valueOf(restored.getMetadata("clipAudioPath_clip-a")).replace('\\', '/'));
			assertEquals("key-show", restored.getMetadata("clipAudioKey_clip-a"));
			assertEquals(2.25, com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.getSourceStartSeconds(restored, "clip-a"), 1e-9);
			assertEquals("clip-a", restored.getMetadata("audioRootClipId"));
			// Runtime asset IDs are rebuilt from paths; missing files leave soft ID cleared.
			assertNull(restored.getMetadata("audioAssetId"));
			assertEquals(null, restored.getMetadata("clipLabel_stale"));
		}

		@Test
		void audioClipSourceOffsetSurvivesOscSaveLoad() throws Exception {
			Path file = tempDir.resolve("audio-source-offset.osc");
			Timeline timeline = Timeline.createDefault();
			Track audio = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
			Clip left = new Clip("left", 0.0, 5.0);
			Clip right = new Clip("right", 5.0, 10.0);
			audio.addClip(left);
			audio.addClip(right);
			timeline.setMetadata("clipAudioPath_left", "C:/music/song.wav");
			timeline.setMetadata("clipAudioPath_right", "C:/music/song.wav");
			com.beatblock.timeline.rendering.TimelineAudioBindingSupport.setSourceStartSeconds(
				timeline, "left", 0.0);
			com.beatblock.timeline.rendering.TimelineAudioBindingSupport.setSourceStartSeconds(
				timeline, "right", 5.0);

			OscProjectStore.save(file, timeline);
			Timeline restored = Timeline.createDefault();
			OscProjectStore.load(file, null, restored);

			assertEquals(0.0, com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.getSourceStartSeconds(restored, "left"), 1e-9);
			assertEquals(5.0, com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.getSourceStartSeconds(restored, "right"), 1e-9);
		}

	@Test
	void loadsLegacyV1JsonWithoutVersionField() throws Exception {
		Path file = tempDir.resolve("legacy.osc");
		Files.writeString(file, """
			{
			  "projectId": "legacy-id",
			  "timelineName": "Legacy",
			  "audioPath": "/audio/old.wav"
			}
			""");

		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);

		assertEquals("legacy-id", loaded.getProjectId());
		assertEquals("Legacy", loaded.getTimelineName());
		assertEquals("/audio/old.wav", loaded.getAudioPath());
		assertTrue(loaded.getMarkers().isEmpty());
	}

	@Test
	void rejectsUnsupportedFutureVersion() throws Exception {
		Path file = tempDir.resolve("future-legacy.osc");
		Files.writeString(file, """
			{"version": 99, "projectId": "x"}
			""");

		assertThrows(Exception.class, () -> OscProjectStore.load(file));

		Path futureSchema = tempDir.resolve("future-schema.osc");
		Files.writeString(futureSchema, """
			{"schemaVersion": 99, "projectId": "x"}
			""");

		assertThrows(Exception.class, () -> OscProjectStore.load(futureSchema));
	}

	@Test
	void loadsLegacyV2OscThroughMigrationChain() throws Exception {
		Path file = tempDir.resolve("legacy-v2.osc");
		Files.writeString(file, """
			{
			  "version": 2,
			  "projectId": "v2-project",
			  "timelineName": "V2 Show",
			  "audioPath": "/music/v2.mp3",
			  "buildLayers": []
			}
			""");

		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);

		assertEquals("v2-project", loaded.getProjectId());
		assertEquals("V2 Show", loaded.getTimelineName());
		assertEquals("/music/v2.mp3", loaded.getAudioPath());
	}

	@Test
	void roundTripsStandaloneStageObjectsWhenManagerProvided() throws Exception {
		Path file = tempDir.resolve("standalone-stage.osc");
		StageObjectSystem stageObjects = new StageObjectSystem();
		BlockPos pos = new BlockPos(3, 64, 4);
		RuntimeStageObject standalone = StageObjectSystem.fromSelectionSnapshot(
			"building_1", "Building 1", List.of(pos), GroupSortingStrategy.RADIAL, 0.5);
		stageObjects.register(standalone);
		BuildLayerManager layers = new BuildLayerManager(stageObjects);

		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev-1", 1.0, 1.0, "bounce", "building_1", 1.0f,
			Map.of("eventOrigin", TimelineEventOrigin.GENERATED.name())));
		OscProjectStore.save(file, timeline, layers);

		JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		assertTrue(root.has("stageObjects"));
		assertEquals(1, root.getAsJsonArray("stageObjects").size());
		assertEquals("building_1", root.getAsJsonArray("stageObjects").get(0).getAsJsonObject().get("id").getAsString());

		StageObjectSystem restoredStages = new StageObjectSystem();
		BuildLayerManager restoredLayers = new BuildLayerManager(restoredStages);
		Timeline restoredTimeline = Timeline.createDefault();
		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file, restoredLayers, restoredTimeline);

		assertNotNull(restoredStages.get("building_1"));
		assertEquals("Building 1", restoredStages.get("building_1").getName());
		assertEquals(GroupSortingStrategy.RADIAL, restoredStages.get("building_1").getGroupSpec().getSortingStrategy());
		assertEquals("building_1", restoredTimeline.getAutoAnimationEvents().getFirst().getTargetObjectId());
		assertFalse(loaded.hasBrokenReferences());
	}

	@Test
	void schemaV5UnifiesLayerOwnedAndStandaloneStageObjectsWithoutDuplicatingBlocks() throws Exception {
		Path file = tempDir.resolve("mixed-stage.osc");
		StageObjectSystem stageObjects = new StageObjectSystem();
		BlockPos layerPos = new BlockPos(1, 64, 1);
		BlockPos standalonePos = new BlockPos(2, 64, 2);
		RuntimeStageObject layerStage = StageObjectSystem.fromBlocks("layer_stage", "Layer Stage", List.of(layerPos));
		stageObjects.register(layerStage);
		RuntimeStageObject standalone = StageObjectSystem.fromBlocks("solo_stage", "Solo", List.of(standalonePos));
		stageObjects.register(standalone);
		BuildLayerManager layers = new BuildLayerManager(stageObjects);
		layers.registerRestored(new BuildLayer(
			"layer-1", "Layer", layerStage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		OscProjectStore.save(file, Timeline.createDefault(), layers);

		JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		assertEquals(5, root.get("schemaVersion").getAsInt());
		JsonArray stageObjectsJson = root.getAsJsonArray("stageObjects");
		assertEquals(2, stageObjectsJson.size());
		JsonArray buildLayersJson = root.getAsJsonArray("buildLayers");
		assertEquals(1, buildLayersJson.size());
		JsonObject layer0 = buildLayersJson.get(0).getAsJsonObject();
		assertEquals("layer_stage", layer0.get("stageObjectId").getAsString());
		assertFalse(layer0.has("blocks"), "v5 buildLayers must reference stageObjectId instead of duplicating blocks");

		StageObjectSystem restoredStages = new StageObjectSystem();
		BuildLayerManager restoredLayers = new BuildLayerManager(restoredStages);
		OscProjectStore.applyRoot(OscProjectStore.readRoot(file), restoredLayers, Timeline.createDefault());
		assertNotNull(restoredStages.get("layer_stage"));
		assertNotNull(restoredStages.get("solo_stage"));
		assertEquals(List.of(layerPos), restoredLayers.get("layer-1").getStageObject().getBlocks());
	}

	@Test
	void loadsSchemaVersion3AndMigratesStandaloneStageObjects() throws Exception {
		Path file = tempDir.resolve("schema3-stage.osc");
		Files.writeString(file, """
			{
			  "format": "beatblock.osc",
			  "schemaVersion": 3,
			  "projectId": "schema3-stage",
			  "timelineName": "Schema3",
			  "audioPath": "",
			  "durationSeconds": 10,
			  "bpm": 120,
			  "markers": [],
			  "buildLayers": [],
			  "stageObjects": [
			    {
			      "id": "tower_1",
			      "name": "Tower",
			      "blocks": [{ "x": 0, "y": 64, "z": 0 }],
			      "groupSpec": {
			        "sourceType": "selection_snapshot",
			        "sortingStrategy": "SEQUENTIAL",
			        "staggerDelaySeconds": 0.0
			      }
			    }
			  ]
			}
			""", StandardCharsets.UTF_8);

		StageObjectSystem restoredStages = new StageObjectSystem();
		BuildLayerManager restoredLayers = new BuildLayerManager(restoredStages);
		OscProjectStore.load(file, restoredLayers);

		assertNotNull(restoredStages.get("tower_1"));
		assertEquals("Tower", restoredStages.get("tower_1").getName());
	}

	@Test
	void reportsBrokenReferencesAfterLoadWhenStageObjectMissing() throws Exception {
		Path file = tempDir.resolve("broken-target.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev-missing", 2.0, 1.0, "bounce", "ghost_stage", 1.0f,
			Map.of("eventOrigin", TimelineEventOrigin.GENERATED.name())));
		StageObjectSystem stages = new StageObjectSystem();
		OscProjectStore.save(file, timeline, new BuildLayerManager(stages));

		StageObjectSystem restoredStages = new StageObjectSystem();
		OscProjectStore.LoadedProject loaded = OscProjectStore.load(
			file, new BuildLayerManager(restoredStages), Timeline.createDefault());

		assertTrue(loaded.hasBrokenReferences());
		assertTrue(loaded.getTargetIntegrity().missingStageObjectIds().contains("ghost_stage"));
	}

	@Test
	void roundTripsBuildLayersWhenManagerProvided() throws Exception {
		Path file = tempDir.resolve("layers.osc");
		StageObjectSystem stageObjects = new StageObjectSystem();
		BlockPos pos = new BlockPos(1, 64, 2);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("stage-1", "Layer Object", List.of(pos));
		stageObjects.register(stage);
		BuildLayerManager layers = new BuildLayerManager(stageObjects);
		layers.registerRestored(new BuildLayer(
			"layer-1",
			"Test Layer",
			stage,
			LayerVisibilityState.FREE_VISIBLE,
			Map.of(),
			null
		));

		Timeline timeline = Timeline.createDefault();
		timeline.setName("Layer Project");
		OscProjectStore.save(file, timeline, layers);

		StageObjectSystem restoredStages = new StageObjectSystem();
		BuildLayerManager restoredLayers = new BuildLayerManager(restoredStages);
		OscProjectStore.load(file, restoredLayers);

		assertEquals(1, restoredLayers.getAll().size());
		assertEquals("layer-1", restoredLayers.getAll().iterator().next().getId());
	}

	@Test
	void roundTripsCapturedBlockStatesInBuildLayers() throws Exception {
		Path file = tempDir.resolve("layers-capture.osc");
		BlockPos pos = new BlockPos(2, 64, 3);
		StageObjectSystem stageObjects = new StageObjectSystem();
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("stage-cap", "Captured", List.of(pos));
		stageObjects.register(stage);
		BuildLayerManager layers = new BuildLayerManager(stageObjects);
		layers.registerRestored(new BuildLayer(
			"layer-cap",
			"Captured Layer",
			stage,
			LayerVisibilityState.FREE_HIDDEN,
			Map.of(pos, Blocks.DIAMOND_BLOCK.getDefaultState()),
			"clip-cap"
		));

		Timeline timeline = Timeline.createDefault();
		OscProjectStore.save(file, timeline, layers);

		StageObjectSystem restoredStages = new StageObjectSystem();
		BuildLayerManager restoredLayers = new BuildLayerManager(restoredStages);
		OscProjectStore.load(file, restoredLayers);

		BuildLayer loaded = restoredLayers.getAll().iterator().next();
		assertEquals("layer-cap", loaded.getId());
		assertEquals(LayerVisibilityState.FREE_HIDDEN, loaded.getState());
		assertEquals("clip-cap", loaded.getBoundClipId());
		assertEquals(Blocks.DIAMOND_BLOCK.getDefaultState(), loaded.getCapturedStates().get(pos));
	}

	@Test
	void roundTripsAnimationTracksWhenTimelineProvided() throws Exception {
		Path file = tempDir.resolve("animation.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev-auto", 2.5, 1.0, "build", "stage-x", 0.9f,
			Map.of("eventOrigin", TimelineEventOrigin.GENERATED.name(), "buildMode", "tower")));
		OscProjectStore.save(file, timeline);

		Timeline restored = Timeline.createDefault();
		OscProjectStore.load(file, null, restored);

		assertEquals(1, restored.getAutoAnimationEvents().size());
		assertEquals(2.5, restored.getAutoAnimationEvents().getFirst().getTimeSeconds(), 1e-9);
		assertEquals("stage-x", restored.getAutoAnimationEvents().getFirst().getTargetObjectId());
		assertEquals("tower", restored.getAutoAnimationEvents().getFirst().getParameters().get("buildMode"));
	}

	@Test
	void roundTripsCameraAndGlobalEventsInOsc() throws Exception {
		Path file = tempDir.resolve("camera-global.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.addCameraKeyframe(new com.beatblock.timeline.CameraKeyframe(2.0));
		timeline.addGlobalEvent(new GlobalEvent(5.0, GlobalEventType.LIGHTING, "Strobe"));
		OscProjectStore.save(file, timeline);

		Timeline restored = Timeline.createDefault();
		OscProjectStore.load(file, null, restored);

		assertEquals(1, restored.getCameraKeyframes().size());
		assertEquals(1, restored.getGlobalEvents().size());
		assertEquals("Strobe", restored.getGlobalEvents().getFirst().getName());
	}

	@Test
	void roundTripsChoreographyPlanInOsc() throws Exception {
		Path file = tempDir.resolve("choreography.osc");
		Timeline timeline = Timeline.createDefault();
		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(new ChoreographyPlan.SectionPlan(0, 16, SectionType.VERSE, "verse")),
			List.of(new ChoreographyPlan.StageRoleAssignment("low", "stage-a")),
			List.of(new ChoreographyPlan.MotionPhrase(2.0, "kick", "low", 0.8f, "bounce", 0.5, true, 4f, 0)),
			List.of(),
			List.of(),
			DensityCurve.uniform(1.0),
			List.of(SectionEditProfile.defaults(0).withCameraEnabled(false))
		);
		AutoMapConfig config = AutoMapConfig.builder().targetForFeature("low", "stage-a").build();
		ChoreographyPlanStore.save(timeline, plan, config);
		OscProjectStore.save(file, timeline);

		Timeline restored = Timeline.createDefault();
		OscProjectStore.load(file, null, restored);

		ChoreographyPlan loaded = ChoreographyPlanStore.loadPlan(restored);
		assertEquals(1, loaded.sections().size());
		assertEquals("verse", loaded.sections().getFirst().label());
		assertFalse(loaded.sectionEdits().getFirst().cameraEnabled());
		assertEquals("stage-a", ChoreographyPlanStore.loadConfig(restored).getTargetByNormalizedFeature().get("low"));
	}

	@Test
	void saveUsesAtomicWriteAndDoesNotLeaveTempFile() throws Exception {
		Path file = tempDir.resolve("atomic.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.setName("First");
		OscProjectStore.save(file, timeline);

		timeline.setName("Second");
		OscProjectStore.save(file, timeline);

		assertNoOscTempFiles(tempDir);
		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);
		assertEquals("Second", loaded.getTimelineName());
	}

	@Test
	void saveFailurePreservesOriginalFile() throws Exception {
		Path file = tempDir.resolve("preserve.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.setName("Original");
		OscProjectStore.save(file, timeline);

		Timeline broken = new Timeline() {
			@Override public String getName() { throw new RuntimeException("boom"); }
		};
		assertThrows(Exception.class, () -> OscProjectStore.save(file, broken));

		OscProjectStore.LoadedProject loaded = OscProjectStore.load(file);
		assertEquals("Original", loaded.getTimelineName());
		assertNoOscTempFiles(tempDir);
	}

	@Test
	void saveAsFailurePreservesProjectIdentityAndOriginalFile() throws Exception {
		Path file = tempDir.resolve("identity.osc");
		Timeline timeline = Timeline.createDefault();
		timeline.setName("Identity");
		OscProjectStore.save(file, timeline);
		Object projectId = timeline.getMetadata("projectId");
		Object projectPath = timeline.getMetadata("projectPath");
		assertNotNull(projectId);

		// Save-as target whose parent is a regular file: createDirectories must fail.
		Path blocker = Files.writeString(tempDir.resolve("blocker"), "not a directory");
		Path badTarget = blocker.resolve("nested").resolve("copy.osc");
		assertThrows(IOException.class, () -> OscProjectStore.save(badTarget, timeline));

		assertEquals(projectId, timeline.getMetadata("projectId"));
		assertEquals(projectPath, timeline.getMetadata("projectPath"));
		assertEquals("Identity", OscProjectStore.load(file).getTimelineName());
		assertNoOscTempFiles(tempDir);
	}

	@Test
	void saveOntoExistingDirectoryFailsWithoutTempLeftovers() throws Exception {
		Path dirTarget = Files.createDirectory(tempDir.resolve("a-directory.osc"));
		Timeline timeline = Timeline.createDefault();
		timeline.setName("DirTarget");

		assertThrows(IOException.class, () -> OscProjectStore.save(dirTarget, timeline));

		assertTrue(Files.isDirectory(dirTarget));
		assertNoOscTempFiles(tempDir);
	}

	@Test
	void atomicMoveNotSupportedFallsBack() throws Exception {
		Path realDir = tempDir.resolve("nonatomic");
		Files.createDirectories(realDir);
		Path realFile = realDir.resolve("fallback.osc");

		NonAtomicMoveFileSystem fs = NonAtomicMoveFileSystem.ofDefault();
		Path wrapped = fs.getPath(realFile.toString());

		// Direct writeAtomically: wrapped FS rejects ATOMIC_MOVE, falls back to plain move
		OscProjectStore.writeAtomically(wrapped, "{\"version\":3,\"projectId\":\"fb\",\"timelineName\":\"Fallback\"}");

		assertTrue(Files.exists(realFile));
		String json = Files.readString(realFile, StandardCharsets.UTF_8);
		assertTrue(json.contains("Fallback"));
		assertNoOscTempFiles(realDir);
	}

	@Test
	void concurrentSaveUsesUniqueTempFiles() throws Exception {
		// 1) When fixed *.osc.tmp is occupied, unique temp file should still succeed
		Path file = tempDir.resolve("unique.osc");
		Path fixedTmp = tempDir.resolve("unique.osc.tmp");
		Files.writeString(fixedTmp, "held-by-other-saver", StandardCharsets.UTF_8);

		Timeline timeline = Timeline.createDefault();
		timeline.setName("UniqueTemp");
		OscProjectStore.save(file, timeline);

		assertEquals("UniqueTemp", OscProjectStore.load(file).getTimelineName());
		assertEquals("held-by-other-saver", Files.readString(fixedTmp, StandardCharsets.UTF_8),
			"不应再使用固定的 *.osc.tmp 名覆盖其它保存任务的临时文件");

		// 2) Concurrent saves in same dir: unique temp names avoid create/write conflicts
		int threads = 8;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		try {
			List<Future<?>> futures = new java.util.ArrayList<>();
			for (int i = 0; i < threads; i++) {
				final int idx = i;
				futures.add(pool.submit(() -> {
					try {
						start.await(5, TimeUnit.SECONDS);
						Path target = tempDir.resolve("concurrent-" + idx + ".osc");
						Timeline t = Timeline.createDefault();
						t.setName("writer-" + idx);
						for (int r = 0; r < 4; r++) {
							OscProjectStore.save(target, t);
						}
					} catch (Throwable e) {
						failure.compareAndSet(null, e);
					}
				}));
			}
			start.countDown();
			for (Future<?> f : futures) {
				f.get(30, TimeUnit.SECONDS);
			}
		} finally {
			pool.shutdownNow();
		}

		if (failure.get() != null) {
			throw new AssertionError("并发保存失败（可能是临时文件名冲突）", failure.get());
		}
		for (int i = 0; i < threads; i++) {
			Path target = tempDir.resolve("concurrent-" + i + ".osc");
			assertEquals("writer-" + i, OscProjectStore.load(target).getTimelineName());
		}
		// Allow pre-created fixedTmp; no leftover .tmp files
		try (Stream<Path> stream = Files.list(tempDir)) {
			List<Path> leftover = stream
				.filter(p -> p.getFileName().toString().endsWith(".tmp"))
				.filter(p -> !p.equals(fixedTmp))
				.toList();
			assertTrue(leftover.isEmpty(), "不应残留临时文件: " + leftover);
		}
	}

	@Test
	void failedMoveDeletesTempFile() throws Exception {
		// When target path is a directory, move fails; temp from createTempFile must be cleaned
		Path blockingDir = tempDir.resolve("blocked.osc");
		Files.createDirectories(blockingDir);

		assertThrows(Exception.class, () ->
			OscProjectStore.writeAtomically(blockingDir, "{\"version\":3,\"projectId\":\"x\"}"));

		assertNoOscTempFiles(tempDir);
		// 目录本身仍在（未被错误替换）
		assertTrue(Files.isDirectory(blockingDir));
	}

	@Test
	void richToSparseTransactionalOpenClearsEveryPersistedSection() throws Exception {
		Timeline live = Timeline.createDefault();
		live.setName("Rich");
		live.setMetadata("projectId", "rich-id");
		live.setMetadata("audioAssetId", "asset-rich");
		live.setMetadata("clipLabel_rich", "Verse");
		live.addMarker(new TimelineMarker("rich-marker", 4.0, "Drop", MarkerType.DROP));
		live.getTrack(Timeline.TRACK_ID_AUDIO).addClip(new Clip("rich-clip", 0.0, 8.0));
		live.addAutoAnimationEvent(new TimelineAnimationEvent(
			"rich-event", 2.0, 1.0, "bounce", "solo-stage", 1f, Map.of()));

		StageObjectSystem stages = new StageObjectSystem();
		RuntimeStageObject layerStage = StageObjectSystem.fromBlocks(
			"layer-stage", "Layer", List.of(new BlockPos(1, 64, 1)));
		RuntimeStageObject soloStage = StageObjectSystem.fromBlocks(
			"solo-stage", "Solo", List.of(new BlockPos(2, 64, 2)));
		stages.register(layerStage);
		stages.register(soloStage);
		BuildLayerManager layers = new BuildLayerManager(stages);
		layers.registerRestored(new BuildLayer(
			"rich-layer", "Rich Layer", layerStage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));
		ChoreographyPlanStore.save(
			live,
			new ChoreographyPlan(
				List.of(new ChoreographyPlan.SectionPlan(0, 16, SectionType.VERSE, "rich")),
				List.of(), List.of(), List.of(), List.of(), DensityCurve.uniform(1.0), List.of()),
			AutoMapConfig.builder().targetForFeature("low", "solo-stage").build()
		);
		JsonObject richRoot = OscProjectStore.toRoot(live, layers, "rich.osc", "rich-id");
		assertTrue(richRoot.has("buildLayers"));
		assertTrue(richRoot.has("stageObjects"));
		assertTrue(richRoot.has("clipMetadata"));
		assertTrue(richRoot.has("choreography"));

		JsonObject sparseRoot = new JsonObject();
		sparseRoot.addProperty("format", OscSchemaVersions.FORMAT);
		sparseRoot.addProperty("schemaVersion", OscSchemaVersions.CURRENT);
		sparseRoot.addProperty("projectId", "sparse-id");
		sparseRoot.addProperty("timelineName", "Sparse");
		Path file = tempDir.resolve("sparse.osc");
		Files.writeString(file, new GsonBuilder().create().toJson(sparseRoot), StandardCharsets.UTF_8);
		AtomicBoolean callbackRan = new AtomicBoolean();

		var result = ProjectDocumentLoader.openTransactional(file, live, layers, () -> callbackRan.set(true));

		assertTrue(result.committed());
		assertTrue(callbackRan.get());
		assertEquals("Sparse", live.getName());
		assertEquals("sparse-id", String.valueOf(live.getMetadata("projectId")));
		assertTrue(layers.getAll().isEmpty());
		assertTrue(layers.getAllGroups().isEmpty());
		assertTrue(stages.getAll().isEmpty());
		assertTrue(live.getTrack(Timeline.TRACK_ID_AUDIO).getClips().isEmpty());
		assertTrue(live.getAutoAnimationEvents().isEmpty());
		assertTrue(live.getMarkers().isEmpty());
		assertNull(live.getMetadata("audioAssetId"));
		assertNull(live.getMetadata("clipLabel_rich"));
		assertNull(ChoreographyPlanStore.loadPlan(live));
		assertNull(ChoreographyPlanStore.loadConfig(live));
	}

	@Test
	void rejectsOversizedDepthAndCollectionOscWithoutMutatingLiveState() throws Exception {
		Timeline live = Timeline.createDefault();
		live.setName("Keep");
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		Path oversized = tempDir.resolve("oversized.osc");
		try (RandomAccessFile output = new RandomAccessFile(oversized.toFile(), "rw")) {
			output.setLength(BoundedJsonReader.MAX_OSC_BYTES + 1);
		}
		assertThrows(IOException.class, () -> ProjectDocumentLoader.openTransactional(oversized, live, layers));

		Path tooDeep = tempDir.resolve("deep.osc");
		Files.writeString(tooDeep, "{\"schemaVersion\":4,\"nested\":"
			+ "[".repeat(BoundedJsonReader.MAX_JSON_DEPTH) + "0"
			+ "]".repeat(BoundedJsonReader.MAX_JSON_DEPTH) + "}", StandardCharsets.UTF_8);
		assertThrows(IOException.class, () -> ProjectDocumentLoader.openTransactional(tooDeep, live, layers));

		Path tooManyEntries = tempDir.resolve("entries.osc");
		Files.writeString(tooManyEntries, "{\"schemaVersion\":4,\"items\":["
			+ "{},".repeat(BoundedJsonReader.MAX_COLLECTION_ENTRIES) + "{}]}", StandardCharsets.UTF_8);
		assertThrows(IOException.class,
			() -> ProjectDocumentLoader.openTransactional(tooManyEntries, live, layers));

		assertEquals("Keep", live.getName());
		assertTrue(layers.getAll().isEmpty());
	}

	@Test
	void applyRootRejectsInvalidTreeBeforeAnyLoaderMutatesState() throws Exception {
		Timeline live = Timeline.createDefault();
		live.setName("Keep");
		live.setMetadata("clipLabel_keep", "Keep");
		StageObjectSystem stages = new StageObjectSystem();
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"keep-stage", "Keep", List.of(new BlockPos(0, 64, 0)));
		BuildLayerManager layers = new BuildLayerManager(stages);
		layers.registerRestored(new BuildLayer(
			"keep-layer", "Keep", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));
		JsonObject candidate = OscProjectStore.toRoot(live, layers, null, null);
		JsonObject nested = new JsonObject();
		JsonObject cursor = nested;
		for (int i = 0; i < BoundedJsonReader.MAX_JSON_DEPTH; i++) {
			JsonObject child = new JsonObject();
			cursor.add("nested", child);
			cursor = child;
		}
		candidate.add("invalid", nested);

		assertThrows(IOException.class, () -> OscProjectStore.applyRoot(candidate, layers, live));

		assertEquals("Keep", live.getName());
		assertEquals("Keep", live.getMetadata("clipLabel_keep"));
		assertEquals("keep-layer", layers.getAll().iterator().next().getId());
	}

	@Test
	void scratchValidationFailureDoesNotRunReplacementCallbackOrTouchLiveState(@TempDir Path tempDir)
		throws Exception {
		Timeline live = Timeline.createDefault();
		live.setName("Keep");
		StageObjectSystem stages = new StageObjectSystem();
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"keep-stage", "Keep", List.of(new BlockPos(0, 64, 0)));
		BuildLayerManager layers = new BuildLayerManager(stages);
		layers.registerRestored(new BuildLayer(
			"keep-layer", "Keep", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		JsonObject malformedClip = new JsonObject();
		malformedClip.add("id", new JsonObject());
		JsonArray clips = new JsonArray();
		clips.add(malformedClip);
		JsonObject track = new JsonObject();
		track.addProperty("trackId", Timeline.TRACK_ID_ANIMATION_AUTO);
		track.add("clips", clips);
		JsonArray tracks = new JsonArray();
		tracks.add(track);
		JsonObject candidate = new JsonObject();
		candidate.addProperty("schemaVersion", OscSchemaVersions.CURRENT);
		candidate.addProperty("timelineName", "Incoming");
		candidate.add("animationTracks", tracks);
		Path file = tempDir.resolve("malformed.osc");
		Files.writeString(file, new GsonBuilder().create().toJson(candidate), StandardCharsets.UTF_8);
		AtomicBoolean callbackRan = new AtomicBoolean();

		assertThrows(IOException.class, () -> ProjectDocumentLoader.openTransactional(
			file, live, layers, () -> callbackRan.set(true)));

		assertFalse(callbackRan.get());
		assertEquals("Keep", live.getName());
		assertEquals("keep-layer", layers.getAll().iterator().next().getId());
	}

	private static void assertNoOscTempFiles(Path dir) throws Exception {
		assertFalse(Files.exists(dir.resolve(dir.getFileName() + ".tmp")));
		try (Stream<Path> stream = Files.list(dir)) {
			List<Path> temps = stream
				.filter(p -> {
					String name = p.getFileName().toString();
					return name.endsWith(".tmp") || name.contains(".osc.");
				})
				.filter(p -> p.getFileName().toString().endsWith(".tmp"))
				.toList();
			assertTrue(temps.isEmpty(), "不应残留临时文件: " + temps);
		}
	}
}
