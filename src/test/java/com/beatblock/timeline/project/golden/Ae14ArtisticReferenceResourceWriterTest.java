package com.beatblock.timeline.project.golden;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.project.OscProjectStore;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Explicit AE.1.4 resource regeneration (not run in ordinary CI unit suites).
 * <pre>
 *   python tools/gen_ae14_synthetic_audio.py
 *   ./gradlew test -Dbeatblock.writeAe14Resources=true --tests *.Ae14ArtisticReferenceResourceWriterTest
 * </pre>
 */
@WithBeatBlockContext
@EnabledIfSystemProperty(named = "beatblock.writeAe14Resources", matches = "true")
class Ae14ArtisticReferenceResourceWriterTest {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void writeAe14ArtisticReferenceProjects() throws Exception {
		Path projectsDir = Paths.get("src/test/resources/projects");
		Files.createDirectories(projectsDir);
		Path audioDir = Paths.get("src/test/resources/audio/ae14");
		Path portableRoot = Paths.get("src/test/resources/portable/ae14");

		List<PortableSpec> specs = List.of(
			new PortableSpec("ae14-a-gravity.osc", "AE14-Gravity", "gravity", Ae14ArtisticReferenceFixtures.gravity()),
			new PortableSpec("ae14-b-pulse.osc", "AE14-Pulse", "pulse", Ae14ArtisticReferenceFixtures.pulse()),
			new PortableSpec(
				"ae14-c-rhythm-dialogue.osc",
				"AE14-Rhythm-Dialogue",
				"rhythm-dialogue",
				Ae14ArtisticReferenceFixtures.rhythmDialogue())
		);

		for (PortableSpec spec : specs) {
			GoldenProjectContext ctx = spec.context();
			Timeline timeline = ctx.timeline();
			// Golden / synthetic label retained for in-repo Level B fixtures.
			Path goldenOut = projectsDir.resolve(spec.goldenOscName());
			OscProjectStore.save(goldenOut, timeline, ctx.layers());
			assertTrue(Files.size(goldenOut) > 100, "expected non-empty " + goldenOut);

			Path pack = portableRoot.resolve(spec.packDir());
			Files.createDirectories(pack);
			String wavName = spec.stem() + ".wav";
			String beatsName = spec.stem() + ".beats.txt";
			Files.copy(audioDir.resolve(wavName), pack.resolve(wavName), StandardCopyOption.REPLACE_EXISTING);
			Files.copy(audioDir.resolve(beatsName), pack.resolve(beatsName), StandardCopyOption.REPLACE_EXISTING);
			Files.copy(audioDir.resolve("LICENSE.txt"), pack.resolve("LICENSE.txt"), StandardCopyOption.REPLACE_EXISTING);

			timeline.setMetadata("audioPath", wavName);
			// BB-384: keep / refresh formal root clip bound to relative pack audio.
			com.beatblock.timeline.rendering.TimelineAudioBindingSupport.clearAudioClipsUserCleared(timeline);
			com.beatblock.timeline.Track audioTrack =
				timeline.getTrack(com.beatblock.timeline.Timeline.TRACK_ID_AUDIO);
			if (audioTrack != null && audioTrack.getClips().isEmpty()) {
				com.beatblock.timeline.rendering.TimelineAudioBindingSupport.ensureLegacyRootAudioClip(
					timeline, null, wavName, false);
			} else if (audioTrack != null && !audioTrack.getClips().isEmpty()) {
				var root = audioTrack.getClips().getFirst();
				if (root != null) {
					timeline.setMetadata("clipAudioPath_" + root.getId(), wavName);
					timeline.setMetadata("audioRootClipId", root.getId());
				}
			}
			Path portableOsc = pack.resolve(spec.stem() + ".osc");
			OscProjectStore.save(portableOsc, timeline, ctx.layers());
			stripAbsoluteProjectPath(portableOsc, wavName);
			assertTrue(Files.size(portableOsc) > 100, "expected non-empty " + portableOsc);
		}
	}

	/** BB-376: distribution OSC must use relative audio and no developer absolute projectPath. */
	private static void stripAbsoluteProjectPath(Path oscFile, String relativeAudio) throws Exception {
		JsonObject root = OscProjectStore.readRoot(oscFile);
		root.addProperty("audioPath", relativeAudio);
		root.addProperty("projectPath", "");
		Files.writeString(oscFile, GSON.toJson(root));
	}

	private record PortableSpec(
		String goldenOscName,
		String packDir,
		String stem,
		GoldenProjectContext context
	) {}
}
