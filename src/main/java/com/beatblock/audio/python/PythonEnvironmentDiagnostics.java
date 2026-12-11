package com.beatblock.audio.python;

import com.beatblock.audio.AnalysisCancelControl;
import com.beatblock.audio.AnalysisProgressCallback;
import com.beatblock.audio.AnalyzerInstaller;
import com.beatblock.audio.process.ProcessIo;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Python / ffmpeg 环境探测与依赖安装门面：
 * 编排 {@link PythonExecutableLocator}、{@link PythonPackageProbe}、{@link FfmpegProbe}
 * 与 {@link EnvironmentReportFormatter}，并维护带 TTL 的探测结果缓存。
 */
public final class PythonEnvironmentDiagnostics {

	private static final Logger LOGGER = LoggerFactory.getLogger(PythonEnvironmentDiagnostics.class);
	private static final long PROBE_CACHE_TTL_MS = 5 * 60 * 1000L;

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
		String normalizedExe = PythonExecutableLocator.normalizePythonCandidate(pythonExe);
		if (normalizedExe.isEmpty()) return PythonProbeInfo.failed("Python 路径为空");
		if (control != null && control.isCancelled()) return PythonProbeInfo.failed("探测已取消");
		if (PythonPackageProbe.deadlineExpired(deadline)) return PythonProbeInfo.failed("探测超时");

		long now = System.currentTimeMillis();
		PythonProbeInfo cached = probeCache.get(normalizedExe);
		if (cached != null && (now - cached.checkedAtMs()) <= PROBE_CACHE_TTL_MS) {
			return cached;
		}

		PythonProbeInfo fresh = PythonPackageProbe.probePythonInfoOnce(normalizedExe, deadline, control);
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
		if (PythonExecutableLocator.isBlockedAutoPython(info.executablePath())) return false;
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
		if (configDir == null || PythonPackageProbe.deadlineExpired(deadline)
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
		if (PythonPackageProbe.deadlineExpired(deadline) || (control != null && control.isCancelled())) return null;
		String base = resolveBasePythonExe(configDir, deadline, control);
		if (control != null && control.isCancelled()) return null;
		Path venvPath = PythonVirtualEnvironment.venvPythonExecutable(configDir);
		String venv = venvPath != null ? venvPath.toAbsolutePath().toString() : null;

		if (venv != null && hasBasicAnalysisDeps(venv, deadline, control)) return venv;
		if (control != null && control.isCancelled()) return null;
		if (base != null && hasBasicAnalysisDeps(base, deadline, control)) return base;
		if (control != null && control.isCancelled()) return null;
		if (venv != null && isUsablePythonForAnalyzer(venv, deadline, control)) return venv;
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
		return cachedImportCheck(demucsDepsCache, pythonExe, "import demucs.api, torch", deadline, null);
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
		if (PythonPackageProbe.deadlineExpired(deadline) || (control != null && control.isCancelled())) return null;
		String customExe = PythonExecutableLocator.readConfiguredPythonExe(configDir);
		if (!customExe.isEmpty() && isUsablePythonForAnalyzer(customExe, deadline, control)) {
			return customExe;
		}
		for (String cand : PythonExecutableLocator.defaultSystemCandidates(System.getenv("LOCALAPPDATA"))) {
			if (PythonPackageProbe.deadlineExpired(deadline) || (control != null && control.isCancelled())) return null;
			String exe = PythonExecutableLocator.normalizePythonCandidate(cand);
			if (!exe.isEmpty() && isUsablePythonForAnalyzer(exe, deadline, control)) {
				return exe;
			}
		}
		return null;
	}

	public String probeRuntimeSummary(Path configDir) {
		if (configDir == null) return "Python: 未检测到配置目录";
		String exe = resolvePythonExe(configDir);
		if (exe == null) {
			return "Python: 未找到（请配置 config/beatblock/python_path.txt）";
		}
		return EnvironmentReportFormatter.formatRuntimeSummary(exe, getProbeInfo(exe));
	}

