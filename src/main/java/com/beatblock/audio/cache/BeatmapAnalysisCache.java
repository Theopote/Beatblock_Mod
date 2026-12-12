package com.beatblock.audio.cache;

import com.beatblock.audio.AnalyzerInstaller;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.beatmap.Beatmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.jspecify.annotations.Nullable;

import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;

/**
 * Beatmap / Demucs stem 磁盘缓存路径与兼容性校验。
 */
public final class BeatmapAnalysisCache {

	private static final Logger LOGGER = LoggerFactory.getLogger(BeatmapAnalysisCache.class);

	private BeatmapAnalysisCache() {}

	public static int clearBeatmapCacheForAudio(Path audioPath) {
		if (audioPath == null) return 0;
		Path outputDir;
		try {
			outputDir = AnalyzerInstaller.getBeatmapOutputDir();
		} catch (Exception e) {
			LOGGER.warn("BeatBlock AudioAnalysis: cannot resolve beatmap output dir for cache clear reason={}", e.toString());
			return 0;
		}

		Path basic = buildBeatmapPath(outputDir, audioPath, false);
		Path demucs = buildBeatmapPath(outputDir, audioPath, true);
		int removed = 0;
		removed += deleteIfExists(basic);
		removed += deleteIfExists(demucs);
		return removed;
	}

	public static int clearAllAnalysisCacheForAudio(Path audioPath) {
		if (audioPath == null) return 0;
		int removed = clearBeatmapCacheForAudio(audioPath);
		removed += deleteStemCacheForAudio(audioPath);
		return removed;
	}

	public static Path buildBeatmapPath(Path outputDir, Path audioPath, boolean demucsMode) {
		Path audioFileName = audioPath != null ? audioPath.getFileName() : null;
		String fileName = audioFileName != null ? audioFileName.toString() : "audio";
		String baseName = sanitizeBeatmapBaseName(fileName.replaceAll("\\.[^.]+$", ""));
		String audioFingerprint = audioIdentityFingerprint(audioPath);
		String separationTag = demucsMode ? "demucs" : "basic";
		return outputDir.resolve(baseName + "-" + audioFingerprint + "-" + separationTag + ".beatmap");
	}

	public static boolean isBeatmapVersionCompatible(Beatmap beatmap, boolean expectDemucs, Path beatmapPath) {
		if (beatmap == null || beatmap.meta == null) return false;
		String ver = beatmap.meta.analyzerVersion();
		if (ver == null || ver.isBlank()) return false;
		boolean versionOk;
		try {
			int major = Integer.parseInt(ver.split("\\.")[0]);
			versionOk = major >= 3;
		} catch (NumberFormatException e) {
			return false;
		}
		if (!versionOk) return false;

		boolean hasStemSeparation = beatmap.meta.hasStemSeparation();
		if (expectDemucs) {
			return hasStemSeparation && areDemucsStemsCacheCompatible(beatmap, beatmapPath);
		}
		return !hasStemSeparation;
	}

	public static void cleanupDemucsStemArtifacts(Beatmap beatmap, Path beatmapPath) {
		if (beatmap == null || beatmap.meta == null || beatmap.meta.stems() == null || beatmapPath == null) return;
		Path parent = beatmapPath.getParent();
		if (parent == null) return;
		for (Map.Entry<String, String> entry : beatmap.meta.stems().entrySet()) {
			String relPath = entry.getValue();
			if (relPath == null || relPath.isBlank()) continue;
			Path stemPath = resolveCacheChild(parent, relPath);
			if (stemPath == null) continue;
			deleteIfExists(stemPath);
		}
	}

	private static boolean areDemucsStemsCacheCompatible(Beatmap beatmap, Path beatmapPath) {
		if (beatmap == null || beatmap.meta == null || beatmap.meta.stems() == null || beatmapPath == null) {
			return false;
		}
		Path parent = beatmapPath.getParent();
		if (parent == null) return false;

		for (Map.Entry<String, String> entry : beatmap.meta.stems().entrySet()) {
			String stemKey = entry.getKey();
			String relPath = entry.getValue();
			if (relPath == null || relPath.isBlank()) return false;
			Path stemPath = resolveCacheChild(parent, relPath);
			if (stemPath == null) return false;
			try {
				if (!Files.isRegularFile(stemPath) || Files.size(stemPath) <= 44) {
					LOGGER.info("BeatBlock AudioAnalysis: demucs cache stale, missing/short stem key={} path={}", stemKey, stemPath);
					return false;
				}
				AudioSystem.getAudioFileFormat(stemPath.toFile());
			} catch (UnsupportedAudioFileException | IOException ex) {
				LOGGER.info("BeatBlock AudioAnalysis: demucs cache stale, unreadable stem key={} path={} reason={}",
					stemKey, stemPath, ex.getMessage());
				return false;
			}
		}
		return true;
	}

