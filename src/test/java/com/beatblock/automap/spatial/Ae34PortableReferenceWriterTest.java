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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.4 / AE.3.4.1: write portable ae34 OSC packs (gated; does not auto-overwrite in CI).
 * <pre>
 *   ./gradlew test -Dbeatblock.writeAe34Resources=true --tests *.Ae34PortableReferenceWriterTest
 * </pre>
 */
@WithBeatBlockContext
@EnabledIfSystemProperty(named = "beatblock.writeAe34Resources", matches = "true")
class Ae34PortableReferenceWriterTest {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final float SAMPLE_RATE = 44100f;
	private static final double BPM = 120.0;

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
			Path outDir = portableRoot.resolve(packDir);
			Files.createDirectories(outDir);

			double duration = ctx.timeline().getDurationSeconds();
			String wavName = stem + ".wav";
			writeSyntheticWav(outDir.resolve(wavName), duration, BPM);
			writeBeatsFile(outDir.resolve(stem + ".beats.txt"), duration, BPM);

			Path license = audioDir.resolve("LICENSE.txt");
			if (Files.isRegularFile(license)) {
				Files.copy(license, outDir.resolve("LICENSE.txt"), StandardCopyOption.REPLACE_EXISTING);
			}

			Timeline timeline = ctx.timeline();
			timeline.setMetadata("audioPath", wavName);
			timeline.setMetadata("projectId", "ae34-" + stem);
			timeline.setMetadata("bpm", BPM);
			timeline.setMetadata("audioKind", "SYNTHETIC");
			TimelineAudioBindingSupport.clearAudioClipsUserCleared(timeline);
			// Drop any prior audio clips so ensure recreates with the relative path.
			var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
			if (audioTrack != null) {
				List<String> clipIds = new ArrayList<>();
				for (var clip : audioTrack.getClips()) {
					clipIds.add(clip.getId());
				}
				for (String clipId : clipIds) {
					audioTrack.removeClip(clipId);
					TimelineAudioBindingSupport.clearClipAudioMetadata(timeline, clipId);
				}
			}
			TimelineAudioBindingSupport.ensureLegacyRootAudioClip(timeline, null, wavName, false);

			Path osc = outDir.resolve(stem + ".osc");
			OscProjectStore.save(osc, timeline, ctx.layers());
			rewriteAudioPaths(osc, wavName);
			String oscText = Files.readString(osc);
			assertFalse(oscText.contains("synthetic://"), "portable OSC must not keep synthetic:// : " + osc);
			assertTrue(Files.size(osc) > 100, "expected non-empty " + osc);
			assertTrue(Files.isRegularFile(outDir.resolve(wavName)));
		}
	}

	private static void rewriteAudioPaths(Path oscFile, String relativeAudio) throws Exception {
		JsonObject root = OscProjectStore.readRoot(oscFile);
		root.addProperty("audioPath", relativeAudio);
		root.addProperty("projectPath", "");
		root.addProperty("bpm", BPM);
		rewriteClipAudioPaths(root, relativeAudio);
		if (root.has("clipMetadata") && root.get("clipMetadata").isJsonObject()) {
			rewriteClipAudioPaths(root.getAsJsonObject("clipMetadata"), relativeAudio);
		}
		Files.writeString(oscFile, GSON.toJson(root));
	}

	private static void rewriteClipAudioPaths(JsonObject obj, String relativeAudio) {
		for (String key : obj.keySet().toArray(String[]::new)) {
			if (key.startsWith("clipAudioPath_")) {
				obj.addProperty(key, relativeAudio);
			}
		}
	}

	/** Duration-matched mono PCM WAV with soft tone + click accents at BPM (BB-430). */
	static void writeSyntheticWav(Path out, double durationSeconds, double bpm) throws Exception {
		int frames = Math.max(1, (int) Math.round(durationSeconds * SAMPLE_RATE));
		int dataBytes = frames * 2;
		ByteBuffer file = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
		file.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		file.putInt(36 + dataBytes);
		file.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		file.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		file.putInt(16);
		file.putShort((short) 1); // PCM
		file.putShort((short) 1); // mono
		file.putInt((int) SAMPLE_RATE);
		file.putInt((int) SAMPLE_RATE * 2); // byte rate
		file.putShort((short) 2); // block align
		file.putShort((short) 16); // bits
		file.put("data".getBytes(StandardCharsets.US_ASCII));
		file.putInt(dataBytes);
		double beatSec = 60.0 / Math.max(1.0, bpm);
		for (int i = 0; i < frames; i++) {
			double t = i / SAMPLE_RATE;
			double tone = 0.12 * Math.sin(2.0 * Math.PI * 220.0 * t);
			double phase = t % beatSec;
			double click = phase < 0.012 ? 0.55 * Math.sin(2.0 * Math.PI * 880.0 * t) : 0.0;
			short sample = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE,
				Math.round((tone + click) * Short.MAX_VALUE)));
			file.putShort(sample);
		}
		Files.write(out, file.array());
	}

	static void writeBeatsFile(Path out, double durationSeconds, double bpm) throws Exception {
		double beatSec = 60.0 / Math.max(1.0, bpm);
		StringBuilder sb = new StringBuilder();
		sb.append(String.format(Locale.ROOT, "# bpm=%.3f duration=%.3f%n", bpm, durationSeconds));
		for (double t = 0.0; t <= durationSeconds + 1e-9; t += beatSec) {
			sb.append(String.format(Locale.ROOT, "%.6f%n", t));
		}
		Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
	}
}
