package com.beatblock.audio.python;

import com.beatblock.audio.AnalysisCancelControl;
import com.beatblock.audio.AnalysisProgressCallback;
import com.beatblock.audio.AnalyzerInstaller;
import com.beatblock.audio.ffmpeg.FfmpegService;
import com.beatblock.audio.process.ProcessIo;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Python / ffmpeg 环境探测、运行时健康检查、依赖安装与错误归类。
 */
public final class PythonEnvironmentDiagnostics {

	private static final Logger LOGGER = LoggerFactory.getLogger(PythonEnvironmentDiagnostics.class);
	private static final long PROBE_CACHE_TTL_MS = 5 * 60 * 1000L;
	private static final long PROBE_TIMEOUT_MS = 3000L;
	private static final int MAX_PYTHON_PATH_BYTES = 4 * 1024;
	private static final int MAX_REQUIREMENTS_BYTES = 1024 * 1024;
	private static final int MAX_REQUIREMENT_LINES = 4096;

	private final Map<String, PythonProbeInfo> probeCache = new ConcurrentHashMap<>();
	private final Map<String, TimedBoolean> basicDepsCache = new ConcurrentHashMap<>();
	private final Map<String, TimedBoolean> demucsDepsCache = new ConcurrentHashMap<>();

	private @Nullable String cachedResolvedExe;
	private @Nullable Path cachedResolvedConfigDir;
	private long cachedResolvedAtMs;

	private record TimedBoolean(boolean value, long checkedAtMs) {}

	public record HealthItem(String state, String detail) {}

	public record RuntimeHealthSnapshot(
		HealthItem python,
		HealthItem pip,
		HealthItem librosa,
		HealthItem demucs,
		HealthItem torch,
		HealthItem ffmpeg
	) {
		public static RuntimeHealthSnapshot empty() {
			HealthItem unknown = new HealthItem("unknown", "检查中");
			return new RuntimeHealthSnapshot(unknown, unknown, unknown, unknown, unknown, unknown);
		}
	}

	public PythonProbeInfo getProbeInfo(String pythonExe) {
		return getProbeInfo(pythonExe, null);
	}

	public PythonProbeInfo getProbeInfo(String pythonExe, ProcessIo.@Nullable Deadline deadline) {
		return getProbeInfo(pythonExe, deadline, null);
	}

	PythonProbeInfo getProbeInfo(String pythonExe, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		String normalizedExe = normalizePythonCandidate(pythonExe);
		if (normalizedExe.isEmpty()) {
			return PythonProbeInfo.failed("Python 路径为空");
		}
		if (control != null && control.isCancelled()) {
			return PythonProbeInfo.failed("探测已取消");
		}
		if (deadlineExpired(deadline)) {
			return PythonProbeInfo.failed("探测超时");
		}

		long now = System.currentTimeMillis();
		PythonProbeInfo cached = probeCache.get(normalizedExe);
		if (cached != null && (now - cached.checkedAtMs()) <= PROBE_CACHE_TTL_MS) {
			return cached;
		}

		PythonProbeInfo fresh = probePythonInfoOnce(normalizedExe, deadline, control);
		if (control != null && control.isCancelled()) {
			return PythonProbeInfo.failed("探测已取消");
		}
		probeCache.put(normalizedExe, fresh);
		return fresh;
	}

	public boolean isUsablePythonForAnalyzer(String pythonExe) {
		return isUsablePythonForAnalyzer(pythonExe, null);
	}

	public boolean isUsablePythonForAnalyzer(String pythonExe, ProcessIo.@Nullable Deadline deadline) {
		return isUsablePythonForAnalyzer(pythonExe, deadline, null);
	}

	boolean isUsablePythonForAnalyzer(String pythonExe, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		PythonProbeInfo info = getProbeInfo(pythonExe, deadline, control);
		if (!info.probeOk()) return false;
		if (isBlockedAutoPython(info.executablePath())) return false;
		if (!info.isSupportedVersion()) return false;
		return info.hasPip();
	}

	public String resolvePythonExe(Path configDir) {
		return resolvePythonExe(configDir, null);
	}

	public String resolvePythonExe(Path configDir, ProcessIo.@Nullable Deadline deadline) {
		return resolvePythonExe(configDir, deadline, null);
	}

