package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StemMixerTest {

	@TempDir
	Path temp;

	@Test
	void validatesWholeStemBatchBeforeDecodingOrReplacingState() throws Exception {
		Path root = Files.createDirectory(temp.resolve("beatmap"));
		Path valid = Files.write(root.resolve("drums.wav"), new byte[]{1});
		Path outside = Files.write(temp.resolve("outside.wav"), new byte[]{2});
		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			Runnable::run, Runnable::run, path -> {
				decodes.incrementAndGet();
				return prepared(path);
			});
		StemMixer mixer = new StemMixer(service);
		Map<String, Path> stems = new LinkedHashMap<>();
		stems.put("drums", valid);
		stems.put("bass", outside);

		assertFalse(mixer.loadStems(stems, root));
		assertEquals(0, decodes.get());
		assertFalse(mixer.hasStems());
	}

	@Test
	void asyncStemBatchRejectsEscapingPathsWithoutQueueingWork() throws Exception {
		Path root = Files.createDirectory(temp.resolve("beatmap"));
		Path outside = Files.write(temp.resolve("outside.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, StemMixerTest::prepared);
		StemMixer mixer = new StemMixer(service);
		AtomicBoolean completed = new AtomicBoolean();

		mixer.loadStemsAsync(Map.of("drums", outside), root, success -> completed.set(!success));

		assertTrue(completed.get());
		assertTrue(workers.isEmpty());
	}

	@Test
	void asyncStemBatchDefersDecodeToWorker() throws Exception {
		Path root = Files.createDirectory(temp.resolve("beatmap"));
		Path valid = Files.write(root.resolve("drums.wav"), new byte[]{1});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> {
				decodes.incrementAndGet();
				return prepared(path);
			});
		StemMixer mixer = new StemMixer(service);

		mixer.loadStemsAsync(Map.of("drums", valid), root, success -> {});

		assertEquals(0, decodes.get());
		assertEquals(1, workers.size());
	}

	private static PreparedAudio prepared(Path path) {
		AudioFormat format = new AudioFormat(44100.0f, 16, 1, true, false);
		return new PreparedAudio(path, new byte[]{0, 0}, format, 1.0, null);
	}
}
