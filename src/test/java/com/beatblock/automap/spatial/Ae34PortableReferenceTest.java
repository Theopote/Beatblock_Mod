package com.beatblock.automap.spatial;

import com.beatblock.BeatBlock;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.DecodedAudio;
import com.beatblock.audio.WavDecoder;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.Track;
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
import java.nio.file.StandardCopyOption;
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
		assertEquals(120.0, ((Number) timeline.getMetadata("bpm")).doubleValue(), 1e-6);
		assertFalse(timeline.getAnimationEvents(Timeline.TRACK_ID_ANIMATION_BLOCK).isEmpty()
			|| !timeline.getAutoAnimationEvents().isEmpty());
		assertTrue(layers.getAll().size() >= 2);
		Path wav = osc.getParent().resolve(stem + ".wav");
		assertTrue(Files.isRegularFile(wav), "missing wav beside " + osc);

		// BB-438: decode WAV — sample rate, frames, duration (hard fail, no assumeTrue).
		DecodedAudio decoded = WavDecoder.loadFromPath(wav.toAbsolutePath().toString());
		assertNotNull(decoded, "WAV must decode: " + wav);
		assertTrue(decoded.getSampleRate() >= 8000, "sampleRate=" + decoded.getSampleRate());
		assertTrue(decoded.getSampleCount() > 0, "empty PCM");
		assertEquals(expectedDuration, decoded.getDurationSeconds(), 0.15,
			"decoded duration vs pack");

		Path beats = osc.getParent().resolve(stem + ".beats.txt");
		assertTrue(Files.isRegularFile(beats), "missing beats: " + beats);
		String beatsHeader = Files.readAllLines(beats).getFirst();
		assertTrue(beatsHeader.contains("bpm=120"), "beats BPM header: " + beatsHeader);
		assertTrue(beatsHeader.contains(String.format("duration=%.3f", expectedDuration)),
			"beats duration header: " + beatsHeader);

		Object audioPath = timeline.getMetadata("audioPath");
		assertNotNull(audioPath);
		assertFalse(String.valueOf(audioPath).contains("synthetic://"));
		assertFalse(Path.of(String.valueOf(audioPath)).isAbsolute(), "audioPath must be relative: " + audioPath);
		assertTrue(Files.isRegularFile(osc.getParent().resolve(String.valueOf(audioPath))));

		// BB-446: every audio clip must have a resolvable binding (not only existing metadata keys).
		assertAllAudioClipsBoundAndDecodable(timeline, osc.getParent());
	}

	@ParameterizedTest
	@CsvSource({
		"AE34-Spatial-Wave,spatial-wave,20",
		"AE34-Radial-Resonance,radial-resonance,20",
		"AE34-Architectural-Field,architectural-field,24",
		"AE34-Spatial-Symphony,spatial-symphony,30"
	})
	void bb438PackRemainsLoadableAfterDirectoryMove(String packDir, String stem, double expectedDuration)
		throws Exception {
		Path srcDir = Paths.get("src/test/resources/portable/ae34").resolve(packDir);
		Path tmp = Files.createTempDirectory("ae34-reloc-" + stem);
		try {
			Files.copy(srcDir.resolve(stem + ".osc"), tmp.resolve(stem + ".osc"), StandardCopyOption.REPLACE_EXISTING);
			Files.copy(srcDir.resolve(stem + ".wav"), tmp.resolve(stem + ".wav"), StandardCopyOption.REPLACE_EXISTING);
			Files.copy(srcDir.resolve(stem + ".beats.txt"), tmp.resolve(stem + ".beats.txt"),
				StandardCopyOption.REPLACE_EXISTING);

			Path osc = tmp.resolve(stem + ".osc");
			Timeline timeline = Timeline.createDefault();
			BuildLayerManager layers = new BuildLayerManager(new com.beatblock.engine.StageObjectSystem());
			OscProjectStore.load(osc, layers, timeline);
			assertEquals(expectedDuration, timeline.getDurationSeconds(), 1e-3);

			assertAllAudioClipsBoundAndDecodable(timeline, tmp);
			Path wav = tmp.resolve(String.valueOf(timeline.getMetadata("audioPath")));
			assertTrue(Files.isRegularFile(wav));
			DecodedAudio decoded = WavDecoder.loadFromPath(wav.toAbsolutePath().toString());
			assertNotNull(decoded);
			assertEquals(expectedDuration, decoded.getDurationSeconds(), 0.15);
		} finally {
			try (var walk = Files.walk(tmp)) {
				walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
					try {
						Files.deleteIfExists(p);
					} catch (Exception ignored) {
					}
				});
			}
		}
	}

	/** BB-446: walk actual audio clips; resolve via AudioPathPolicy; decode each binding. */
	private static void assertAllAudioClipsBoundAndDecodable(Timeline timeline, Path projectRoot)
		throws Exception {
		Track audio = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		assertNotNull(audio, "audio track missing");
		assertFalse(audio.getClips().isEmpty(), "expected at least one audio clip");
		for (Clip clip : audio.getClips()) {
			String clipId = clip.getId();
			Object pathObj = timeline.getMetadata("clipAudioPath_" + clipId);
			assertNotNull(pathObj, "missing clipAudioPath_ for clip " + clipId);
			String rel = String.valueOf(pathObj);
			assertFalse(rel.contains("synthetic://"), "clip audio path: " + rel);
			assertFalse(Path.of(rel).isAbsolute(), "clip path must be relative: " + rel);
			Path resolved = AudioPathPolicy.resolveEmbedded(rel, projectRoot);
			assertTrue(Files.isRegularFile(resolved), "unresolved clip path: " + resolved);
			DecodedAudio decoded = WavDecoder.loadFromPath(resolved.toAbsolutePath().toString());
			assertNotNull(decoded, "clip WAV must decode: " + resolved);
			assertTrue(decoded.getSampleCount() > 0);
			assertTrue(decoded.getSampleRate() >= 8000);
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