	String resolvePythonExe(Path configDir, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		if (configDir == null || deadlineExpired(deadline)
			|| (control != null && control.isCancelled())) {
			return null;
		}
		long now = System.currentTimeMillis();
		Path normalizedConfigDir = configDir.toAbsolutePath().normalize();
		if (cachedResolvedConfigDir != null
			&& cachedResolvedConfigDir.equals(normalizedConfigDir)
			&& (now - cachedResolvedAtMs) <= PROBE_CACHE_TTL_MS) {
			return cachedResolvedExe;
		}

		String resolved = resolvePythonExeUncached(normalizedConfigDir, deadline, control);
		if (control != null && control.isCancelled()) {
			return null;
		}
		cachedResolvedExe = resolved;
		cachedResolvedConfigDir = normalizedConfigDir;
		cachedResolvedAtMs = now;
		return resolved;
	}

	private String resolvePythonExeUncached(Path configDir, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		if (deadlineExpired(deadline) || (control != null && control.isCancelled())) return null;
		String base = resolveBasePythonExe(configDir, deadline, control);
		if (control != null && control.isCancelled()) return null;
		Path venvPath = PythonVirtualEnvironment.venvPythonExecutable(configDir);
		String venv = venvPath != null ? venvPath.toAbsolutePath().toString() : null;

		// Prefer whichever interpreter already has analysis dependencies (system or venv).
		if (venv != null && hasBasicAnalysisDeps(venv, deadline, control)) {
			return venv;
		}
		if (control != null && control.isCancelled()) return null;
		if (base != null && hasBasicAnalysisDeps(base, deadline, control)) {
			return base;
		}
		if (control != null && control.isCancelled()) return null;
		if (venv != null && isUsablePythonForAnalyzer(venv, deadline, control)) {
			return venv;
		}
		return base;
	}

	public boolean hasBasicAnalysisDeps(String pythonExe) {
		return hasBasicAnalysisDeps(pythonExe, null);
	}

	public boolean hasBasicAnalysisDeps(String pythonExe, ProcessIo.@Nullable Deadline deadline) {
		return hasBasicAnalysisDeps(pythonExe, deadline, null);
	}

	boolean hasBasicAnalysisDeps(String pythonExe, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		return cachedImportCheck(
			basicDepsCache,
			pythonExe,
			"import numpy, librosa, soundfile, scipy",
			deadline,
			control
		);
	}

	public boolean hasDemucsDeps(String pythonExe) {
		return hasDemucsDeps(pythonExe, null);
	}

	public boolean hasDemucsDeps(String pythonExe, ProcessIo.@Nullable Deadline deadline) {
		return cachedImportCheck(
			demucsDepsCache,
			pythonExe,
			"import demucs.api, torch",
			deadline
		);
	}

	/** 解析系统 Python（不含 venv），用于首次创建虚拟环境。 */
	public String resolveBasePythonExe(Path configDir) {
		return resolveBasePythonExe(configDir, null);
	}

	public String resolveBasePythonExe(Path configDir, ProcessIo.@Nullable Deadline deadline) {
		return resolveBasePythonExe(configDir, deadline, null);
	}

	String resolveBasePythonExe(Path configDir, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		if (deadlineExpired(deadline) || (control != null && control.isCancelled())) return null;
		Path custom = configDir.resolve("python_path.txt");
		if (Files.exists(custom)) {
			try {
				String txt = readBoundedText(custom, MAX_PYTHON_PATH_BYTES).trim();
				String customExe = normalizePythonCandidate(txt);
				if (!customExe.isEmpty() && isUsablePythonForAnalyzer(customExe, deadline, control)) {
					return customExe;
				}
			} catch (IOException e) {
				LOGGER.debug("Unable to read python_path.txt from config", e);
			}
		}

		List<String> candidates = new ArrayList<>();
		String localAppData = System.getenv("LOCALAPPDATA");
		if (localAppData != null && !localAppData.isBlank()) {
			candidates.add(localAppData + "\\Programs\\Python\\Python312\\python.exe");
			candidates.add(localAppData + "\\Programs\\Python\\Python311\\python.exe");
			candidates.add(localAppData + "\\Programs\\Python\\Python310\\python.exe");
			candidates.add(localAppData + "\\Python\\pythoncore-3.12-64\\python.exe");
			candidates.add(localAppData + "\\Python\\pythoncore-3.11-64\\python.exe");
			candidates.add(localAppData + "\\Python\\pythoncore-3.10-64\\python.exe");
		}
		candidates.addAll(List.of("python", "python3"));

		for (String cand : candidates) {
			if (deadlineExpired(deadline) || (control != null && control.isCancelled())) return null;
			String exe = normalizePythonCandidate(cand);
			if (exe.isEmpty()) continue;
			if (!isUsablePythonForAnalyzer(exe, deadline, control)) continue;
			return exe;
		}

		return null;
	}

