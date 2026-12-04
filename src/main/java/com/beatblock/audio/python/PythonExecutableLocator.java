package com.beatblock.audio.python;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Locates candidate Python executables, normalizes configured paths, and reads bounded requirement files.
 */
final class PythonExecutableLocator {

	private static final Logger LOGGER = LoggerFactory.getLogger(PythonExecutableLocator.class);
	private static final int MAX_PYTHON_PATH_BYTES = 4 * 1024;
	private static final int MAX_REQUIREMENTS_BYTES = 1024 * 1024;
	private static final int MAX_REQUIREMENT_LINES = 4096;

	private PythonExecutableLocator() {}

	/** Reads optional user-configured {@code config/beatblock/python_path.txt}, or returns empty string. */
	static String readConfiguredPythonExe(Path configDir) {
		Path custom = configDir.resolve("python_path.txt");
		if (!Files.exists(custom)) {
			return "";
		}
		try {
			String txt = readBoundedText(custom, MAX_PYTHON_PATH_BYTES).trim();
			return normalizePythonCandidate(txt);
		} catch (IOException e) {
			LOGGER.debug("Unable to read python_path.txt from config", e);
			return "";
		}
	}

	/** Enumerates default system Python candidates (Windows LOCALAPPDATA installs + PATH fallbacks). */
	static List<String> defaultSystemCandidates(@Nullable String localAppData) {
		List<String> candidates = new ArrayList<>();
		if (localAppData != null && !localAppData.isBlank()) {
			candidates.add(localAppData + "\\Programs\\Python\\Python312\\python.exe");
			candidates.add(localAppData + "\\Programs\\Python\\Python311\\python.exe");
			candidates.add(localAppData + "\\Programs\\Python\\Python310\\python.exe");
			candidates.add(localAppData + "\\Python\\pythoncore-3.12-64\\python.exe");
			candidates.add(localAppData + "\\Python\\pythoncore-3.11-64\\python.exe");
			candidates.add(localAppData + "\\Python\\pythoncore-3.10-64\\python.exe");
		}
		candidates.add("python");
		candidates.add("python3");
		return candidates;
	}

	static boolean isBlockedAutoPython(@Nullable String resolvedPath) {
		if (resolvedPath == null || resolvedPath.isBlank()) return false;
		String s = resolvedPath.toLowerCase(Locale.ROOT);
		return s.contains("inkscape") && s.contains("python.exe");
	}

	static String normalizePythonCandidate(@Nullable String raw) {
		if (raw == null) return "";
		String s = raw.trim();
		if (s.isEmpty()) return "";

		if ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'"))) {
			s = s.substring(1, s.length() - 1).trim();
		}

		if (s.contains("%")) {
			s = expandWindowsEnv(s);
		}
		return s;
	}

	static String expandWindowsEnv(String text) {
		String out = text;
		int start = out.indexOf('%');
		while (start >= 0) {
			int end = out.indexOf('%', start + 1);
			if (end <= start + 1) break;
			String name = out.substring(start + 1, end);
			String value = System.getenv(name);
			if (value == null) value = "";
			out = out.substring(0, start) + value + out.substring(end + 1);
			start = out.indexOf('%', start + value.length());
		}
		return out;
	}

	static List<String> readRequirementPackages(Path requirementsPath) throws IOException {
		List<String> packages = new ArrayList<>();
		String text = readBoundedText(requirementsPath, MAX_REQUIREMENTS_BYTES);
		int lineCount = 0;
		Iterator<String> lines = text.lines().iterator();
		while (lines.hasNext()) {
			String line = lines.next();
			if (++lineCount > MAX_REQUIREMENT_LINES) {
				throw new IOException("requirements.txt 行数超过上限 " + MAX_REQUIREMENT_LINES);
			}
			String trimmed = line.trim();
			if (trimmed.isEmpty() || trimmed.startsWith("#")) {
				continue;
			}
			packages.add(trimmed);
		}
		return packages;
	}

	static String readBoundedText(Path path, int maxBytes) throws IOException {
		if (!Files.isRegularFile(path)) {
			throw new IOException("配置路径不是普通文件：" + path);
		}
		try (InputStream input = Files.newInputStream(path)) {
			byte[] bytes = input.readNBytes(maxBytes + 1);
			if (bytes.length > maxBytes) {
				throw new IOException("配置文件大小超过上限 " + maxBytes + " 字节：" + path);
			}
			return new String(bytes, StandardCharsets.UTF_8);
		}
	}
}