	public RuntimeHealthSnapshot probeRuntimeHealth(Path configDir) {
		String pythonExe = configDir != null ? resolvePythonExe(configDir) : null;
		HealthItem ffmpeg = FfmpegProbe.probeHealth();
		if (pythonExe == null || pythonExe.isBlank()) {
			HealthItem missing = new HealthItem("missing", "未找到");
			HealthItem unknown = new HealthItem("unknown", "未知");
			return new RuntimeHealthSnapshot(new HealthItem("missing", "未配置"), missing, unknown, unknown, unknown, ffmpeg);
		}
		PythonProbeInfo info = getProbeInfo(pythonExe);
		HealthItem python = EnvironmentReportFormatter.formatPythonHealth(info);
		HealthItem pip = EnvironmentReportFormatter.formatPipHealth(info);
		return PythonPackageProbe.probeModulesHealth(pythonExe, python, pip, ffmpeg);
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
			ProcessIo.Deadline.after(30, TimeUnit.MINUTES), true
		);
	}

	public String ensurePythonDependencies(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		boolean analysisUseDemucs,
		ProcessIo.@Nullable Deadline deadline
	) {
		return ensurePythonDependencies(
			pythonExe, requirementsPath, control, onProgress, analysisUseDemucs, deadline, true
		);
	}

	/**
	 * Analysis-path probe: never pip-installs. Missing deps → error pointing at Environment Setup.
	 * Wizard / explicit setup still uses {@link #ensurePythonDependencies} with install allowed.
	 */
	public String probePythonDependencies(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		boolean analysisUseDemucs,
		ProcessIo.@Nullable Deadline deadline
	) {
		return ensurePythonDependencies(
			pythonExe, requirementsPath, control, onProgress, analysisUseDemucs, deadline, false
		);
	}

	private String ensurePythonDependencies(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		boolean analysisUseDemucs,
		ProcessIo.@Nullable Deadline deadline,
		boolean allowInstall
	) {
		ProcessIo.Deadline effectiveDeadline = deadline != null
			? deadline : ProcessIo.Deadline.after(30, TimeUnit.MINUTES);
		try {
			if (control.isCancelled()) return "分析被取消";
			if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";

			PythonPackageProbe.DependencyProcessResult check = PythonPackageProbe.runDependencyProcess(
				new ProcessBuilder(pythonExe, "-c", "import numpy, librosa, soundfile, scipy").redirectErrorStream(true),
				control, effectiveDeadline
			);
			if (control.isCancelled()) return "分析被取消";
			if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";
			if (check.exitCode() != 0) {
				if (!allowInstall) {
					String detail = ProcessIo.sanitizeProcessOutput(check.output());
					return "Python 依赖缺失，请先在「环境设置」向导中安装依赖后再分析。"
						+ (detail.isEmpty() ? "" : ("\n" + detail));
				}
				if (!Files.isRegularFile(requirementsPath)) {
					return "Python 依赖缺失，且找不到 requirements.txt：" + requirementsPath;
				}
				String installError = PythonPackageProbe.pipInstallRequirements(
					pythonExe, requirementsPath, control, effectiveDeadline);
				if (control.isCancelled()) return "分析被取消";
				if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";
				if (installError != null) {
					String hint = explainPythonError(installError);
					String resolvedExe = getProbeInfo(pythonExe, effectiveDeadline).executablePath();
					String cmdExe = resolvedExe != null && !resolvedExe.isBlank() ? resolvedExe : pythonExe;
					return "Python 依赖安装失败，请手动执行：\n"
						+ "\"" + cmdExe + "\" -m pip install --no-cache-dir -r \""
						+ requirementsPath.toAbsolutePath() + "\"\n"
						+ (hint.isEmpty() ? "" : ("\n" + hint + "\n"))
						+ installError;
				}
			}

			if (analysisUseDemucs) {
				String demucsError = ensureDemucsDependencies(
					pythonExe, requirementsPath, control, onProgress, effectiveDeadline, allowInstall);
				if (demucsError != null) return demucsError;
			}
			return null;
		} catch (IOException e) {
			if (control.isCancelled()) return "分析被取消";
			if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";
			return "检查 Python 依赖失败：" + e.getMessage();
		}
	}

	private @Nullable String ensureDemucsDependencies(
		String pythonExe,
		Path requirementsPath,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress,
		ProcessIo.Deadline effectiveDeadline,
		boolean allowInstall
	) throws IOException {
		onProgress.onProgress("DEMUCS_DEP_CHECK", 0);
		PythonPackageProbe.DependencyProcessResult demucsCheck = PythonPackageProbe.runDependencyProcess(
			new ProcessBuilder(pythonExe, "-c", "import demucs.api, torch").redirectErrorStream(true),
			control, effectiveDeadline
		);
		if (control.isCancelled()) return "分析被取消";
		if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";

		if (demucsCheck.exitCode() == 0) {
			onProgress.onProgress("DEMUCS_DEP_CHECK", 100);
			onProgress.onProgress("DEMUCS_DEP_INSTALL_SUCCESS", 100);
			return null;
		}
		if (!allowInstall) {
			String detail = ProcessIo.sanitizeProcessOutput(demucsCheck.output());
			onProgress.onProgress(demucsInstallFailureStep(detail), 100);
			onProgress.onProgress("DEMUCS_DEP_INSTALL_FAILED", 100);
			return "Demucs 依赖缺失，请先在「环境设置」向导中安装 Demucs 后再分析。"
				+ (detail.isEmpty() ? "" : ("\n" + detail));
		}
		onProgress.onProgress("DEMUCS_DEP_INSTALL", 0);
		Path reqParent = requirementsPath.getParent();
		Path demucsRequirementsPath = reqParent != null
			? reqParent.resolve("requirements-demucs.txt")
			: Path.of("requirements-demucs.txt");
		List<String> demucsInstallCmd = new ArrayList<>(List.of(pythonExe, "-m", "pip", "install", "--no-cache-dir"));
		if (Files.isRegularFile(demucsRequirementsPath)) {
			demucsInstallCmd.add("-r");
			demucsInstallCmd.add(demucsRequirementsPath.toAbsolutePath().toString());
		} else {
			demucsInstallCmd.addAll(List.of("demucs==4.1.0", "torch==2.14.0", "huggingface-hub==2.5.0", "safetensors==0.8.0"));
		}
		PythonPackageProbe.DependencyProcessResult demucsInstall = PythonPackageProbe.runDependencyProcess(
			new ProcessBuilder(demucsInstallCmd).redirectErrorStream(true), control, effectiveDeadline
		);
		if (control.isCancelled()) return "分析被取消";
		if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "检查 Python 依赖超时";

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
		return null;
	}

	public static String explainPythonError(String detail) {
		return EnvironmentReportFormatter.explainPythonError(detail);
	}

	public static boolean looksLikeDemucsMissing(String detail) {
		return EnvironmentReportFormatter.looksLikeDemucsMissing(detail);
	}

	public static String demucsInstallFailureStep(String detail) {
		return EnvironmentReportFormatter.demucsInstallFailureStep(detail);
	}

	public @org.jspecify.annotations.Nullable Path configDirOrNull() {
		Path scriptPath = AnalyzerInstaller.getScriptPath();
		Path scriptParent = scriptPath != null ? scriptPath.getParent() : null;
		return scriptParent != null ? scriptParent.getParent() : null;
	}

	/** 首次环境设置：创建 venv 并安装分析依赖。成功返回 null，失败返回错误信息。 */
	public String setupAnalyzerEnvironment(
		Path beatblockConfigDir,
		boolean installDemucs,
		AnalysisCancelControl control,
		AnalysisProgressCallback onProgress
	) {
		return setupAnalyzerEnvironment(
			beatblockConfigDir, installDemucs, control, onProgress,
			ProcessIo.Deadline.after(30, TimeUnit.MINUTES)
		);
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
		if (beatblockConfigDir == null) return "无法定位 config/beatblock 目录";
		try {
			if (control.isCancelled()) return "安装被取消";
			if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "环境设置超时";
			onProgress.onProgress("ENV_VENV", 0);
			String basePython = resolveBasePythonExe(beatblockConfigDir, effectiveDeadline);
			if (basePython == null) {
				if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "环境设置超时";
				return """
					找不到 Python 3.10–3.12。
					请从 python.org 安装 Python，或在 config/beatblock/python_path.txt 中指定 python.exe 完整路径。""";
			}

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
				pythonExe = PythonVirtualEnvironment.venvPythonExecutable(beatblockConfigDir).toAbsolutePath().toString();
			} else {
				pythonExe = PythonVirtualEnvironment.ensureCreated(beatblockConfigDir, basePython);
				clearProbeCache();
			}
			onProgress.onProgress("ENV_VENV", 100);

			Path requirementsPath = beatblockConfigDir.resolve("analyzer").resolve("requirements.txt");
			onProgress.onProgress("DEPENDENCY_INSTALL", 0);
			String dependencyError = ensurePythonDependencies(
				pythonExe, requirementsPath, control, onProgress, installDemucs, effectiveDeadline);
			if (dependencyError != null && !PythonPackageProbe.deadlineExpired(effectiveDeadline) && !control.isCancelled()
				&& hasBasicAnalysisDeps(basePython, effectiveDeadline)) {
				LOGGER.warn("BeatBlock: venv pip install failed, falling back to system Python with existing deps");
				clearProbeCache();
				return null;
			}
			if (dependencyError != null) return dependencyError;
			onProgress.onProgress("DEPENDENCY_INSTALL", 100);
			clearProbeCache();
			return null;
		} catch (IOException e) {
			if (control.isCancelled()) return "安装被取消";
			if (PythonPackageProbe.deadlineExpired(effectiveDeadline)) return "环境设置超时";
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

	static List<String> readRequirementPackages(Path requirementsPath) throws IOException {
		return PythonExecutableLocator.readRequirementPackages(requirementsPath);
	}

	private boolean cachedImportCheck(
		Map<String, TimedBoolean> cache,
		String pythonExe,
		String importScript,
		ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control
	) {
		String normalizedExe = PythonExecutableLocator.normalizePythonCandidate(pythonExe);
		if (normalizedExe.isEmpty() || PythonPackageProbe.deadlineExpired(deadline)
			|| (control != null && control.isCancelled())) {
			return false;
		}
		long now = System.currentTimeMillis();
		TimedBoolean cached = cache.get(normalizedExe);
		if (cached != null && (now - cached.checkedAtMs()) <= PROBE_CACHE_TTL_MS) {
			return cached.value();
		}
		if (!isUsablePythonForAnalyzer(normalizedExe, deadline, control)) {
			return false;
		}
		boolean value = PythonPackageProbe.runImportCheck(normalizedExe, importScript, deadline, control);
		if (control != null && control.isCancelled()) {
			return false;
		}
		cache.put(normalizedExe, new TimedBoolean(value, now));
		return value;
	}
}
