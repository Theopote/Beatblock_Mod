package com.beatblock.automap.spatial;

import com.beatblock.BeatBlock;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * AE.3.4: fixture integrity + load committed portable packs when present.
 */
@WithBeatBlockContext
class Ae34PortableReferenceTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void fixturesExposeFourPacksWithSpatialModes() {
		List<Map.Entry<String, GoldenProjectContext>> packs = Ae34SpatialReferenceFixtures.all();
		assertTrue(packs.size() >= 4);
		boolean sawMirror = false;
		boolean sawAlternate = false;
		boolean sawRadial = false;
		for (Map.Entry<String, GoldenProjectContext> entry : packs) {
			GoldenProjectContext ctx = entry.getValue();
			assertTrue(ctx.timeline().getDurationSeconds() >= 18.0);
			List<TimelineAnimationEvent> events = ctx.timeline().getAnimationEvents(Timeline.TRACK_ID_ANIMATION_BLOCK);
			assertFalse(events.isEmpty());
			assertTrue(ctx.layers().getAll().size() >= 2, entry.getKey());
			for (TimelineAnimationEvent event : events) {
				SpatialParams spatial = SpatialParams.fromMap(event.getParameters());
				if (!spatial.inheritGroupSpatial()) {
					if (spatial.mode() == SpatialDispatchMode.MIRROR) sawMirror = true;
					if (spatial.mode() == SpatialDispatchMode.ALTERNATE) sawAlternate = true;
					if (spatial.mode() == SpatialDispatchMode.RADIAL) sawRadial = true;
				}
			}
		}
		assertTrue(sawMirror, "Architectural Field should author MIRROR");
		assertTrue(sawAlternate, "Architectural Field should author ALTERNATE");
		assertTrue(sawRadial, "Radial Resonance should author RADIAL");
	}

	@Test
	void spatialWaveCompilesAndBakesSharedSchedule() {
		GoldenProjectContext ctx = Ae34SpatialReferenceFixtures.spatialWave();
		registerStages(ctx.layers());
		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(ctx.timeline(), engine, null);
		assertFalse(snap.compiledStageEvents().isEmpty());
		boolean anySchedule = false;
		for (CompiledStageEvent stage : snap.compiledStageEvents()) {
			if (stage.spatialSchedule() != null && stage.spatialSchedule().hasPropagation()) {
				anySchedule = true;
				break;
			}
		}
		assertTrue(anySchedule, "expected at least one baked spatial schedule");
	}

	@ParameterizedTest
	@CsvSource({
		"AE34-Spatial-Wave,spatial-wave",
		"AE34-Radial-Resonance,radial-resonance",
		"AE34-Architectural-Field,architectural-field",
		"AE34-Spatial-Symphony,spatial-symphony"
	})
	void loadCommittedPortablePackWhenPresent(String packDir, String stem) throws Exception {
		Path osc = Paths.get("src/test/resources/portable/ae34").resolve(packDir).resolve(stem + ".osc");
		assumeTrue(Files.isRegularFile(osc), "pack not committed yet: " + osc);

		Timeline timeline = Timeline.createDefault();
		BuildLayerManager layers = new BuildLayerManager(new com.beatblock.engine.StageObjectSystem());
		OscProjectStore.load(osc, layers, timeline);
		assertNotNull(timeline.getMetadata("projectId"));
		assertFalse(timeline.getAnimationEvents(Timeline.TRACK_ID_ANIMATION_BLOCK).isEmpty()
			|| !timeline.getAutoAnimationEvents().isEmpty());
		assertTrue(layers.getAll().size() >= 2);
		Path wav = osc.getParent().resolve(stem + ".wav");
		assertTrue(Files.isRegularFile(wav), "missing wav beside " + osc);
	}

	private static void registerStages(BuildLayerManager layers) {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		for (var layer : layers.getAll()) {
			if (layer.getStageObject() != null) {
				system.registerReplace(layer.getStageObject());
			}
		}
	}
}
