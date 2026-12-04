package com.beatblock.audio.python;

import com.beatblock.audio.AnalysisCancelControl;
import com.beatblock.audio.process.ProcessIo;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Executes bounded subprocess probes for Python interpreter info, installed packages, and pip installs.
 */
final class PythonPackageProbe {

	static final long PROBE_TIMEOUT_MS = 3000L;

	record DependencyProcessResult(int exitCode, String output) {}

	private PythonPackageProbe() {}

	static PythonProbeInfo probePythonInfoOnce(
		String pythonExe,
		ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control
	) {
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

	static PythonEnvironmentDiagnostics.RuntimeHealthSnapshot probeModulesHealth(
		String pythonExe,
		PythonEnvironmentDiagnostics.HealthItem python,
		PythonEnvironmentDiagnostics.HealthItem pip,
		PythonEnvironmentDiagnostics.HealthItem ffmpeg
	) {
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
				var unknown = new PythonEnvironmentDiagnostics.HealthItem("unknown", "探测超时");
				return new PythonEnvironmentDiagnostics.RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
			}
			if (exitCode != 0) {
				var unknown = new PythonEnvironmentDiagnostics.HealthItem("unknown", ProcessIo.sanitizeProcessOutput(out));
				return new PythonEnvironmentDiagnostics.RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
			}
			String[] parts = out.split("\\|");
			return new PythonEnvironmentDiagnostics.RuntimeHealthSnapshot(
				python,
				pip,
				EnvironmentReportFormatter.moduleHealth(parts, 0, "librosa"),
				EnvironmentReportFormatter.moduleHealth(parts, 2, "demucs"),
				EnvironmentReportFormatter.moduleHealth(parts, 3, "torch"),
				ffmpeg
			);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			var unknown = new PythonEnvironmentDiagnostics.HealthItem("unknown", "探测已中断");
			return new PythonEnvironmentDiagnostics.RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
		} catch (IOException | RuntimeException e) {
			var unknown = new PythonEnvironmentDiagnostics.HealthItem("unknown", e.getClass().getSimpleName());
			return new PythonEnvironmentDiagnostics.RuntimeHealthSnapshot(python, pip, unknown, unknown, unknown, ffmpeg);
		} finally {
			if (p != null) ProcessIo.abortProcess(p);
		}
	}

	static boolean runImportCheck(
		String pythonExe,
		String importScript,
		ProcessIo.@Nullable Deadline deadline,
		@Nullable AnalysisCancelControl control
	) {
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

	static @Nullable String pipInstallRequirements(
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
		if (EnvironmentReportFormatter.looksLikeFileLockError(output)) {
			for (String pkg : PythonExecutableLocator.readRequirementPackages(requirementsPath)) {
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

	static @Nullable String runPipCommand(
		List<String> cmd,
		AnalysisCancelControl control,
		ProcessIo.@Nullable Deadline deadline
	) throws IOException {
		DependencyProcessResult result = runDependencyProcess(
			new ProcessBuilder(cmd).redirectErrorStream(true), control, deadline);
		if (control.isCancelled()) return "分析被取消";
		if (deadlineExpired(deadline)) return "安装超时";
		if (result.exitCode() == 0) {
			return null;
		}
		return ProcessIo.sanitizeProcessOutput(result.output());
	}

	static DependencyProcessResult runDependencyProcess(
		ProcessBuilder builder,
		AnalysisCancelControl control,
		ProcessIo.@Nullable Deadline deadline
	) throws IOException {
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

	static boolean deadlineExpired(ProcessIo.@Nullable Deadline deadline) {
		return deadline != null && deadline.isExpired();
	}
}