	public String probeRuntimeSummary(Path configDir) {
		if (configDir == null) return "Python: 未检测到配置目录";

		String exe = resolvePythonExe(configDir);
		if (exe == null) {
			return "Python: 未找到（请配置 config/beatblock/python_path.txt）";
		}

		PythonProbeInfo info = getProbeInfo(exe);
		String version = info.versionString();
		if (version.isBlank()) version = "unknown";
		String path = (info.executablePath() != null && !info.executablePath().isBlank())
			? info.executablePath()
			: exe;
		return "Python: " + version + " · " + path;
	}

	public RuntimeHealthSnapshot probeRuntimeHealth(Path configDir) {
		String pythonExe = configDir != null ? resolvePythonExe(configDir) : null;
		HealthItem ffmpeg = probeFfmpegHealth();
		if (pythonExe == null || pythonExe.isBlank()) {
			HealthItem missing = new HealthItem("missing", "未找到");
			return new RuntimeHealthSnapshot(
				new HealthItem("missing", "未配置"),
				missing,
				new HealthItem("unknown", "未知"),
				new HealthItem("unknown", "未知"),
				new HealthItem("unknown", "未知"),
				ffmpeg
			);
		}

		PythonProbeInfo info = getProbeInfo(pythonExe);
		HealthItem python = !info.probeOk()
			? new HealthItem("error", detailOrDefault(info.detail(), "探测失败"))
			: !info.isSupportedVersion()
				? new HealthItem("warn", "版本 " + info.versionString())
				: new HealthItem("ok", info.versionString());
		HealthItem pip = !info.probeOk()
			? new HealthItem("unknown", "未知")
			: info.hasPip()
				? new HealthItem("ok", "可用")
				: new HealthItem("missing", "缺少");

		String script = String.join("\n",
			"import importlib.util",
			"mods = ['librosa','soundfile','demucs','torch']",
			"print('|'.join('1' if importlib.util.find_spec(m) else '0' for m in mods))"
		);
		Process p = null;
		try {
			p = new ProcessBuilder(pythonExe, "-c", script)
				.redirectErrorStream(true)
				.start();
			String out = ProcessIo.readProcessOutput(p, PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS, null).trim();
			int exitCode = ProcessIo.waitProcess(p, PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS, null);
			if (exitCode == -1) {
				ProcessIo.abortProcess(p);
				HealthItem unknown = new HealthItem("unknown", "探测超时");
				return new RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
			}
			if (exitCode != 0) {
				HealthItem unknown = new HealthItem("unknown", ProcessIo.sanitizeProcessOutput(out));
				return new RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
			}
			String[] parts = out.split("\\|");
			return new RuntimeHealthSnapshot(
				python,
				pip,
				moduleHealth(parts, 0, "librosa"),
				moduleHealth(parts, 2, "demucs"),
				moduleHealth(parts, 3, "torch"),
				ffmpeg
			);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			HealthItem unknown = new HealthItem("unknown", "探测已中断");
			return new RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
		} catch (IOException | RuntimeException e) {
			HealthItem unknown = new HealthItem("unknown", e.getClass().getSimpleName());
			return new RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
		} finally {
			if (p != null) ProcessIo.abortProcess(p);
		}
	}

	public String ensurePythonDependencies(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		boolean analysisUseDemucs
	) {
		return ensurePythonDependencies(
			pythonExe, requirementsPath, control, onProgress, analysisUseDemucs,
			ProcessIo.Deadline.after(30, TimeUnit.MINUTES));
	}

