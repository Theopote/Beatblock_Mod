package com.beatblock.engine;

import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.influence.InfluenceFrame;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-2：BUILD pacing 只消费冻结 beats/bpm，不读 live Timeline。
 */
class BuildSequencerFrozenBeatsTest {

	private StageObjectSystem stages;
	private BuildLayerManager layers;
	private BuildSequencer sequencer;

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		stages = new StageObjectSystem();
		stages.register(StageObjectSystem.fromBlocks(
			"tower",
			"Tower",
			List.of(
				new net.minecraft.util.math.BlockPos(0, 64, 0),
				new net.minecraft.util.math.BlockPos(1, 64, 0),
				new net.minecraft.util.math.BlockPos(2, 64, 0),
				new net.minecraft.util.math.BlockPos(3, 64, 0)
			)
		));
		layers = new BuildLayerManager(stages);
		sequencer = new BuildSequencer(stages, layers);
	}

	@Test
	void scheduleStoresTimestampsFromProvidedFrozenBeats() {
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"build-1", 1.0, 4.0, "Pulse", "tower", 1f,
			Map.of("actionMode", "BUILD", "buildMode", "wall"));

		double[] frozenBeats = {1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0};
		List<Double> expected = BuildSequencer.computeBlockTimestamps(
			4, 1.0, 5.0, frozenBeats, 120.0);
		assertNotNull(expected);

		BuildSequencer.BuildInstance paced = sequencer.schedule(event, frozenBeats, 120.0);
		assertNotNull(paced);
		assertEquals(expected, paced.getBlockTimestamps());
	}

	@Test
	void withoutBeatsFallsBackToLinearInterpolation() {
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"build-linear", 1.0, 2.0, "Pulse", "tower", 1f,
			Map.of("actionMode", "BUILD", "buildMode", "wall"));

		assertNull(BuildSequencer.computeBlockTimestamps(4, 1.0, 3.0, null, 120.0));
		assertNull(BuildSequencer.computeBlockTimestamps(4, 1.0, 3.0, new double[0], 120.0));

		BuildSequencer.BuildInstance linear = sequencer.schedule(event, null, 0.0);
		assertNotNull(linear);
		assertNull(linear.getBlockTimestamps());
	}

	@Test
	void compiledBuildUsesFrozenLayerOrderAndStatesAfterLiveMutation() {
		BlockPos p0 = new BlockPos(0, 64, 0);
		BlockPos p1 = new BlockPos(1, 64, 0);
		BlockPos p2 = new BlockPos(2, 64, 0);
		RuntimeStageObject layerStage = StageObjectSystem.fromBlocks(
			"frozen-layer-stage", "Frozen Layer", List.of(p2, p0, p1));
		Map<BlockPos, net.minecraft.block.BlockState> captured = new LinkedHashMap<>();
		captured.put(p0, Blocks.STONE.getDefaultState());
		captured.put(p1, Blocks.GOLD_BLOCK.getDefaultState());
		captured.put(p2, Blocks.DIAMOND_BLOCK.getDefaultState());
		BuildLayer layer = new BuildLayer(
			"frozen-layer", "Frozen Layer", layerStage, LayerVisibilityState.FREE_HIDDEN, captured, null);
		layers.registerRestored(layer);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"frozen-build", 0.0, 2.0, "build", "frozen-layer-stage", 1f,
			Map.of("actionMode", "BUILD", "layerId", "frozen-layer", "buildMode", "wall")));
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, null, layers);
		CompiledStageEvent compiled = snapshot.compiledStageEvents().getFirst();

		layers.dissolveLayer(layer);
		stages.clear();
		BuildSequencer.BuildInstance instance = sequencer.schedule(compiled, null, 120.0);
		assertNotNull(instance);
		assertEquals(3, instance.getTotalBlocks());
		assertEquals(List.of(p0, p1, p2), compiled.orderedBlocks());

		InfluenceFrame frame = new InfluenceFrame();
		sequencer.contributeExistenceMutations(
			frame, 2.0, pos -> Blocks.AIR.getDefaultState(), pos -> true);
		assertEquals(List.of(p0, p1, p2), frame.getWorldMutations().stream()
			.map(mutation -> mutation.pos()).toList());
		assertEquals(List.of(
			Blocks.STONE.getDefaultState(),
			Blocks.GOLD_BLOCK.getDefaultState(),
			Blocks.DIAMOND_BLOCK.getDefaultState()
		), frame.getWorldMutations().stream().map(mutation -> mutation.toState()).toList());
	}

	@Test
	void compiledPlaceAndClearPlansUseFrozenPositionsAfterRegistryMutation() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		BlockPos p0 = new BlockPos(20, 64, 0);
		BlockPos p1 = new BlockPos(21, 64, 0);
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"frozen-controls", "Frozen Controls", List.of(p0, p1)));
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"place", 1.0, 0.2, "place", "frozen-controls", 1f,
			Map.of("actionMode", "PLACE", "placeBlockId", "minecraft:stone")));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"clear", 2.0, 0.2, "clear", "frozen-controls", 1f,
			Map.of("actionMode", "CLEAR")));
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compile(timeline, engine);
		engine.getStageObjectSystem().clear();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"frozen-controls", "Replacement", List.of(new BlockPos(99, 64, 99))));

		BlockControlExecutor executor = engine.getBlockControlExecutor();
		var place = executor.plan(snapshot.compiledStageEvents().get(0),
			pos -> Blocks.AIR.getDefaultState(), pos -> true);
		var clear = executor.plan(snapshot.compiledStageEvents().get(1),
			pos -> Blocks.STONE.getDefaultState(), pos -> true);
		assertEquals(List.of(p0, p1), place.mutations().stream().map(mutation -> mutation.pos()).toList());
		assertEquals(List.of(p0, p1), clear.mutations().stream().map(mutation -> mutation.pos()).toList());
		assertTrue(place.mutations().stream().allMatch(
			mutation -> Blocks.STONE.getDefaultState().equals(mutation.toState())));
		assertTrue(clear.mutations().stream().allMatch(
			mutation -> Blocks.AIR.getDefaultState().equals(mutation.toState())));
	}

	@Test
	void computeBlockTimestampsIsPureFunctionOfBeatsAndBpm() {
		double[] beats = {0.0, 0.5, 1.0, 1.5, 2.0, 2.5, 3.0, 3.5};
		List<Double> at120 = BuildSequencer.computeBlockTimestamps(8, 0.0, 4.0, beats, 120.0);
		assertNotNull(at120);
		assertEquals(8, at120.size());
		assertEquals(at120, BuildSequencer.computeBlockTimestamps(8, 0.0, 4.0, beats, 120.0));

		// Different beat grid must change timestamps (pure frozen input)
		double[] shifted = {0.0, 0.8, 1.6, 2.4, 3.2, 4.0, 4.8, 5.6};
		List<Double> shiftedStamps = BuildSequencer.computeBlockTimestamps(8, 0.0, 6.0, shifted, 120.0);
		assertNotNull(shiftedStamps);
		assertNotEquals(at120, shiftedStamps);
	}
}
