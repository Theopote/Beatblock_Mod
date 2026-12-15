package com.beatblock.timeline.project.golden;

import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.project.OscProjectStore;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.DataInputStream;
import java.io.InputStream;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-370 / BB-376: WAV headers, beat grid, and portable relative-audio packs.
 */
@WithBeatBlockContext
class Ae14PortableReferenceTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@ParameterizedTest
	@CsvSource({
		"gravity.wav, 18.0",
		"pulse.wav, 18.0",
		"rhythm-dialogue.wav, 24.0"
	})
	void ae14WavHeaderMatchesGenerator(String file, double durationSeconds) throws Exception {
		Path wav = Paths.get("src/test/resources/audio/ae14").resolve(file);
		assertTrue(Files.isRegularFile(wav), wav.toString());
		WavInfo info = readPcmWav(wav);
		assertEquals(1, info.channels());
		assertEquals(16, info.bitsPerSample());
		assertEquals(22050, info.sampleRate());
		assertEquals(durationSeconds, info.frameCount() / (double) info.sampleRate(), 0.02);

		Path beats = wav.resolveSibling(file.replace(".wav", ".beats.txt"));
		List<String> lines = Files.readAllLines(beats);
		assertTrue(lines.getFirst().startsWith("SYNTHETIC"));
		assertTrue(lines.stream().anyMatch(l -> l.startsWith("BPM=120")));
		assertTrue(lines.stream().anyMatch(l -> l.startsWith("DURATION=")));
		long beatCount = lines.stream().filter(l -> l.matches("\\d+\\.\\d+")).count();
		assertTrue(beatCount >= durationSeconds * 2 - 1, "beatCount=" + beatCount);
	}

	@ParameterizedTest
	@CsvSource({
		"AE14-Gravity, gravity",
		"AE14-Pulse, pulse",
		"AE14-Rhythm-Dialogue, rhythm-dialogue"
	})
	void portablePackResolvesRelativeAudio(String packDir, String stem) throws Exception {
		Path pack = Paths.get("src/test/resources/portable/ae14").resolve(packDir);
		Path osc = pack.resolve(stem + ".osc");
		Path wav = pack.resolve(stem + ".wav");
		assertTrue(Files.isRegularFile(osc), "missing " + osc + " — run writer with -Dbeatblock.writeAe14Resources=true");
		assertTrue(Files.isRegularFile(wav));
		assertTrue(Files.isRegularFile(pack.resolve(stem + ".beats.txt")));
		assertTrue(Files.isRegularFile(pack.resolve("LICENSE.txt")));

		JsonObject root = OscProjectStore.readRoot(osc);
		String audioPath = root.get("audioPath").getAsString();
		assertEquals(stem + ".wav", audioPath);
		String projectPath = root.has("projectPath") && !root.get("projectPath").isJsonNull()
			? root.get("projectPath").getAsString()
			: "";
		assertFalse(projectPath.matches("(?i)^[A-Z]:\\\\.*") || projectPath.startsWith("/"),
			"portable OSC must not embed absolute projectPath: " + projectPath);

		Path resolved = AudioPathPolicy.resolveEmbedded(audioPath, pack);
		assertTrue(Files.isSameFile(resolved, wav.toAbsolutePath().normalize()));
	}

	@Test
	void dialogueCallResponseMapsLowDropHighPulse() {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.rhythmDialogue();
		int drops = 0;
		int pulses = 0;
		var track = ctx.timeline().getTrack(com.beatblock.timeline.Timeline.TRACK_ID_ANIMATION_BLOCK);
		for (var clip : track.getClips()) {
			for (var event : clip.getEvents()) {
				if (event == null) continue;
				String id = event.getId();
				if (id == null || !(id.startsWith("rd-call-") || id.startsWith("rd-resp-"))) continue;
				double impact = com.beatblock.timeline.impact.ImpactAnchorTiming.impactTimeSeconds(
					event.getTimeSeconds(),
					event.getParameters(),
					((Number) event.getParameters().getOrDefault("durationSeconds", 1.0)).doubleValue());
				boolean integerBeat = Math.abs(impact - Math.round(impact)) < 1e-6;
				String type = String.valueOf(event.getParameters().get("animationType"));
				if (integerBeat) {
					assertEquals("RhythmDrop", type, "integer beat " + impact);
					drops++;
				} else {
					assertEquals("Pulse", type, "half beat " + impact);
					pulses++;
				}
			}
		}
		assertTrue(drops >= 4);
		assertTrue(pulses >= 4);
	}

	private static WavInfo readPcmWav(Path wav) throws Exception {
		try (InputStream raw = Files.newInputStream(wav);
			 DataInputStream in = new DataInputStream(raw)) {
			assertEquals("RIFF", readFourCc(in));
			in.readInt(); // file size
			assertEquals("WAVE", readFourCc(in));
			int sampleRate = 0;
			int channels = 0;
			int bits = 0;
			int dataBytes = 0;
			while (in.available() > 0) {
				String chunk = readFourCc(in);
				int size = Integer.reverseBytes(in.readInt());
				if ("fmt ".equals(chunk)) {
					int audioFormat = Short.reverseBytes(in.readShort()) & 0xffff;
					channels = Short.reverseBytes(in.readShort()) & 0xffff;
					sampleRate = Integer.reverseBytes(in.readInt());
					in.readInt(); // byte rate
					in.readShort(); // block align
					bits = Short.reverseBytes(in.readShort()) & 0xffff;
					assertEquals(1, audioFormat, "PCM");
					int remaining = size - 16;
					if (remaining > 0) {
						in.skipBytes(remaining);
					}
				} else if ("data".equals(chunk)) {
					dataBytes = size;
					break;
				} else {
					in.skipBytes(size);
				}
			}
			int frameBytes = Math.max(1, channels * (bits / 8));
			return new WavInfo(channels, bits, sampleRate, dataBytes / frameBytes);
		}
	}

	private static String readFourCc(DataInputStream in) throws Exception {
		byte[] b = in.readNBytes(4);
		return new String(b, java.nio.charset.StandardCharsets.US_ASCII);
	}

	private record WavInfo(int channels, int bitsPerSample, int sampleRate, int frameCount) {}
}
