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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.4.1: fixture integrity + committed portable packs must load (hard fail, no assumeTrue).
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
		boolean sawYAxis = false;
		for (Map.Entry<String, GoldenProjectContext> entry : packs) {
			GoldenProjectContext ctx = entry.getValue();
			assertTrue(ctx.timeline().getDurationSeconds() >= 18.0);
			Object bpm = ctx.timeline().getMetadata("bpm");
			assertEquals(120.0, ((Number) bpm).doubleValue(), 1e-6, entry.getKey());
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
				Object axis = event.getParameters().get("spatialAxis");
				if (axis != null && "Y".equalsIgnoreCase(String.valueOf(axis))) {
					sawYAxis = true;
				}
			}
		}
		assertTrue(sawMirror, "Architectural Field should author MIRROR");
		assertTrue(sawAlternate, "Architectural Field should author ALTERNATE");
		assertTrue(sawRadial, "Radial Resonance should author RADIAL");
		assertTrue(sawYAxis, "Spatial Symphony pillars should author spatialAxis=Y");
	}

	@Test
	void architecturalFieldIsVerticalFacade() {
		GoldenProjectContext ctx = Ae34SpatialReferenceFixtures.architecturalField();
		var facade = ctx.layers().getAll().stream()
			.filter(l -> l.getStageObject() != null && "Facade".equals(l.getStageObject().getId()))
			.findFirst()
			.orElseThrow();
		var blocks = facade.getStageObject().getBlocks();
		assertEquals(96, blocks.size());
		int minY = blocks.stream().mapToInt(b -> b.getY()).min().orElse(-1);
		int maxY = blocks.stream().mapToInt(b -> b.getY()).max().orElse(-1);
		assertTrue(maxY > minY, "facade must span multiple Y levels");
		int zValues = (int) blocks.stream().map(b -> b.getZ()).distinct().count();
		assertEquals(1, zValues, "vertical facade uses a single Z plane");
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
		"AE34-Spatial-Wave,spatial-wave,20",
		"AE34-Radial-Resonance,radial-resonance,20",
		"AE34-Architectural-Field,architectural-field,24",
		"AE34-Spatial-Symphony,spatial-symphony,30"
	})
	void loadCommittedPortablePackMustSucceed(String packDir, String stem, double expectedDuration) throws Exception {
		Path osc = Paths.get("src/test/resources/portable/ae34").resolve(packDir).resolve(stem + ".osc");
		assertTrue(Files.isRegularFile(osc), "missing committed pack: " + osc);
		String oscText = Files.readString(osc);
		assertFalse(oscText.contains("synthetic://"), "OSC must not contain synthetic:// : " + osc);

		Timeline timeline = Timeline.createDefault();
		BuildLayerManager layers = new BuildLayerManager(new com.beatblock.engine.StageObjectSystem());
		OscProjectStore.load(osc, layers, timeline);
		assertNotNull(timeline.getMetadata("projectId"));
		assertEquals(expectedDuration, timeline.getDurationSeconds(), 1e-3);
		assertFalse(timeline.getAnimationEvents(Timeline.TRACK_ID_ANIMATION_BLOCK).isEmpty()
			|| !timeline.getAutoAnimationEvents().isEmpty());
		assertTrue(layers.getAll().size() >= 2);
		Path wav = osc.getParent().resolve(stem + ".wav");
		assertTrue(Files.isRegularFile(wav), "missing wav beside " + osc);
		Object clipPath = timeline.getMetadata().entrySet().stream()
			.filter(e -> e.getKey().startsWith("clipAudioPath_"))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElse(null);
		if (clipPath != null) {
			assertFalse(String.valueOf(clipPath).contains("synthetic://"), "clip audio path: " + clipPath);
		}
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
