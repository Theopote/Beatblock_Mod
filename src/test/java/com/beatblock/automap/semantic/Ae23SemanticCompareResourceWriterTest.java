package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.AudioAnalysisEngine;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.AutoMapStyle;
import com.beatblock.automap.engine.Complexity;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.golden.Ae14ArtisticReferenceFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.2.3 Phase G: write loadable baseline vs semantic compare OSC packs using AE14 audio.
 * <pre>
 *   ./gradlew test -Dbeatblock.writeAe23Resources=true --tests *.Ae23SemanticCompareResourceWriterTest
 * </pre>
 */
@WithBeatBlockContext
@EnabledIfSystemProperty(named = "beatblock.writeAe23Resources", matches = "true")
class Ae23SemanticCompareResourceWriterTest {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void writeAe23ComparePortablePacks() throws Exception {
		Path audioDir = Paths.get("src/test/resources/audio/ae14");
		Path portableRoot = Paths.get("src/test/resources/portable/ae23");
		Files.createDirectories(portableRoot);

		AudioAnalysisEngine analysis = new AudioAnalysisEngine();
		List<PackSpec> packs = List.of(
			new PackSpec("AE23-Gravity-Baseline", "gravity", false, Ae14ArtisticReferenceFixtures.gravity()),
			new PackSpec("AE23-Gravity-Semantic", "gravity", true, Ae14ArtisticReferenceFixtures.gravity()),
			new PackSpec("AE23-Pulse-Baseline", "pulse", false, Ae14ArtisticReferenceFixtures.pulse()),
			new PackSpec("AE23-Pulse-Semantic", "pulse", true, Ae14ArtisticReferenceFixtures.pulse()),
			new PackSpec(
				"AE23-Rhythm-Dialogue-Baseline",
				"rhythm-dialogue",
				false,
				Ae14ArtisticReferenceFixtures.rhythmDialogue()),
			new PackSpec(
				"AE23-Rhythm-Dialogue-Semantic",
				"rhythm-dialogue",
				true,
				Ae14ArtisticReferenceFixtures.rhythmDialogue())
		);

		for (PackSpec pack : packs) {
			Path wav = audioDir.resolve(pack.stem() + ".wav");
			assertTrue(Files.isRegularFile(wav), "missing AE14 wav " + wav);
			AudioFeatureTimeline feature = analysis.analyze(wav);
			assertNotNull(feature, "analysis failed for " + wav);

			GoldenProjectContext ctx = pack.fixture();
			Timeline timeline = ctx.timeline();
			// Clear authored artistic events so Smart AutoMap owns the compare surface.
			timeline.clearAutoAnimationEvents();
			timeline.clearBlockAnimationEvents();
			timeline.clearCameraKeyframes();
			timeline.clearGlobalEvents();
			timeline.clearBuildReverseEvents();

			String wavName = pack.stem() + ".wav";
			timeline.setMetadata("audioPath", wavName);
			timeline.setMetadata("projectId", "ae23-" + pack.dir().toLowerCase());
			TimelineAudioBindingSupport.clearAudioClipsUserCleared(timeline);
			TimelineAudioBindingSupport.ensureLegacyRootAudioClip(timeline, null, wavName, false);

			AutoMapSettings settings = new AutoMapSettings();
			settings.setStyle(AutoMapStyle.EDM);
			settings.setComplexity(Complexity.MEDIUM);
			settings.setCameraEnabled(true);
			settings.setParticlesEnabled(false);
			settings.setSemanticChoreographyEnabled(pack.semantic());
			// BB-393: bind real AE14 stage IDs (exclude Ground); never fabricate missing objects.
			List<String> targets = resolveAe14StageTargets(pack.stem(), ctx.layers());
			assertTrue(targets.size() >= 1, "expected AE14 stage targets for " + pack.dir());
			settings.setTargetObjectIds(targets);

			SmartAutoMapEngine.generate(feature, settings, timeline, ctx.layers());

			Path outDir = portableRoot.resolve(pack.dir());
			Files.createDirectories(outDir);
			Files.copy(wav, outDir.resolve(wavName), StandardCopyOption.REPLACE_EXISTING);
			Path beats = audioDir.resolve(pack.stem() + ".beats.txt");
			if (Files.isRegularFile(beats)) {
				Files.copy(beats, outDir.resolve(pack.stem() + ".beats.txt"), StandardCopyOption.REPLACE_EXISTING);
			}
			Path license = audioDir.resolve("LICENSE.txt");
			if (Files.isRegularFile(license)) {
				Files.copy(license, outDir.resolve("LICENSE.txt"), StandardCopyOption.REPLACE_EXISTING);
			}

			Path osc = outDir.resolve(pack.stem() + (pack.semantic() ? "-semantic" : "-baseline") + ".osc");
			OscProjectStore.save(osc, timeline, ctx.layers());
			stripAbsoluteProjectPath(osc, wavName);
			assertTrue(Files.size(osc) > 100, "expected non-empty " + osc);
		}
	}

	private static void stripAbsoluteProjectPath(Path oscFile, String relativeAudio) throws Exception {
		JsonObject root = OscProjectStore.readRoot(oscFile);
		root.addProperty("audioPath", relativeAudio);
		root.addProperty("projectPath", "");
		Files.writeString(oscFile, GSON.toJson(root));
	}

	/**
	 * Prefer pack-specific AE14 IDs in StageCast order (low/mid/high), falling back to
	 * any non-Ground stage objects present in the fixture layers.
	 */
	static List<String> resolveAe14StageTargets(String stem, BuildLayerManager layers) {
		List<String> preferred = switch (stem != null ? stem.toLowerCase(Locale.ROOT) : "") {
			case "pulse" -> List.of("SoftCube", "PunchCube", "ElasticCube");
			case "gravity" -> List.of("DropA_0", "DropB_0", "SyncSlab");
			case "rhythm-dialogue" -> List.of("Bass_0", "Treble_0", "TuttiSlab");
			default -> List.of();
		};
		Set<String> available = collectNonGroundStageIds(layers);
		List<String> ordered = new ArrayList<>(3);
		for (String id : preferred) {
			if (available.contains(id) && !ordered.contains(id)) {
				ordered.add(id);
			}
		}
		for (String id : available) {
			if (ordered.size() >= 3) break;
			if (!ordered.contains(id)) ordered.add(id);
		}
		return List.copyOf(ordered);
	}

	private static Set<String> collectNonGroundStageIds(BuildLayerManager layers) {
		LinkedHashSet<String> ids = new LinkedHashSet<>();
		if (layers == null) return ids;
		for (BuildLayer layer : layers.getAll()) {
			if (layer == null || layer.getStageObject() == null) continue;
			String id = layer.getStageObjectId();
			if (id == null || id.isBlank()) continue;
			if ("Ground".equalsIgnoreCase(id)) continue;
			ids.add(id);
		}
		return ids;
	}

	private record PackSpec(
		String dir,
		String stem,
		boolean semantic,
		GoldenProjectContext fixture
	) {}
}
