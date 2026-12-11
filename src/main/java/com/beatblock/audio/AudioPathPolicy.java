package com.beatblock.audio;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Central policy for user-supplied and project-embedded audio paths.
 *
 * <p>Only local paths and local {@code file:} URIs are accepted. Embedded audio and
 * stems must remain inside their owning project/beatmap directory after both lexical
 * normalization and symbolic-link resolution. Explicit imports intentionally use
 * {@link #resolveImport(String)} and are not confined to a project root.</p>
 */
public final class AudioPathPolicy {

	public static final String PROJECT_AUDIO_ROOT_METADATA = "audioProjectRoot";
	public static final String EXPLICIT_AUDIO_IMPORT_METADATA = "audioPathExplicitImport";

	private static final Pattern SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:");
	private static final Pattern WINDOWS_DRIVE = Pattern.compile("^[A-Za-z]:[\\\\/].*");
	private static final Pattern WINDOWS_DRIVE_PREFIX = Pattern.compile("^[A-Za-z]:.*");

	private AudioPathPolicy() {}

	/** A path or URI is not safe to resolve or read. */
	public static final class PolicyException extends IOException {
		public PolicyException(String message) {
			super(message);
		}
	}

	/** Parse a local path or local file URI without touching the filesystem. */
	public static Path parseLocalPath(@Nullable String rawPath) throws PolicyException {
		if (rawPath == null || rawPath.isBlank()) {
			throw new PolicyException("音频路径为空");
		}
		String value = rawPath.trim();
		if (isUnc(value)) {
			throw new PolicyException("不支持 UNC/SMB 音频路径: " + value);
		}
		try {
			if (startsWithFileScheme(value)) {
				return parseFileUri(value);
			}
			if (SCHEME.matcher(value).find() && !WINDOWS_DRIVE.matcher(value).matches()) {
				throw new PolicyException("仅支持本地文件路径或 file: URI: " + value);
			}
			if (value.indexOf('\0') >= 0) {
				throw new PolicyException("音频路径包含非法字符");
			}
			return Path.of(value);
		} catch (InvalidPathException ex) {
			throw new PolicyException("非法音频路径: " + ex.getMessage());
		}
	}

	/** Resolve an explicit user import. Local files outside any project are allowed. */
	public static Path resolveImport(@Nullable String rawPath) throws IOException {
		Path parsed = parseLocalPath(rawPath);
		Path absolute = parsed.toAbsolutePath().normalize();
		if (isUnc(absolute.toString())) {
			throw new PolicyException("不支持 UNC/SMB 音频路径: " + absolute);
		}
		return requireRealRegularFile(absolute);
	}

	/**
	 * Resolve project-embedded audio against the actual owning {@code .osc} parent.
	 * Absolute paths are accepted only when they are already inside that root.
	 */
	public static Path resolveEmbedded(@Nullable String rawPath, @Nullable Path projectRoot) throws IOException {
		if (projectRoot == null) {
			throw new PolicyException("工程音频目录不可用");
		}
		Path parsed = parseLocalPath(rawPath);
		return resolveContained(parsed, projectRoot, false);
	}

	/** Resolve a stem against the actual owning {@code .beatmap} parent. */
	public static Path resolveStem(@Nullable String rawPath, @Nullable Path beatmapRoot) throws IOException {
		if (rawPath == null || rawPath.isBlank()) {
			throw new PolicyException("茎音频路径为空");
		}
		Path parsed;
		try {
			parsed = parseLocalPath(rawPath);
		} catch (PolicyException ex) {
			throw new PolicyException("非法茎音频路径: " + ex.getMessage());
		}
		if (parsed.isAbsolute() || WINDOWS_DRIVE.matcher(rawPath.trim()).matches()) {
			throw new PolicyException("茎音频路径必须是相对路径: " + rawPath);
		}
		return resolveContained(parsed, beatmapRoot, true);
	}

	/** Resolve a stem from an already parsed path, enforcing the same relative-only rule. */
	public static Path resolveStem(@Nullable Path rawPath, @Nullable Path beatmapRoot) throws IOException {
		if (rawPath == null) {
			throw new PolicyException("茎音频路径为空");
		}
		if (rawPath.isAbsolute() || WINDOWS_DRIVE_PREFIX.matcher(rawPath.toString()).matches()) {
			throw new PolicyException("茎音频路径必须是相对路径: " + rawPath);
		}
		return resolveContained(rawPath, beatmapRoot, true);
	}

	/**
	 * Lexical-only stem resolution for display. No filesystem probe is performed;
	 * callers must use {@link #resolveStem(String, Path)} before reading or probing.
	 */
	public static @Nullable Path resolveStemLexical(@Nullable String rawPath, @Nullable Path beatmapRoot) {
		if (rawPath == null || rawPath.isBlank() || beatmapRoot == null) return null;
		try {
			Path parsed = parseLocalPath(rawPath);
			if (parsed.isAbsolute() || WINDOWS_DRIVE.matcher(rawPath.trim()).matches()) return null;
			Path root = beatmapRoot.toAbsolutePath().normalize();
			Path candidate = root.resolve(parsed).normalize();
			return candidate.startsWith(root) ? candidate : null;
		} catch (RuntimeException | PolicyException ex) {
			return null;
		}
	}

	/** Lexical comparison used to avoid duplicate asynchronous load requests. */
	public static @Nullable Path resolveEmbeddedLexical(@Nullable String rawPath, @Nullable Path projectRoot) {
		if (projectRoot == null) return null;
		try {
			Path parsed = parseLocalPath(rawPath);
			Path root = projectRoot.toAbsolutePath().normalize();
			Path candidate = parsed.isAbsolute() ? parsed.normalize() : root.resolve(parsed).normalize();
			return candidate.startsWith(root) ? candidate : null;
		} catch (RuntimeException | PolicyException ex) {
			return null;
		}
	}

	/** Lexical comparison for explicit imports; no filesystem access. */
	public static @Nullable Path resolveImportLexical(@Nullable String rawPath) {
		try {
			return parseLocalPath(rawPath).toAbsolutePath().normalize();
		} catch (RuntimeException | PolicyException ex) {
			return null;
		}
	}

	/**
	 * True when both paths refer to the same existing file identity.
	 *
	 * <p>Path layers used by this policy:</p>
	 * <ul>
	 *   <li><b>lexical</b> — {@link #parseLocalPath(String)} / {@code resolve*Lexical}: no filesystem</li>
	 *   <li><b>normalized</b> — {@link Path#toAbsolutePath()}{@code +}{@link Path#normalize()}</li>
	 *   <li><b>real</b> — {@link Path#toRealPath()} after import/embedded/stem resolution</li>
	 *   <li><b>identity</b> — this method: {@link Files#isSameFile(Path, Path)}, with real-path fallback</li>
	 * </ul>
	 *
	 * <p>Do not use string or {@link Path#equals(Object)} equality for playback, cache, or asset
	 * lookup across these layers. Windows junctions and short-name forms can make distinct Path
	 * values point at one file.</p>
	 */
	public static boolean sameFile(@Nullable Path a, @Nullable Path b) {
		if (a == null || b == null) {
			return false;
		}
		try {
			if (Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b)) {
				return true;
			}
		} catch (IOException ignored) {
			// Fall through to real-path comparison.
		}
		try {
			return a.toRealPath().equals(b.toRealPath());
		} catch (IOException ex) {
			return false;
		}
	}

	private static Path resolveContained(Path parsed, @Nullable Path root, boolean stem) throws IOException {
		if (root == null) {
			throw new PolicyException("音频根目录不可用");
		}
		if (stem && (parsed.isAbsolute() || WINDOWS_DRIVE_PREFIX.matcher(parsed.toString()).matches())) {
			throw new PolicyException("茎音频路径必须是相对路径: " + parsed);
		}
		Path lexicalRoot = root.toAbsolutePath().normalize();
		if (isUnc(lexicalRoot.toString())) {
			throw new PolicyException("不支持 UNC/SMB 音频根目录: " + lexicalRoot);
		}
		Path lexicalCandidate = parsed.isAbsolute()
			? parsed.normalize()
			: lexicalRoot.resolve(parsed).normalize();
		// Lexical prefix can disagree with OS realpath (/var vs /private/var, Windows 8.3).
		// Absolute candidates that already exist defer to real-path containment below.
		if (!lexicalCandidate.startsWith(lexicalRoot)
			&& !(parsed.isAbsolute() && Files.exists(lexicalCandidate))) {
			throw new PolicyException("音频路径越出所属项目目录: " + lexicalCandidate);
		}
		if (isUnc(lexicalCandidate.toString())) {
			throw new PolicyException("不支持 UNC/SMB 音频路径: " + lexicalCandidate);
		}
		return requireRealContainedFile(lexicalCandidate, lexicalRoot);
	}

	private static Path requireRealContainedFile(Path lexicalCandidate, Path lexicalRoot) throws IOException {
		Path realRoot;
		Path realCandidate;
		try {
			realRoot = lexicalRoot.toRealPath();
			realCandidate = lexicalCandidate.toRealPath();
		} catch (IOException ex) {
			if (ex instanceof NoSuchFileException) {
				throw ex;
			}
			throw new IOException("无法解析音频路径 " + lexicalCandidate + ": " + ex.getMessage(), ex);
		}
		if (!Files.isDirectory(realRoot)) {
			throw new PolicyException("音频根目录不是目录: " + realRoot);
		}
		if (isUnc(realRoot.toString()) || isUnc(realCandidate.toString())) {
			throw new PolicyException("不支持解析到 UNC/SMB 的音频路径: " + realCandidate);
		}
		if (!realCandidate.startsWith(realRoot)) {
			throw new PolicyException("音频符号链接越出所属项目目录: " + realCandidate);
		}
		if (!Files.isRegularFile(realCandidate)) {
			throw new IOException("音频路径不是普通文件: " + realCandidate);
		}
		return realCandidate;
	}

	private static Path requireRealRegularFile(Path absolute) throws IOException {
		if (isUnc(absolute.toString())) {
			throw new PolicyException("不支持 UNC/SMB 音频路径: " + absolute);
		}
		Path real;
		try {
			real = absolute.toRealPath();
		} catch (IOException ex) {
			if (ex instanceof NoSuchFileException) throw ex;
			throw new IOException("无法解析音频路径 " + absolute + ": " + ex.getMessage(), ex);
		}
		if (!Files.isRegularFile(real)) {
			throw new IOException("音频路径不是普通文件: " + real);
		}
		if (isUnc(real.toString())) {
			throw new PolicyException("不支持解析到 UNC/SMB 的音频路径: " + real);
		}
		return real;
	}

	private static Path parseFileUri(String value) throws PolicyException {
		URI uri;
		try {
			uri = new URI(value);
		} catch (URISyntaxException ex) {
			throw new PolicyException("非法 file: URI: " + ex.getMessage());
		}
		if (uri.getAuthority() != null && !uri.getAuthority().isEmpty()) {
			throw new PolicyException("file: URI 不得包含 authority: " + value);
		}
		if (uri.getQuery() != null || uri.getFragment() != null) {
			throw new PolicyException("file: URI 不得包含 query 或 fragment: " + value);
		}
		if (uri.getPath() == null || uri.getPath().isBlank()) {
			throw new PolicyException("file: URI 必须包含绝对本地路径: " + value);
		}
		String path = uri.getPath();
		if (isUnc(path)) {
			throw new PolicyException("不支持 UNC/SMB 音频路径: " + value);
		}
		boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
		if (windows && path.matches("^/[A-Za-z]:/.*")) {
			path = path.substring(1);
		}
		try {
			Path localPath = Path.of(path);
			if (!localPath.isAbsolute()) {
				throw new PolicyException("file: URI 必须包含绝对本地路径: " + value);
			}
			return localPath;
		} catch (InvalidPathException ex) {
			throw new PolicyException("file: URI 转换失败: " + ex.getMessage());
		}
	}

	private static boolean startsWithFileScheme(String value) {
		int colon = value.indexOf(':');
		return colon > 0 && value.substring(0, colon).equalsIgnoreCase("file");
	}

	private static boolean isUnc(String value) {
		String normalized = value.replace('\\', '/');
		return normalized.startsWith("//") || normalized.startsWith("\\\\");
	}
}
