package com.beatblock.timeline.rendering;

import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatmapMeta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TimelineAudioDropHandlerTest {

	@TempDir
	Path tempDir;

	@Test
	void isBeatmapReadyWhenNoStemSeparation() {
		BeatmapMeta meta = new BeatmapMeta(
			"song.wav", 60_000, 120, 1.0, "4/4", 44_100, "", "", null, null, null);
		Beatmap beatmap = new Beatmap(1, meta, List.of(), List.of(), null, null);

		assertTrue(TimelineAudioDropHandler.isBeatmapReadyForImmediateApply(beatmap));
	}

	@Test
	void isBeatmapNotReadyWhenStemFileMissing(@TempDir Path dir) {
		assertFalse(TimelineAudioDropHandler.isBeatmapReadyForImmediateApply(beatmapWithStem(dir, "missing.wav")));
	}

	@Test
	void isBeatmapReadyForContainedRelativeStem(@TempDir Path dir) throws Exception {
		Files.write(dir.resolve("drums.wav"), new byte[1025]);
		Beatmap beatmap = beatmapWithStem(dir, "drums.wav");

		assertTrue(TimelineAudioDropHandler.isBeatmapReadyForImmediateApply(beatmap));
	}

	@Test
	void isBeatmapNotReadyForAbsoluteOrEscapingStem(@TempDir Path dir) throws Exception {
		Path stem = Files.write(dir.resolve("drums.wav"), new byte[1025]);

		assertFalse(TimelineAudioDropHandler.isBeatmapReadyForImmediateApply(beatmapWithStem(dir, stem.toString())));
		assertFalse(TimelineAudioDropHandler.isBeatmapReadyForImmediateApply(beatmapWithStem(dir, "../drums.wav")));
	}

	@Test
	void isBeatmapNotReadyForEscapingSymlink(@TempDir Path dir) throws Exception {
		Path outside = Files.write(tempDir.resolve("outside.wav"), new byte[1025]);
		Path link = dir.resolve("drums.wav");
		try {
			Files.createSymbolicLink(link, outside);
		} catch (UnsupportedOperationException | java.io.IOException | SecurityException ex) {
			assumeTrue(false, "symbolic links are unavailable: " + ex.getMessage());
			return;
		}

		assertFalse(TimelineAudioDropHandler.isBeatmapReadyForImmediateApply(beatmapWithStem(dir, "drums.wav")));
	}

	private static Beatmap beatmapWithStem(Path dir, String stemPath) {
		BeatmapMeta meta = new BeatmapMeta(
			"song.wav", 60_000, 120, 1.0, "4/4", 44_100, "", "", null, "demucs",
			Map.of("drums", stemPath));
		Beatmap beatmap = new Beatmap(1, meta, List.of(), List.of(), null, null);
		beatmap.beatmapFilePath = dir.resolve("song.beatmap");
		return beatmap;
	}
}