	public String ensurePythonDependencies(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		boolean analysisUseDemucs,
		ProcessIo.@Nullable Deadline deadline
	) {
		ProcessIo.Deadline effectiveDeadline = deadline != null
			? deadline : ProcessIo.Deadline.after(30, TimeUnit.MINUTES);
		try {
			if (control.isCancelled()) return "分析被取消";
			if (deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";

			DependencyProcessResult check = runDependencyProcess(
				new ProcessBuilder(
					pythonExe,
					"-c",
					"import numpy, librosa, soundfile, scipy"
				).redirectErrorStream(true), control, effectiveDeadline);
			if (control.isCancelled()) return "分析被取消";
			if (deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";
			int checkCode = check.exitCode();
			if (checkCode != 0) {
				if (!Files.isRegularFile(requirementsPath)) {
					return "Python 依赖缺失，且找不到 requirements.txt：" + requirementsPath;
				}

				String installError = pipInstallRequirements(
					pythonExe, requirementsPath, control, effectiveDeadline);
				if (control.isCancelled()) return "分析被取消";
				if (deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";
				if (installError != null) {
					String detail = installError;
					String hint = explainPythonError(detail);
					String resolvedExe = getProbeInfo(pythonExe, effectiveDeadline).executablePath();
					String cmdExe = resolvedExe != null && !resolvedExe.isBlank() ? resolvedExe : pythonExe;
					return "Python 依赖安装失败，请手动执行：\n"
						+ "\"" + cmdExe + "\" -m pip install --no-cache-dir -r \""
						+ requirementsPath.toAbsolutePath() + "\"\n"
						+ (hint.isEmpty() ? "" : ("\n" + hint + "\n"))
						+ detail;
				}
			}

			if (analysisUseDemucs) {
				onProgress.onProgress("DEMUCS_DEP_CHECK", 0);
				DependencyProcessResult demucsCheck = runDependencyProcess(
					new ProcessBuilder(
						pythonExe,
						"-c",
						"import demucs.api, torch"
					).redirectErrorStream(true), control, effectiveDeadline);
				if (control.isCancelled()) return "分析被取消";
				if (deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";

				if (demucsCheck.exitCode() != 0) {
					onProgress.onProgress("DEMUCS_DEP_INSTALL", 0);
					Path demucsRequirementsPath = requirementsPath.getParent().resolve("requirements-demucs.txt");
					List<String> demucsInstallCmd = new ArrayList<>();
					demucsInstallCmd.add(pythonExe);
					demucsInstallCmd.add("-m");
					demucsInstallCmd.add("pip");
					demucsInstallCmd.add("install");
					demucsInstallCmd.add("--no-cache-dir");
					if (Files.isRegularFile(demucsRequirementsPath)) {
						demucsInstallCmd.add("-r");
						demucsInstallCmd.add(demucsRequirementsPath.toAbsolutePath().toString());
					} else {
						demucsInstallCmd.add("demucs==4.1.0");
						demucsInstallCmd.add("torch==2.14.0");
						demucsInstallCmd.add("huggingface-hub==2.5.0");
						demucsInstallCmd.add("safetensors==0.8.0");
					}
					DependencyProcessResult demucsInstall = runDependencyProcess(
						new ProcessBuilder(demucsInstallCmd).redirectErrorStream(true),
						control, effectiveDeadline);
					if (control.isCancelled()) return "分析被取消";
					if (deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";

					if (demucsInstall.exitCode() != 0) {
						String detail = ProcessIo.sanitizeProcessOutput(demucsInstall.output());
						if (detail.isEmpty()) detail = ProcessIo.sanitizeProcessOutput(demucsCheck.output());
						onProgress.onProgress(demucsInstallFailureStep(detail), 100);
						onProgress.onProgress("DEMUCS_DEP_INSTALL_FAILED", 100);
						String hint = explainPythonError(detail);
						String resolvedExe = getProbeInfo(pythonExe, effectiveDeadline).executablePath();
						String cmdExe = resolvedExe != null && !resolvedExe.isBlank() ? resolvedExe : pythonExe;
						String demucsInstallHint = Files.isRegularFile(demucsRequirementsPath)
							? "\"" + cmdExe + "\" -m pip install -r \"" + demucsRequirementsPath.toAbsolutePath() + "\""
							: "\"" + cmdExe + "\" -m pip install demucs==4.1.0 torch==2.14.0 huggingface-hub==2.5.0 safetensors==0.8.0";
						return "Demucs 依赖安装失败，请手动执行：\n"
							+ demucsInstallHint + "\n"
							+ (hint.isEmpty() ? "" : ("\n" + hint + "\n"))
							+ detail;
					}
					onProgress.onProgress("DEMUCS_DEP_INSTALL", 100);
					onProgress.onProgress("DEMUCS_DEP_INSTALL_SUCCESS", 100);
				} else {
					onProgress.onProgress("DEMUCS_DEP_CHECK", 100);
					onProgress.onProgress("DEMUCS_DEP_INSTALL_SUCCESS", 100);
				}
			}

			return null;
		} catch (IOException e) {
			if (control.isCancelled()) return "分析被取消";
			if (deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";
			return "检查 Python 依赖失败：" + e.getMessage();
		}
	}

	public static String explainPythonError(String detail) {
		if (detail == null || detail.isBlank()) return "";
		String s = detail.toLowerCase();

		if ((s.contains("no module named demucs") || s.contains("no module named torch")
			|| s.contains("modulenotfounderror: demucs") || s.contains("modulenotfounderror: torch"))) {
			return "检测到 Demucs 依赖缺失。请执行 pip install -r requirements-demucs.txt，建议使用 Python 3.10~3.12。";
		}

		if (s.contains("no module named") || s.contains("modulenotfounderror")) {
			return "检测到 Python 依赖缺失。请确认当前 Python 环境已安装 librosa/numpy/soundfile/scipy。";
		}
		if (s.contains("dll load failed") || s.contains("winerror 126") || s.contains("winerror 193")) {
			return "检测到 Python 二进制依赖加载失败。请检查 Python 位数与系统匹配，并安装 Microsoft Visual C++ Redistributable。";
		}
		if (s.contains("permission denied") || s.contains("access is denied") || s.contains("errno 13")) {
			return "检测到权限不足。请用有权限的目录运行，或检查防病毒软件是否拦截 Python/pip 写入。";
		}
		if (s.contains("winerror 32")
			|| s.contains("being used by another process")
			|| s.contains("另一个程序正在使用此文件")) {
			return "检测到文件被占用（WinError 32）。请关闭其他 Python/IDE 进程与杀毒实时扫描，"
				+ "或删除 config/beatblock/analyzer/.venv 后重试；若已在系统 Python 安装依赖，重启游戏后会自动识别。";
		}
		if (s.contains("could not find a version that satisfies") || s.contains("no matching distribution found")) {
			return "pip 未找到可安装版本。请检查 Python 版本是否过旧，或切换可用的 pip 镜像源。";
		}
		if (s.contains("ssl") || s.contains("certificate verify failed")) {
			return "检测到网络证书/SSL 问题。请检查网络代理与证书环境，必要时更换 pip 源。";
		}
		if (s.contains("pip is not recognized") || s.contains("no module named pip")) {
			if (s.contains("inkscape") && s.contains("python.exe")) {
				return "当前自动选择到了 Inkscape 自带 Python（不含 pip），不能用于音频分析。"
					+ "请在 config/beatblock/python_path.txt 指定 Python 3.10~3.12 的 python.exe。";
			}
			return "当前 Python 没有可用 pip。请先执行 python -m ensurepip --upgrade。";
		}
		if (s.contains("ffmpeg") && (s.contains("not found") || s.contains("no such file"))) {
			return "检测到 ffmpeg 不可用。请将 ffmpeg.exe 放在 Minecraft 目录，或在 config/beatblock/ffmpeg_path.txt 指定路径。";
		}
		return "";
	}

	public static boolean looksLikeDemucsMissing(String detail) {
		if (detail == null || detail.isBlank()) return false;
		String s = detail.toLowerCase();
		return s.contains("demucs") || s.contains("torch") || s.contains("demucs.api");
	}

	public static String demucsInstallFailureStep(String detail) {
		if (detail == null || detail.isBlank()) return "DEMUCS_DEP_INSTALL_FAILED_UNKNOWN";
		String s = detail.toLowerCase();
		if (s.contains("permission denied") || s.contains("access is denied") || s.contains("errno 13")) {
			return "DEMUCS_DEP_INSTALL_FAILED_PERMISSION";
		}
		if (s.contains("ssl") || s.contains("certificate verify failed")
			|| s.contains("timed out") || s.contains("connection") || s.contains("proxy")) {
			return "DEMUCS_DEP_INSTALL_FAILED_NETWORK";
		}
		if (s.contains("could not find a version that satisfies") || s.contains("no matching distribution found")) {
			return "DEMUCS_DEP_INSTALL_FAILED_VERSION";
		}
		if (s.contains("pip is not recognized") || s.contains("no module named pip")) {
			return "DEMUCS_DEP_INSTALL_FAILED_PIP";
		}
		if (s.contains("dll load failed") || s.contains("winerror 126") || s.contains("winerror 193")) {
			return "DEMUCS_DEP_INSTALL_FAILED_DLL";
		}
		return "DEMUCS_DEP_INSTALL_FAILED_UNKNOWN";
	}

	public Path configDirOrNull() {
		Path scriptPath = AnalyzerInstaller.getScriptPath();
		return scriptPath != null ? scriptPath.getParent().getParent() : null;
	}

	/**
	 * 首次环境设置：创建 venv 并安装分析依赖。
	 *
	 * @return 成功返回 null，失败返回错误信息
	 */
	public String setupAnalyzerEnvironment(
		Path beatblockConfigDir,
		boolean installDemucs,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress
	) {
		return setupAnalyzerEnvironment(
			beatblockConfigDir, installDemucs, control, onProgress,
			ProcessIo.Deadline.after(30, TimeUnit.MINUTES));
	}

	public String setupAnalyzerEnvironment(
		Path beatblockConfigDir,
		boolean installDemucs,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		ProcessIo.@Nullable Deadline deadline
	) {
		ProcessIo.Deadline effectiveDeadline = deadline != null
			? deadline : ProcessIo.Deadline.after(30, TimeUnit.MINUTES);
		if (beatblockConfigDir == null) {
			return "无法定位 config/beatblock 目录";
		}
		try {
			if (control.isCancelled()) return "安装被取消";
			if (deadlineExpired(effectiveDeadline)) return "环境设置超时";
			onProgress.onProgress("ENV_VENV", 0);
			String basePython = resolveBasePythonExe(beatblockConfigDir, effectiveDeadline);
			if (basePython == null) {
				if (deadlineExpired(effectiveDeadline)) return "环境设置超时";
				return """
					找不到 Python 3.10–3.12。
					请从 python.org 安装 Python，或在 config/beatblock/python_path.txt 中指定 python.exe 完整路径。""";
			}

			// System Python already has deps: use it directly (manual pip install case).
			if (hasBasicAnalysisDeps(basePython, effectiveDeadline)
				&& (!installDemucs || hasDemucsDeps(basePython, effectiveDeadline))) {
				onProgress.onProgress("ENV_VENV", 100);
				onProgress.onProgress("DEPENDENCY_INSTALL", 100);
				clearProbeCache();
				return null;
			}
			if (hasBasicAnalysisDeps(basePython, effectiveDeadline)) {
				onProgress.onProgress("ENV_VENV", 100);
				Path requirementsPath = beatblockConfigDir.resolve("analyzer").resolve("requirements.txt");
				onProgress.onProgress("DEPENDENCY_INSTALL", 100);
				String demucsOnly = ensurePythonDependencies(
					basePython, requirementsPath, control, onProgress, true, effectiveDeadline);
				clearProbeCache();
				return demucsOnly;
			}

			String pythonExe;
			if (PythonVirtualEnvironment.isReady(beatblockConfigDir, this)
				&& hasBasicAnalysisDeps(PythonVirtualEnvironment.venvPythonExecutable(beatblockConfigDir).toString(), effectiveDeadline)) {
				pythonExe = PythonVirtualEnvironment.venvPythonExecutable(beatblockConfigDir)
					.toAbsolutePath().toString();
			} else {
				pythonExe = PythonVirtualEnvironment.ensureCreated(beatblockConfigDir, basePython);
				clearProbeCache();
			}
			onProgress.onProgress("ENV_VENV", 100);

			Path requirementsPath = beatblockConfigDir.resolve("analyzer").resolve("requirements.txt");
			onProgress.onProgress("DEPENDENCY_INSTALL", 0);
			String dependencyError = ensurePythonDependencies(
				pythonExe, requirementsPath, control, onProgress, installDemucs, effectiveDeadline);
			if (dependencyError != null && !deadlineExpired(effectiveDeadline) && !control.isCancelled()
				&& hasBasicAnalysisDeps(basePython, effectiveDeadline)) {
				LOGGER.warn("BeatBlock: venv pip install failed, falling back to system Python with existing deps");
				clearProbeCache();
				return null;
			}
			if (dependencyError != null) {
				return dependencyError;
			}
			onProgress.onProgress("DEPENDENCY_INSTALL", 100);
			clearProbeCache();
			return null;
		} catch (IOException e) {
			if (control.isCancelled()) return "安装被取消";
			if (deadlineExpired(effectiveDeadline)) return "环境设置超时";
			return "环境设置失败：" + e.getMessage();
		}
	}

	public Path beatblockConfigDirOrNull() {
		return configDirOrNull();
	}

	public void clearProbeCache() {
		probeCache.clear();
		basicDepsCache.clear();
		demucsDepsCache.clear();
		cachedResolvedExe = null;
		cachedResolvedConfigDir = null;
		cachedResolvedAtMs = 0;
	}

	private boolean cachedImportCheck(Map<String, TimedBoolean> cache, String pythonExe, String importScript,
		ProcessIo.@Nullable Deadline deadline) {
		return cachedImportCheck(cache, pythonExe, importScript, deadline, null);
	}

	private boolean cachedImportCheck(Map<String, TimedBoolean> cache, String pythonExe, String importScript,
		ProcessIo.@Nullable Deadline deadline, @Nullable AnalysisCancelControl control) {
		String normalizedExe = normalizePythonCandidate(pythonExe);
		if (normalizedExe.isEmpty() || deadlineExpired(deadline)
			|| (control != null && control.isCancelled())) {
			return false;
		}
		long now = System.currentTimeMillis();
		TimedBoolean cached = cache.get(normalizedExe);
		if (cached != null && (now - cached.checkedAtMs()) <= PROBE_CACHE_TTL_MS) {
			return cached.value();
		}
		boolean value = runPythonImportCheck(normalizedExe, importScript, deadline, control);
		if (control != null && control.isCancelled()) {
			return false;
		}
		cache.put(normalizedExe, new TimedBoolean(value, now));
		return value;
	}

	private HealthItem moduleHealth(String[] parts, int index, String label) {
		boolean ok = parts != null && index >= 0 && index < parts.length && "1".equals(parts[index].trim());
		return ok ? new HealthItem("ok", "已安装") : new HealthItem("missing", "缺少 " + label);
	}

	private HealthItem probeFfmpegHealth() {
		String executable = FfmpegService.resolveExecutable();
		if (executable == null || executable.isBlank()) {
			return new HealthItem("missing", "未找到");
		}
		return new HealthItem("ok", executable);
	}

	private static String detailOrDefault(String detail, String fallback) {
		return detail == null || detail.isBlank() ? fallback : detail;
	}

	private boolean runPythonImportCheck(String pythonExe, String importScript,
		ProcessIo.@Nullable Deadline deadline, @Nullable AnalysisCancelControl control) {
		if (pythonExe == null || pythonExe.isBlank()
			|| !isUsablePythonForAnalyzer(pythonExe, deadline, control)) {
			return false;
		}
		if (deadlineExpired(deadline) || (control != null && control.isCancelled())) return false;
		Process p = null;
		try {
			p = new ProcessBuilder(pythonExe, "-c", importScript)
				.redirectErrorStream(true)
				.start();
			if (control != null) control.attachProcess(p);
			ProcessIo.Deadline effective = deadline != null
				? deadline : ProcessIo.Deadline.after(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
			ProcessIo.readProcessOutput(p, effective, control);
			return ProcessIo.waitProcessCancellable(p, effective, control) == 0;
		} catch (IOException | RuntimeException e) {
			return false;
		} finally {
			if (p != null) {
				if (control != null) control.clearProcess(p);
				ProcessIo.abortProcess(p);
			}
		}
	}

	private @Nullable String pipInstallRequirements(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		ProcessIo.@Nullable Deadline deadline
	) throws IOException {
		List<String> cmd = List.of(
			pythonExe,
			"-m",
			"pip",
			"install",
			"--no-cache-dir",
			"-r",
			requirementsPath.toAbsolutePath().toString()
		);
		String output = runPipCommand(cmd, control, deadline);
		if (output == null) {
			return null;
		}
		if (looksLikeFileLockError(output)) {
			for (String pkg : readRequirementPackages(requirementsPath)) {
				if (control.isCancelled()) return "分析被取消";
				if (deadlineExpired(deadline)) return "安装超时";
				String lineError = runPipCommand(List.of(
					pythonExe, "-m", "pip", "install", "--no-cache-dir", pkg
				), control, deadline);
				if (lineError != null) {
					return lineError;
				}
			}
			return null;
		}
		return output;
	}

	private @Nullable String runPipCommand(List<String> cmd, AnalysisCancelControl control,
		ProcessIo.@Nullable Deadline deadline) throws IOException {
		DependencyProcessResult result = runDependencyProcess(
			new ProcessBuilder(cmd).redirectErrorStream(true), control, deadline);
		if (control.isCancelled()) return "分析被取消";
		if (deadlineExpired(deadline)) return "安装超时";
		if (result.exitCode() == 0) {
			return null;
		}
		return ProcessIo.sanitizeProcessOutput(result.output());
	}

	private record DependencyProcessResult(int exitCode, String output) {}

	private DependencyProcessResult runDependencyProcess(ProcessBuilder builder, AnalysisCancelControl control,
		ProcessIo.@Nullable Deadline deadline) throws IOException {
		ProcessIo.Deadline effective = deadline != null
			? deadline : ProcessIo.Deadline.after(5, TimeUnit.MINUTES);
		Process process = builder.start();
		control.attachProcess(process);
		try {
			String output = ProcessIo.readProcessOutput(process, effective, control);
			int exitCode = ProcessIo.waitProcessCancellable(process, effective, control);
			return new DependencyProcessResult(exitCode, output);
		} finally {
			control.clearProcess(process);
			ProcessIo.abortProcess(process);
		}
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

	private static String readBoundedText(Path path, int maxBytes) throws IOException {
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

	private static boolean looksLikeFileLockError(String detail) {
		if (detail == null || detail.isBlank()) {
			return false;
		}
		String s = detail.toLowerCase();
		return s.contains("winerror 32")
			|| s.contains("being used by another process")
			|| s.contains("另一个程序正在使用此文件");
	}

	private PythonProbeInfo probePythonInfoOnce(String pythonExe, ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control) {
		if (deadlineExpired(deadline)) return PythonProbeInfo.failed("探测超时");
		if (control != null && control.isCancelled()) return PythonProbeInfo.failed("探测已取消");
		Process p = null;
		try {
			String probeScript = String.join("\n",
				"import sys",
				"try:",
				"    import pip",
				"    has_pip = 1",
				"except Exception:",
				"    has_pip = 0",
				"print(f'{sys.version_info.major}|{sys.version_info.minor}|{sys.version_info.micro}|{has_pip}|{sys.executable}')"
			);

			p = new ProcessBuilder(pythonExe, "-c", probeScript)
				.redirectErrorStream(true)
				.start();
			if (control != null) control.attachProcess(p);
			ProcessIo.Deadline effective = deadline != null
				? deadline : ProcessIo.Deadline.after(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);

			String out = ProcessIo.readProcessOutput(p, effective, control).trim();
			int exitCode = ProcessIo.waitProcessCancellable(p, effective, control);
			if (control != null && control.isCancelled()) return PythonProbeInfo.failed("探测已取消");
			if (exitCode == -1) return PythonProbeInfo.failed("探测超时");
			if (exitCode != 0) {
				String detail = ProcessIo.sanitizeProcessOutput(out);
				if (detail.isBlank()) detail = "退出码=" + exitCode;
				return PythonProbeInfo.failed(detail);
			}

			String[] parts = out.split("\\|", 5);
			if (parts.length < 5) {
				return PythonProbeInfo.failed("探测输出格式异常: " + ProcessIo.sanitizeProcessOutput(out));
			}

			int major = Integer.parseInt(parts[0].trim());
			int minor = Integer.parseInt(parts[1].trim());
			int micro = Integer.parseInt(parts[2].trim());
			boolean hasPip = "1".equals(parts[3].trim());
			String executable = parts[4].trim();
			return PythonProbeInfo.ok(major, minor, micro, hasPip, executable);
		} catch (IOException | RuntimeException e) {
			return PythonProbeInfo.failed(e.getClass().getSimpleName() + ": " + e.getMessage());
		} finally {
			if (p != null) {
				if (control != null) control.clearProcess(p);
				ProcessIo.abortProcess(p);
			}
		}
	}

	private static boolean deadlineExpired(ProcessIo.@Nullable Deadline deadline) {
		return deadline != null && deadline.isExpired();
	}

	private static boolean isBlockedAutoPython(String resolvedPath) {
		if (resolvedPath == null || resolvedPath.isBlank()) return false;
		String s = resolvedPath.toLowerCase();
		return s.contains("inkscape") && s.contains("python.exe");
	}

	private static String normalizePythonCandidate(String raw) {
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

	private static String expandWindowsEnv(String text) {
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
}
