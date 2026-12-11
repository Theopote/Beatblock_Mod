package com.beatblock.audio.cache;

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

class BeatmapAnalysisCacheTest {
	@TempDir Path tempDir;

	@Test
	void cleanupRefusesParentTraversal() throws Exception {
		Path cacheDir = Files.createDirectory(tempDir.resolve("cache"));
		Path outside = Files.writeString(tempDir.resolve("outside.wav"), "content");
		BeatmapAnalysisCache.cleanupDemucsStemArtifacts(
			beatmapWithStem("../outside.wav"), cacheDir.resolve("song.beatmap"));
		assertTrue(Files.exists(outside));
	}

	@Test
	void cleanupRefusesEscapingSymlink() throws Exception {
		Path cacheDir = Files.createDirectory(tempDir.resolve("cache"));
		Path outside = Files.writeString(tempDir.resolve("outside.wav"), "content");
		Path link = cacheDir.resolve("stem.wav");
		try {
			Files.createSymbolicLink(link, outside);
		} catch (UnsupportedOperationException | java.io.IOException | SecurityException ex) {
			assumeTrue(false, "symbolic links are unavailable: " + ex.getMessage());
			return;
		}

		BeatmapAnalysisCache.cleanupDemucsStemArtifacts(
			beatmapWithStem("stem.wav"), cacheDir.resolve("song.beatmap"));

		assertTrue(Files.exists(outside));
		assertTrue(Files.exists(link));
	}

	@Test
	void cleanupDeletesStemInsideBeatmapDirectory() throws Exception {
		Path cacheDir = Files.createDirectory(tempDir.resolve("cache"));
		Path stem = Files.writeString(cacheDir.resolve("stem.wav"), "content");
		BeatmapAnalysisCache.cleanupDemucsStemArtifacts(
			beatmapWithStem("stem.wav"), cacheDir.resolve("song.beatmap"));
		assertFalse(Files.exists(stem));
	}

	@Test
	void sameNameDifferentPathsGetDifferentBeatmapPaths() throws Exception {
		Path outputDir = Files.createDirectory(tempDir.resolve("out"));
		Path a = tempDir.resolve("folder-a").resolve("song.mp3");
		Path b = tempDir.resolve("folder-b").resolve("song.mp3");
		Files.createDirectories(a.getParent());
		Files.createDirectories(b.getParent());
		Files.writeString(a, "a");
		Files.writeString(b, "b");

		Path basicA = BeatmapAnalysisCache.buildBeatmapPath(outputDir, a, false);
		Path basicB = BeatmapAnalysisCache.buildBeatmapPath(outputDir, b, false);

		assertFalse(basicA.equals(basicB), "同名不同路径音频不得生成相同缓存文件");
		assertTrue(basicA.getFileName().toString().startsWith("song-"));
		assertTrue(basicB.getFileName().toString().startsWith("song-"));
	}

	@Test
	void samePathOverwriteChangesCacheIdentity() throws Exception {
		Path outputDir = Files.createDirectory(tempDir.resolve("out-overwrite"));
		Path audio = tempDir.resolve("overwrite").resolve("song.mp3");
		Files.createDirectories(audio.getParent());
		Files.writeString(audio, "song-v1");
		Path first = BeatmapAnalysisCache.buildBeatmapPath(outputDir, audio, false);
		String firstFp = BeatmapAnalysisCache.audioIdentityFingerprint(audio);

		Thread.sleep(5);
		Files.writeString(audio, "song-v2-different-bytes");
		Path second = BeatmapAnalysisCache.buildBeatmapPath(outputDir, audio, false);
		String secondFp = BeatmapAnalysisCache.audioIdentityFingerprint(audio);

		assertFalse(first.equals(second), "同路径覆盖换歌后缓存路径必须变化");
		assertFalse(firstFp.equals(secondFp), "同路径覆盖换歌后指纹必须变化");
	}

	private static Beatmap beatmapWithStem(String stemPath) {
		BeatmapMeta meta = new BeatmapMeta(
			"song.wav", 1_000, 120, 1, "4/4", 44_100, "", "3.0.0",
			null, "demucs", Map.of("drums", stemPath));
		return new Beatmap(3, meta, List.of(), List.of(), null, Map.of());
	}
}