	private static @Nullable Path resolveCacheChild(Path parent, String relativePath) {
		if (parent == null || relativePath == null || relativePath.isBlank()) return null;
		try {
			return AudioPathPolicy.resolveStem(relativePath, parent);
		} catch (IOException | RuntimeException ex) {
			LOGGER.debug("BeatBlock AudioAnalysis: refused unsafe/missing cache stem path={} reason={}",
				relativePath, ex.getMessage());
			return null;
		}
	}

	private static int deleteStemCacheForAudio(Path audioPath) {
		Path outputDir;
		try {
			outputDir = AnalyzerInstaller.getBeatmapOutputDir();
		} catch (Exception e) {
			LOGGER.warn("BeatBlock AudioAnalysis: cannot resolve beatmap output dir for stem cache clear reason={}", e.toString());
			return 0;
		}
		Path stemDir = outputDir.resolve("stems").resolve(stemCacheFingerprint(audioPath));
		if (!Files.exists(stemDir)) return 0;
		try (var walk = Files.walk(stemDir)) {
			return walk.sorted(java.util.Comparator.reverseOrder())
				.mapToInt(BeatmapAnalysisCache::deleteIfExists)
				.sum();
		} catch (IOException e) {
			LOGGER.warn("BeatBlock AudioAnalysis: failed to clear stem cache dir={} reason={}", stemDir, e.toString());
			return 0;
		}
	}

	private static String stemCacheFingerprint(Path audioPath) {
		return audioIdentityFingerprint(audioPath);
	}

	/**
	 * Cache identity: absolute path + size + mtimeMs, hashed with SHA-256 (truncated 16 hex).
	 * Same path overwritten with a different file must miss cache.
	 * <p>
	 * Path lowercasing uses {@link Locale#ROOT} (BB-302). Case-sensitive filesystems that
	 * distinguish path case remain a known limitation — fingerprints collide only when the
	 * OS path string lowercases to the same value.
	 */
	static String audioIdentityFingerprint(@Nullable Path audioPath) {
		String identity = audioIdentityMaterial(audioPath);
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(16);
			for (int i = 0; i < 8; i++) {
				sb.append(String.format(Locale.ROOT, "%02x", hash[i]));
			}
			return sb.toString();
		} catch (Exception e) {
			return Integer.toHexString(identity.hashCode());
		}
	}

	/** Visible for golden-vector tests: {@code pathLower|size|mtimeMs}. */
	static String audioIdentityMaterial(@Nullable Path audioPath) {
		if (audioPath == null) {
			return "audio|0|0";
		}
		Path abs = audioPath.toAbsolutePath().normalize();
		// Locale.ROOT: avoid Turkish/etc. locale breaking ASCII path case fold vs Python .lower().
		String path = abs.toString().toLowerCase(Locale.ROOT);
		long size = 0L;
		long mtime = 0L;
		try {
			if (Files.isRegularFile(abs)) {
				size = Files.size(abs);
				mtime = Files.getLastModifiedTime(abs).toMillis();
			}
		} catch (IOException ignored) {
			// Fall through with zeros — still path-keyed, just weaker.
		}
		return path + "|" + size + "|" + mtime;
	}

	private static String sanitizeBeatmapBaseName(String baseName) {
		if (baseName == null || baseName.isBlank()) return "audio";
		String sanitized = baseName.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_+", "_");
		if (sanitized.isBlank()) return "audio";
		return sanitized;
	}

	private static int deleteIfExists(Path p) {
		if (p == null) return 0;
		try {
			return Files.deleteIfExists(p) ? 1 : 0;
		} catch (IOException e) {
			LOGGER.warn("BeatBlock AudioAnalysis: failed to delete cache file={} reason={}", p.getFileName(), e.toString());
			return 0;
		}
	}
}
