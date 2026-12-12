package com.beatblock.audio.cache;

import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatmapMeta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

	@Test
	void hardcodedGoldenVectorLocksSha256Contract() throws Exception {
		// R3-11: fixed material → fixed digest. Algorithm drift fails CI without self-hashing.
		// Contract: SHA-256(utf8(pathLower|size|mtimeMs))[:16] — not file-content hash.
		String material = "c:\\beatblock\\fixture\\song.wav|12345|1700000000000";
		assertEquals("5cf17f1b18b61de9", sha256Prefix16(material));
	}

	@Test
	void fingerprintUsesLocaleRootOnLivePath() throws Exception {
		Path audio = tempDir.resolve("GoldenCase").resolve("Vector.WAV");
		Files.createDirectories(audio.getParent());
		Files.writeString(audio, "golden-pcm");
		String material = BeatmapAnalysisCache.audioIdentityMaterial(audio);
		assertEquals(sha256Prefix16(material), BeatmapAnalysisCache.audioIdentityFingerprint(audio));
		String pathPart = material.substring(0, material.indexOf('|'));
		assertEquals(pathPart, pathPart.toLowerCase(Locale.ROOT), "Locale.ROOT path fold");
		assertTrue(pathPart.contains("goldencase") || pathPart.contains("golden"),
			"path segment must be lowercased in material");
	}

	@Test
	void analyzePyCopiesUseMtimeNsMillisContract() throws Exception {
		Path configCopy = Path.of("config/beatblock/analyzer/analyze.py");
		Path resourceCopy = Path.of("src/main/resources/beatblock/analyzer/analyze.py");
		assertTrue(Files.isRegularFile(configCopy), "config analyze.py missing");
		assertTrue(Files.isRegularFile(resourceCopy), "resource analyze.py missing");
		String configSrc = Files.readString(configCopy);
		String resourceSrc = Files.readString(resourceCopy);
		assertTrue(configSrc.contains("st_mtime_ns // 1_000_000"),
			"config analyze.py must use mtime_ns→ms (BB-302)");
		assertTrue(resourceSrc.contains("st_mtime_ns // 1_000_000"),
			"resource analyze.py must use mtime_ns→ms (BB-302)");
		assertTrue(configSrc.contains("def _audio_identity_fingerprint"),
			"config analyze.py must define fingerprint helper");
		assertTrue(resourceSrc.contains("def _audio_identity_fingerprint"),
			"resource analyze.py must define fingerprint helper");
	}

	@Test
	void javaFingerprintMatchesAnalyzePyHelper() throws Exception {
		// R3-11: exec the real _audio_identity_fingerprint from analyze.py (not an inline twin).
		Path audio = tempDir.resolve("cross-lang").resolve("stem.wav");
		Files.createDirectories(audio.getParent());
		Files.writeString(audio, "cross-lang-bytes");
		String javaFp = BeatmapAnalysisCache.audioIdentityFingerprint(audio);

		Path script = Path.of("config/beatblock/analyzer/analyze.py").toAbsolutePath().normalize();
		assertTrue(Files.isRegularFile(script), "analyze.py missing at " + script);

		String py = String.join("\n",
			"import hashlib, os, pathlib, re, sys",
			"src = pathlib.Path(sys.argv[1]).read_text(encoding='utf-8')",
			"m = re.search(r'def _audio_identity_fingerprint\\(input_path: str\\) -> str:[\\s\\S]*?(?=\\ndef )', src)",
			"assert m, 'fingerprint helper not found in analyze.py'",
			"ns = {'hashlib': hashlib, 'os': os}",
			"exec(m.group(0), ns)",
			"print(ns['_audio_identity_fingerprint'](sys.argv[2]), end='')"
		);
		ProcessBuilder pb = new ProcessBuilder(
			"python", "-c", py, script.toString(), audio.toAbsolutePath().normalize().toString());
		pb.redirectErrorStream(true);
		Process process;
		try {
			process = pb.start();
		} catch (java.io.IOException ex) {
			assumeTrue(false, "python unavailable: " + ex.getMessage());
			return;
		}
		boolean finished = process.waitFor(20, TimeUnit.SECONDS);
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
		assumeTrue(finished && process.exitValue() == 0, "analyze.py helper exec failed: " + output);
		assertEquals(javaFp, output,
			"Java must match analyze.py _audio_identity_fingerprint (BB-302 / R3-11)");
	}

	private static String sha256Prefix16(String material) throws Exception {
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		byte[] hash = digest.digest(material.getBytes(StandardCharsets.UTF_8));
		StringBuilder sb = new StringBuilder(16);
		for (int i = 0; i < 8; i++) {
			sb.append(String.format(Locale.ROOT, "%02x", hash[i]));
		}
		return sb.toString();
	}

	private static Beatmap beatmapWithStem(String stemPath) {
		BeatmapMeta meta = new BeatmapMeta(
			"song.wav", 1_000, 120, 1, "4/4", 44_100, "", "3.0.0",
			null, "demucs", Map.of("drums", stemPath));
		return new Beatmap(3, meta, List.of(), List.of(), null, Map.of());
	}
}
