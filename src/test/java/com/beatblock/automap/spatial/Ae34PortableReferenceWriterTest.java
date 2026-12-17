package com.beatblock.automap.spatial;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.4 Phases F–J: write portable ae34 OSC packs (gated; does not auto-overwrite in CI).
 * <pre>
 *   ./gradlew test -Dbeatblock.writeAe34Resources=true --tests *.Ae34PortableReferenceWriterTest
 * </pre>
 */
@WithBeatBlockContext
@EnabledIfSystemProperty(named = "beatblock.writeAe34Resources", matches = "true")
class Ae34PortableReferenceWriterTest {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void writeAe34PortablePacks() throws Exception {
		Path audioDir = Paths.get("src/test/resources/audio/ae14");
		Path portableRoot = Paths.get("src/test/resources/portable/ae34");
		Files.createDirectories(portableRoot);

		for (Map.Entry<String, GoldenProjectContext> entry : Ae34SpatialReferenceFixtures.all()) {
			String packDir = entry.getKey();
			GoldenProjectContext ctx = entry.getValue();
			String stem = Ae34SpatialReferenceFixtures.oscStem(packDir);
			String ae14Stem = Ae34SpatialReferenceFixtures.ae14AudioStem(packDir);
			Path wavSrc = audioDir.resolve(ae14Stem + ".wav");
			assertTrue(Files.isRegularFile(wavSrc), "missing AE14 wav " + wavSrc);

			Path outDir = portableRoot.resolve(packDir);
			Files.createDirectories(outDir);
			String wavName = stem + ".wav";
			Files.copy(wavSrc, outDir.resolve(wavName), StandardCopyOption.REPLACE_EXISTING);
			Path beats = audioDir.resolve(ae14Stem + ".beats.txt");
			if (Files.isRegularFile(beats)) {
				Files.copy(beats, outDir.resolve(stem + ".beats.txt"), StandardCopyOption.REPLACE_EXISTING);
			}
			Path license = audioDir.resolve("LICENSE.txt");
			if (Files.isRegularFile(license)) {
				Files.copy(license, outDir.resolve("LICENSE.txt"), StandardCopyOption.REPLACE_EXISTING);
			}

			Timeline timeline = ctx.timeline();
			timeline.setMetadata("audioPath", wavName);
			timeline.setMetadata("projectId", "ae34-" + stem);
			TimelineAudioBindingSupport.clearAudioClipsUserCleared(timeline);
			TimelineAudioBindingSupport.ensureLegacyRootAudioClip(timeline, null, wavName, false);

			Path osc = outDir.resolve(stem + ".osc");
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
}
