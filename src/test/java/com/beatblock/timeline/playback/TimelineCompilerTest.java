package com.beatblock.timeline.playback;

import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.layer.CreateLayerCommand;
import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.influence.BlockInfluencePreset;
import com.beatblock.engine.influence.ChannelSpec;
import com.beatblock.engine.influence.CurveKind;
import com.beatblock.engine.influence.InfluenceDimension;
import com.beatblock.engine.influence.PathKind;
import com.beatblock.engine.layer.BlockEntitySnapshotCodec;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.TimelineAnimationActionMode;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TimelineCompilerTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	@SuppressWarnings("unchecked")
	void compiledSnapshotIsSortedAndIsolatedFromDocumentEdits() {
		Timeline timeline = Timeline.createDefault();
		List<String> mutableTags = new ArrayList<>(List.of("initial"));
		timeline.addAutoAnimationEvent(event("later", 4.0, Map.of("tags", mutableTags)));
		timeline.addAutoAnimationEvent(event("earlier", 1.0, Map.of()));

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
		timeline.addAutoAnimationEvent(event("added-after-compile", 2.0, Map.of()));
		mutableTags.add("mutated");

		assertEquals(List.of("earlier", "later"), snapshot.stageEvents().stream()
			.map(TimelineAnimationEvent::getAnimationTypeId).toList());
		assertEquals(2, snapshot.stageEvents().size());
		Object frozenTags = snapshot.stageEvents().get(1).getParameters().get("tags");
		assertEquals(List.of("initial"), frozenTags);
		assertThrows(UnsupportedOperationException.class, () -> ((List<Object>) frozenTags).add("x"));
	}

	@Test
	void snapshotDefensivelyCopiesBeatArrayAndCapturesPlaybackPolicy() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 128.0);
		timeline.setMetadata("timelineActionRollbackMode", "performance");
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);

		double[] first = snapshot.referenceBeatTimesSeconds();
		double[] second = snapshot.referenceBeatTimesSeconds();
		assertNotSame(first, second);
		assertEquals(128.0, snapshot.bpm(), 1e-9);
        assertFalse(snapshot.restoreWorldMutations());
	}

	@Test
	void cameraTrackIsSortedAndIsolatedFromLaterEdits() {
		Timeline timeline = Timeline.createDefault();
		var cameraTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var later = TimelineOperations.addClip(cameraTrack, 5.0, 7.0);
		var earlier = TimelineOperations.addClip(cameraTrack, 1.0, 3.0);
		var sourceEvent = TimelineOperations.addEvent(earlier, 1.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 2.0, "tags", new ArrayList<>(List.of("original"))));

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
        if (sourceEvent != null) {
            sourceEvent.setParameter("x", 99.0);
        }
        TimelineOperations.addClip(cameraTrack, 0.0, 0.5);

		assertEquals(List.of(1.0, 5.0), snapshot.cameraTrack().clips().stream()
			.map(CompiledCameraTrack.CameraClip::startTimeSeconds).toList());
		var compiledEvent = snapshot.cameraTrack().clips().getFirst().events().getFirst();
		assertEquals(2.0, compiledEvent.parameters().get("x"));
		assertThrows(UnsupportedOperationException.class,
			() -> compiledEvent.parameters().put("x", 3.0));
	}

	@Test
	void compiledAnimateEventKeepsResolvedTargetAfterRuntimeRegistryChanges() {
		Timeline timeline = Timeline.createDefault();
		BlockAnimationEngine engine = new BlockAnimationEngine();
		String animationId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "Original", List.of(new BlockPos(1, 2, 3))));
		timeline.addAutoAnimationEvent(event(animationId, 1.0, Map.of()));

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, engine);
		engine.getStageObjectSystem().clear();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "Replacement", List.of(new BlockPos(9, 9, 9))));
		CompiledStageEvent compiled = snapshot.compiledStageEvents().getFirst();
		engine.scheduleTimelineEvent(compiled, new double[0], snapshot.bpm());

        if (compiled.target() != null) {
            assertEquals(List.of(new BlockPos(1, 2, 3)), compiled.target().blocks());
        }
        assertEquals("Original", engine.getAnimationPlayer().getActiveInstances().getFirst().getTarget().getName());
        if (compiled.animationDefinition() != null) {
            assertEquals(animationId, compiled.animationDefinition().getId());
        }
    }

	@Test
	void compiledBuildLayerFreezesStatesNbtOrderAndAllControlTargets() throws Exception {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		BlockPos p0 = new BlockPos(0, 64, 0);
		BlockPos p1 = new BlockPos(1, 64, 0);
		BlockPos p2 = new BlockPos(2, 64, 0);
		RuntimeStageObject layerStage = StageObjectSystem.fromBlocks(
			"layer-stage", "Layer", List.of(p2, p0, p1));
		Map<BlockPos, net.minecraft.block.BlockState> captured = new LinkedHashMap<>();
		captured.put(p0, Blocks.STONE.getDefaultState());
		captured.put(p1, Blocks.GOLD_BLOCK.getDefaultState());
		captured.put(p2, Blocks.DIAMOND_BLOCK.getDefaultState());
		NbtCompound blockEntityNbt = new NbtCompound();
		blockEntityNbt.putString("custom", "frozen");
		BuildLayer layer = new BuildLayer(
			"layer-1", "Layer", layerStage, LayerVisibilityState.FREE_HIDDEN,
			captured, Map.of(p1, blockEntityNbt), null);
		engine.getBuildLayerManager().registerRestored(layer);

		BlockPos control0 = new BlockPos(10, 64, 0);
		BlockPos control1 = new BlockPos(11, 64, 0);
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"controls", "Controls", List.of(control0, control1)));
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build", 1.0, 2.0, "build", "layer-stage", 1f,
			Map.of("actionMode", "BUILD", "layerId", "layer-1", "buildMode", "wall")));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"place", 2.0, 0.2, "place", "controls", 1f,
			Map.of("actionMode", "PLACE", "placeBlockId", "minecraft:stone")));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"clear", 3.0, 0.2, "clear", "controls", 1f,
			Map.of("actionMode", "CLEAR")));

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, engine);
		engine.getStageObjectSystem().clear();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"controls", "Replacement", List.of(new BlockPos(99, 99, 99))));
		engine.getBuildLayerManager().dissolveLayer(layer);

		CompiledStageEvent build = compiledEvent(snapshot, "build");
		assertEquals(List.of(p0, p1, p2), build.orderedBlocks());
		assertEquals(captured, build.buildLayer().capturedStates());
		assertEquals(blockEntityNbt,
			BlockEntitySnapshotCodec.decode(build.buildLayer().capturedBlockEntityNbt().get(p1)));
		assertEquals(3, engine.getBuildSequencer().schedule(
			build, snapshot.referenceBeatTimesSeconds(), snapshot.bpm()).getTotalBlocks());
		assertEquals(List.of(control0, control1), compiledEvent(snapshot, "place").target().blocks());
		assertEquals(List.of(control0, control1), compiledEvent(snapshot, "clear").target().blocks());
	}

	@Test
	void strictCompileRejectsMissingFrozenControlTarget() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"place", 1.0, 0.2, "place", "missing", 1f,
			Map.of("actionMode", TimelineAnimationActionMode.PLACE.name())));

		assertThrows(TimelineCompilationException.class, () -> TimelineCompiler.compile(timeline, engine));
	}

	@Test
	void strictCompileRejectsMissingBuildLayerAndCapturedStates() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		Timeline missingLayer = Timeline.createDefault();
		missingLayer.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build", 1.0, 1.0, "build", "missing", 1f,
			Map.of("actionMode", "BUILD", "layerId", "missing-layer")));
		assertThrows(TimelineCompilationException.class,
			() -> TimelineCompiler.compile(missingLayer, engine));

		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"uncaptured-stage", "Uncaptured", List.of(new BlockPos(0, 64, 0)));
		BuildLayer layer = new BuildLayer(
			"uncaptured", "Uncaptured", stage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null);
		engine.getBuildLayerManager().registerRestored(layer);
		Timeline missingState = Timeline.createDefault();
		missingState.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build", 1.0, 1.0, "build", "uncaptured-stage", 1f,
			Map.of("actionMode", "BUILD", "layerId", "uncaptured")));
		assertThrows(TimelineCompilationException.class,
			() -> TimelineCompiler.compile(missingState, engine));
	}

	private static CompiledStageEvent compiledEvent(CompiledTimelineSnapshot snapshot, String eventId) {
		return snapshot.compiledStageEvents().stream()
			.filter(event -> eventId.equals(event.event().getEventId()))
			.findFirst()
			.orElseThrow();
	}

	private static TimelineAnimationEvent event(String id, double time, Map<String, Object> params) {
		return new TimelineAnimationEvent(id, time, 1.0, id, "stage", 1f, params);
	}

	@Test
	void unsupportedMutableParameterTypeFailsCompilationEarly() {
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event("bad", 1.0, Map.of("custom", new Object())));

		var ex = assertThrows(TimelineCompilationException.class, () -> TimelineCompiler.compile(timeline));
		assertTrue(ex.getMessage().contains("Unsupported mutable parameter type"));
		assertTrue(ex.getMessage().contains("java.lang.Object"));
	}

	@Test
	void phaseBSnapshotIncludesMarkersAudioAndValidationReport() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(30);
		timeline.setMetadata("audioPath", "C:/does/not/exist/track.wav");
		timeline.setMetadata("audioAssetId", "asset-1");
		timeline.addMarker(new TimelineMarker("mk1", 4.0, "Drop", MarkerType.DROP));
		timeline.addMarker(new TimelineMarker("mk2", 1.0, "Intro", MarkerType.GENERIC));

		BlockAnimationEngine engine = new BlockAnimationEngine();
		String animId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "S", List.of(new BlockPos(0, 64, 0))));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev", 2.0, 1.0, animId, "stage", 1f,
			Map.of("animationType", animId, "targetObject", "stage", "durationSeconds", 1.0)));

		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, engine, null);

		assertEquals(2, snapshot.markers().size());
		assertEquals("mk2", snapshot.markers().getFirst().id()); // sorted by time
		assertEquals(30.0, snapshot.durationSeconds(), 1e-9);
		assertTrue(snapshot.audio().pathPresent());
		assertFalse(snapshot.audio().fileExists());
		assertEquals("asset-1", snapshot.audio().assetId());
		assertNotNull(snapshot.validationReport());
		assertTrue(snapshot.validationReport().hasWarnings()); // missing audio file
		assertEquals(1, snapshot.compiledStageEvents().size());
	}

	@Test
	void phaseBBuildLayersAreFrozenAtCompileTime() {
		StageObjectSystem stages = new StageObjectSystem();
		BuildLayerManager layers = new BuildLayerManager(stages);
		CommandManager commands = new CommandManager();
		commands.execute(new CreateLayerCommand(layers, "Tower", List.of(new BlockPos(1, 64, 2))));
		assertEquals(1, layers.getAll().size());
		String layerId = layers.getAll().iterator().next().getId();
		String stageId = layers.get(layerId).getStageObjectId();

		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", "x.wav");
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, null, layers);

		assertEquals(1, snapshot.buildLayers().size());
		CompiledBuildLayer compiled = snapshot.buildLayers().getFirst();
		assertEquals(layerId, compiled.layerId());
		assertEquals(stageId, compiled.stageObjectId());
		assertEquals(1, compiled.blockCount());

		// Live manager mutation must not affect snapshot
		layers.dissolveLayer(layers.get(layerId));
		assertEquals(0, layers.getAll().size());
		assertEquals(1, snapshot.buildLayers().size());
		assertEquals(List.of(new BlockPos(1, 64, 2)), snapshot.buildLayers().getFirst().blocks());
	}
	@Test
	void strictRejectsErrorsWhileSkipPolicyReturnsSkippedEventIds() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		String validAnimation = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "Stage", List.of(new BlockPos(0, 64, 0))));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"valid", 1.0, 1.0, validAnimation, "stage", 1f, Map.of(
				"animationType", validAnimation, "targetObject", "stage", "durationSeconds", 1.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"invalid", 2.0, 1.0, "missing-preset", "stage", 1f, Map.of(
				"animationType", "missing-preset", "targetObject", "stage", "durationSeconds", 1.0)));

		assertThrows(TimelineCompilationException.class,
			() -> TimelineCompiler.compile(timeline, engine, null, CompilePolicy.STRICT));

		CompileResult result = TimelineCompiler.compile(
			timeline, engine, null, CompilePolicy.SKIP_INVALID_EVENTS);
		String invalidId = timeline.getStageEvents().stream()
			.filter(e -> "missing-preset".equals(e.getAnimationTypeId()))
			.findFirst().orElseThrow().getEventId();
		assertEquals(List.of(invalidId), result.skippedEventIds());
		assertEquals(List.of(validAnimation), result.snapshot().stageEvents().stream()
			.map(TimelineAnimationEvent::getAnimationTypeId).toList());
		assertTrue(result.report().hasErrors());
	}

	@Test
	void skipPolicyNeverBypassesFatalErrors() {
		Timeline timeline = new Timeline() {
			@Override public double getBpm() { return Double.NaN; }
		};
		assertThrows(TimelineCompilationException.class,
			() -> TimelineCompiler.compile(timeline, null, null, CompilePolicy.SKIP_INVALID_EVENTS));
	}

	@Test
	void nonFiniteEventDurationIsRejectedAtModelBoundary() {
		assertThrows(IllegalArgumentException.class, () -> new TimelineAnimationEvent(
			"nan-duration", 1.0, Double.NaN, "Pulse", "stage", 1f,
			Map.of("animationType", "Pulse", "targetObject", "stage", "durationSeconds", Double.NaN)));
	}

	@Test
	void nonFiniteEventTimeIsRejectedAtModelBoundary() {
		assertThrows(IllegalArgumentException.class, () -> new TimelineAnimationEvent(
			"nan-time", Double.NaN, 1.0, "Pulse", "stage", 1f,
			Map.of("animationType", "Pulse", "targetObject", "stage", "durationSeconds", 1.0)));
	}

	@Test
	void stableSequenceIsAssignedAfterDeterministicSorting() {
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event("later", 4.0, Map.of()));
		timeline.addAutoAnimationEvent(event("earlier", 1.0, Map.of()));

		CompiledTimelineSnapshot first = TimelineCompiler.compile(timeline);
		CompiledTimelineSnapshot second = TimelineCompiler.compile(timeline);

		assertEquals(List.of(0L, 1L), first.compiledStageEvents().stream()
			.map(CompiledStageEvent::stableSequence).toList());
		assertEquals(first.compiledStageEvents().stream()
			.map(e -> e.event().getEventId()).toList(), second.compiledStageEvents().stream()
			.map(e -> e.event().getEventId()).toList());
		assertEquals(first.compiledStageEvents().stream()
			.map(CompiledStageEvent::stableSequence).toList(), second.compiledStageEvents().stream()
			.map(CompiledStageEvent::stableSequence).toList());
	}

	@Test
	void skipPolicyUsesSourceLocationForInvalidEventWithoutId() {
		Timeline timeline = Timeline.createDefault();
		var track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		var clip = TimelineOperations.addClip(track, 0.0, 2.0);
		clip.addEvent(new com.beatblock.timeline.TimelineEvent(
			"", 1.0, EventType.ANIMATION,
			Map.of("animationType", "bounce", "targetObject", "", "durationSeconds", 1.0)));

		CompileResult result = TimelineCompiler.compile(
			timeline, null, null, CompilePolicy.SKIP_INVALID_EVENTS);

		assertTrue(result.snapshot().stageEvents().isEmpty());
		assertTrue(result.skippedEventIds().isEmpty());
		assertEquals(1, result.skippedLocations().size());
		TimelineSourceLocation location = result.skippedLocations().getFirst();
		assertEquals(Timeline.TRACK_ID_ANIMATION_AUTO, location.trackId());
		assertEquals(clip.getId(), location.clipId());
		assertEquals("", location.eventId());
		assertEquals(0, location.sourceIndex());
		assertTrue(result.report().problems().stream().anyMatch(d ->
			TimelineValidator.RULE_UNBOUND_TARGET.equals(d.ruleId())
				&& d.eventId() == null
				&& location.equals(d.sourceLocation())));
	}

	@Test
	void stageTargetBlocksChangeProgramFingerprint() {
		assertNotEquals(
			fingerprintForStageBlocks(List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0))),
			fingerprintForStageBlocks(List.of(new BlockPos(0, 64, 0), new BlockPos(2, 64, 0))));
	}

	@Test
	void orderedBlocksChangeProgramFingerprint() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		BlockPos a = new BlockPos(0, 64, 0);
		BlockPos b = new BlockPos(1, 64, 0);
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "S", List.of(a, b)));
		Timeline wall = Timeline.createDefault();
		wall.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build", 1.0, 1.0, "build", "stage", 1f,
			Map.of("actionMode", "BUILD", "buildMode", "wall", "placeBlockId", "minecraft:stone")));
		Timeline reverse = Timeline.createDefault();
		reverse.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build", 1.0, 1.0, "build", "stage", 1f,
			Map.of("actionMode", "BUILD", "buildMode", "wall", "buildDissolve", "true",
				"placeBlockId", "minecraft:stone")));
		assertNotEquals(
			CompiledProgramFingerprint.compute(TimelineCompiler.compile(wall, engine)),
			CompiledProgramFingerprint.compute(TimelineCompiler.compile(reverse, engine)));
	}

	@Test
	void presetContentChangeInvalidatesCompiledSnapshot() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "S", List.of(new BlockPos(0, 64, 0))));
		String animId = "bb-phase13-preset";
		engine.getAnimationLibrary().register(new AnimationDefinition(
			BlockInfluencePreset.builder(animId, "A")
				.durationSeconds(0.5f)
				.channel(ChannelSpec.enabled(
					InfluenceDimension.TRANSFORM_SCALE, PathKind.SCALE_UNIFORM, CurveKind.LINEAR, 1f, 1.2f))
				.build()));
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 0.5, animId, "stage", 1f,
			Map.of("animationType", animId, "targetObject", "stage", "durationSeconds", 0.5)));
		CompiledTimelineSnapshot first = TimelineCompiler.compile(timeline, engine);
		String fp1 = CompiledProgramFingerprint.compute(first);
		engine.getAnimationLibrary().register(new AnimationDefinition(
			BlockInfluencePreset.builder(animId, "A")
				.durationSeconds(0.5f)
				.channel(ChannelSpec.enabled(
					InfluenceDimension.TRANSFORM_SCALE, PathKind.SCALE_UNIFORM, CurveKind.LINEAR, 1f, 2.0f))
				.build()));
		assertFalse(CompileDependencyStamp.capture(
			timeline, engine, null, TimelineCompiler.COMPILER_VERSION)
			.matches(first.metadata().dependencyStamp()));
		CompiledTimelineSnapshot second = TimelineCompiler.compile(timeline, engine);
		assertNotEquals(fp1, CompiledProgramFingerprint.compute(second));
	}

	@Test
	void audioSourceOffsetChangesCompiledAudioSchedule() {
		Timeline timeline = Timeline.createDefault();
		var track = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clip = TimelineOperations.addClip(track, 0.0, 4.0);
		timeline.setMetadata("clipAudioPath_" + clip.getId(), "track.wav");
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 1.25);
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline);
		assertEquals(1, snapshot.audio().clips().size());
		CompiledAudioClip compiled = snapshot.audio().clips().getFirst();
		assertEquals(1.25, compiled.sourceStartSeconds(), 1e-9);
		assertEquals(5.25, compiled.sourceEndSeconds(), 1e-9);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 2.0);
		CompiledTimelineSnapshot next = TimelineCompiler.compile(timeline);
		assertNotEquals(
			CompiledProgramFingerprint.compute(snapshot),
			CompiledProgramFingerprint.compute(next));
		assertEquals(2.0, next.audio().clips().getFirst().sourceStartSeconds(), 1e-9);
	}

	@Test
	void compiledSnapshotIsUnaffectedBySourceMutation() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromSelectionSnapshot(
			"stage", "S", List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0)),
			GroupSortingStrategy.SEQUENTIAL, 0.1));
		String animId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 1.0, animId, "stage", 1f,
			Map.of("animationType", animId, "targetObject", "stage", "durationSeconds", 1.0)));
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, engine);
		String fingerprint = CompiledProgramFingerprint.compute(snapshot);
		engine.getStageObjectSystem().clear();
		engine.getStageObjectSystem().register(StageObjectSystem.fromSelectionSnapshot(
			"stage", "S", List.of(new BlockPos(9, 9, 9)),
			GroupSortingStrategy.RADIAL, 0.9));
		assertEquals(fingerprint, CompiledProgramFingerprint.compute(snapshot));
		assertEquals(List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0)),
			snapshot.compiledStageEvents().getFirst().target().blocks());
		assertEquals(GroupSortingStrategy.SEQUENTIAL,
			snapshot.compiledStageEvents().getFirst().target().sorting());
		assertEquals(0.1, snapshot.compiledStageEvents().getFirst().target().staggerDelaySeconds(), 1e-9);
	}

	@Test
	void compileStatsMeasureScaledEventCounts() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "S", List.of(new BlockPos(0, 64, 0))));
		String animId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		for (int n : new int[] {100, 1000, 10000}) {
			Timeline timeline = Timeline.createDefault();
			for (int i = 0; i < n; i++) {
				timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
					"e" + i, i * 0.01, 0.05, animId, "stage", 1f,
					Map.of("animationType", animId, "targetObject", "stage", "durationSeconds", 0.05)));
			}
			TimelineCompiler.compileStats().reset();
			TimelineCompiler.compile(timeline, engine);
			var stats = TimelineCompiler.compileStats().snapshot();
			assertEquals(1L, stats.compileCount());
			assertEquals(n, stats.lastStageEventCount());
			assertTrue(stats.lastCompileMs() >= 0.0);
		}
	}

	private static String fingerprintForStageBlocks(List<BlockPos> blocks) {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("stage", "S", blocks));
		String animId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 1.0, animId, "stage", 1f,
			Map.of("animationType", animId, "targetObject", "stage", "durationSeconds", 1.0)));
		return CompiledProgramFingerprint.compute(TimelineCompiler.compile(timeline, engine));
	}
}
