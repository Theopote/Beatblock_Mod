package com.beatblock.audio.python;

import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * Formats Python/FFmpeg diagnostic summaries, health items, and human-readable error explanations.
 */
final class EnvironmentReportFormatter {

	private EnvironmentReportFormatter() {}

	static String formatRuntimeSummary(String exe, PythonProbeInfo info) {
		String version = info.versionString();
		if (version.isBlank()) version = "unknown";
		String path = (info.executablePath() != null && !info.executablePath().isBlank())
			? info.executablePath()
			: exe;
		return "Python: " + version + " · " + path;
	}

	static PythonEnvironmentDiagnostics.HealthItem formatPythonHealth(PythonProbeInfo info) {
		if (!info.probeOk()) {
			return new PythonEnvironmentDiagnostics.HealthItem("error", detailOrDefault(info.detail(), "探测失败"));
		}
		if (!info.isSupportedVersion()) {
			return new PythonEnvironmentDiagnostics.HealthItem("warn", "版本 " + info.versionString());
		}
		return new PythonEnvironmentDiagnostics.HealthItem("ok", info.versionString());
	}

	static PythonEnvironmentDiagnostics.HealthItem formatPipHealth(PythonProbeInfo info) {
		if (!info.probeOk()) {
			return new PythonEnvironmentDiagnostics.HealthItem("unknown", "未知");
		}
		return info.hasPip()
			? new PythonEnvironmentDiagnostics.HealthItem("ok", "可用")
			: new PythonEnvironmentDiagnostics.HealthItem("missing", "缺少");
	}

	static PythonEnvironmentDiagnostics.HealthItem moduleHealth(@Nullable String[] parts, int index, String label) {
		boolean ok = parts != null && index >= 0 && index < parts.length && "1".equals(parts[index].trim());
		return ok
			? new PythonEnvironmentDiagnostics.HealthItem("ok", "已安装")
			: new PythonEnvironmentDiagnostics.HealthItem("missing", "缺少 " + label);
	}

	static String explainPythonError(@Nullable String detail) {
		if (detail == null || detail.isBlank()) return "";
		String s = detail.toLowerCase(Locale.ROOT);

		if (s.contains("no module named demucs") || s.contains("no module named torch")
			|| s.contains("modulenotfounderror: demucs") || s.contains("modulenotfounderror: torch")) {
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
		if (looksLikeFileLockError(detail)) {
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

	static boolean looksLikeDemucsMissing(@Nullable String detail) {
		if (detail == null || detail.isBlank()) return false;
		String s = detail.toLowerCase(Locale.ROOT);
		return s.contains("demucs") || s.contains("torch") || s.contains("demucs.api");
	}

	static boolean looksLikeFileLockError(@Nullable String detail) {
		if (detail == null || detail.isBlank()) return false;
		String s = detail.toLowerCase(Locale.ROOT);
		return s.contains("winerror 32")
			|| s.contains("being used by another process")
			|| s.contains("另一个程序正在使用此文件");
	}

	static String demucsInstallFailureStep(@Nullable String detail) {
		if (detail == null || detail.isBlank()) return "DEMUCS_DEP_INSTALL_FAILED_UNKNOWN";
		String s = detail.toLowerCase(Locale.ROOT);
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

	private static String detailOrDefault(@Nullable String detail, String fallback) {
		return detail == null || detail.isBlank() ? fallback : detail;
	}
}
