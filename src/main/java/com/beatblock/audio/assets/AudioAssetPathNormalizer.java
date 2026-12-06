package com.beatblock.audio.assets;

import com.beatblock.audio.AudioPathPolicy;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Asset input adapter: strips quotes, resolves game-relative paths, checks extensions.
 * Local path / URI / UNC safety is delegated to {@link AudioPathPolicy}.
 */
final class AudioAssetPathNormalizer {

	private static final Logger LOGGER = LoggerFactory.getLogger(AudioAssetPathNormalizer.class);
	private static final String[] SUPPORTED_AUDIO_EXTENSIONS = {"mp3", "wav", "ogg", "flac"};

	private AudioAssetPathNormalizer() {}

	static String supportedExtensionsLabel() {
		return "MP3/WAV/OGG/FLAC";
	}

	static @Nullable Path normalizeAudioPath(@Nullable String raw) {
		return normalizeAudioPath(raw, () -> FabricLoader.getInstance().getGameDir());
	}

	static @Nullable Path normalizeAudioPath(@Nullable String raw, java.util.function.Supplier<Path> baseDirSupplier) {
		if (raw == null) return null;
		String v = raw.trim();
		if (v.isEmpty()) return null;

		if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
			v = v.substring(1, v.length() - 1).trim();
		}
		if (v.isEmpty()) return null;

		try {
			Path parsed = AudioPathPolicy.parseLocalPath(v);
			if (!parsed.isAbsolute()) {
				Path baseDir = baseDirSupplier.get();
				if (baseDir != null) {
					parsed = baseDir.resolve(parsed);
				}
			}
			return parsed.toAbsolutePath().normalize();
		} catch (AudioPathPolicy.PolicyException | RuntimeException e) {
			LOGGER.debug("BeatBlock AudioAssetManager: 路径解析失败: {}", e.getMessage());
			return null;
		}
	}

	static boolean isSupportedAudioFile(@Nullable Path path) {
		String ext = extensionOf(path);
		if (ext.isEmpty()) return false;
		for (String supported : SUPPORTED_AUDIO_EXTENSIONS) {
			if (supported.equals(ext)) return true;
		}
		return false;
	}

	static String extensionOf(@Nullable Path audioPath) {
		if (audioPath == null) return "";
		Path fileName = audioPath.getFileName();
		if (fileName == null) return "";
		String name = fileName.toString();
		int idx = name.lastIndexOf('.');
		if (idx < 0 || idx == name.length() - 1) return "";
		return name.substring(idx + 1).toLowerCase(Locale.ROOT);
	}
}
