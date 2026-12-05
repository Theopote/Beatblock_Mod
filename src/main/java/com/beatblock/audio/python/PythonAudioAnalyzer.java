package com.beatblock.audio.python;

import com.beatblock.audio.AnalysisCancelControl;
import com.beatblock.audio.AnalysisOptions;
import com.beatblock.audio.AnalysisProgressCallback;
import com.beatblock.audio.AnalysisSummary;
import com.beatblock.audio.AnalyzerInstaller;
import com.beatblock.audio.IAudioAnalyzer;
import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatmapReader;
import com.beatblock.audio.cache.BeatmapAnalysisCache;
import com.beatblock.audio.process.AnalyzerProcessIo;
import com.beatblock.audio.process.ProcessIo;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 调用 Python analyze.py 完成音频分析（缓存、环境、依赖、进程通信）。
 */
public final class PythonAudioAnalyzer implements IAudioAnalyzer {

	private static final Logger LOGGER = LoggerFactory.getLogger(PythonAudioAnalyzer.class);
	private static final long DEFAULT_BASIC_DEADLINE_SECONDS = 15 * 60L;
	private static final long DEFAULT_DEMUCS_DEADLINE_SECONDS = 60 * 60L;

	private final PythonEnvironmentDiagnostics pythonDiagnostics;

	public PythonAudioAnalyzer(PythonEnvironmentDiagnostics pythonDiagnostics) {
		this.pythonDiagnostics = pythonDiagnostics;
	}

	@Override
	public String backendId() {
		return "python";
	}

	@Override
	public boolean isAvailable() {
		Path configDir = pythonDiagnostics.configDirOrNull();
		if (configDir == null) {
			return false;
		}
		String pythonExe = pythonDiagnostics.resolvePythonExe(configDir);
		return pythonExe != null && !pythonExe.isBlank();
	}

	@Override
	public void analyze(
		Path audioPath,
		AnalysisOptions options,
		AnalysisProgressCallback onProgress,
		Consumer<Beatmap> onComplete,
		Consumer<String> onError,
		Consumer<AnalysisSummary> onSummary,
		AnalysisCancelControl control
	) {
		boolean useDemucs = options != null && options.useDemucs();
		ProcessIo.Deadline deadline = analysisDeadline(useDemucs);
		runAnalysisInternal(audioPath, onProgress, onComplete, onError, onSummary, control, true, useDemucs, deadline);
	}

	/** One deadline is shared by dependency work, analysis, fallback, and pipe draining. */
	static ProcessIo.Deadline analysisDeadline(boolean useDemucs) {
		long defaultSeconds = useDemucs ? DEFAULT_DEMUCS_DEADLINE_SECONDS : DEFAULT_BASIC_DEADLINE_SECONDS;
		long seconds = configuredDeadlineSeconds(
			"beatblock.analysis.demucsDeadlineSeconds",
			"beatblock.analysis.deadlineSeconds",
			defaultSeconds
		);
		return ProcessIo.Deadline.after(seconds, TimeUnit.SECONDS);
	}

	private static long configuredDeadlineSeconds(String preferredProperty, String fallbackProperty, long fallback) {
		String value = System.getProperty(preferredProperty);
		if (value == null || value.isBlank()) value = System.getProperty(fallbackProperty);
		if (value == null || value.isBlank()) return fallback;
		try {
			long parsed = Long.parseLong(value.trim());
			return parsed > 0 ? parsed : fallback;
		} catch (NumberFormatException ignored) {
			return fallback;
		}
	}

	private void runAnalysisInternal(
		Path audioPath,
		AnalysisProgressCallback onProgress,
		Consumer<Beatmap> onComplete,
		Consumer<String> onError,
		Consumer<AnalysisSummary> onSummary,
		AnalysisCancelControl control,
		boolean allowDemucsFallback,
		boolean analysisUseDemucs,
		ProcessIo.Deadline deadline
	) {
		if (control.isCancelled() || deadline.isExpired()) {
			onError.accept(control.isCancelled() ? "分析被取消" : "分析超时");
			return;
		}

		Path scriptPath;
		Path outputDir;
		try {
			scriptPath = AnalyzerInstaller.ensureInstalled();
			outputDir = AnalyzerInstaller.getBeatmapOutputDir();
		} catch (AnalyzerInstaller.AnalyzerInstallException e) {
			onError.accept("脚本安装失败：" + e.getMessage());
			return;
		}
		if (deadline.isExpired()) {
			onError.accept("分析超时");
			return;
		}

		Path beatmapPath = BeatmapAnalysisCache.buildBeatmapPath(outputDir, audioPath, analysisUseDemucs);

		if (Files.isRegularFile(beatmapPath)) {
			try {
				long fileSize = Files.size(beatmapPath);
				if (fileSize > 16) {
					Beatmap cached = BeatmapReader.read(beatmapPath);
					if (BeatmapAnalysisCache.isBeatmapVersionCompatible(cached, analysisUseDemucs, beatmapPath)) {
						LOGGER.info("BeatBlock AudioAnalysis: beatmap cache hit, skipping Python path={} beatmap={}",
							audioPath.getFileName(), beatmapPath.getFileName());
						if (failIfInactive(control, deadline, onError)) return;
						if (onSummary != null && cached.meta != null) {
							onSummary.accept(new AnalysisSummary(
								(float) cached.meta.bpm(),
								cached.beats.size(),
								cached.sections.size(),
								cached.meta.durationMs(),
								cached.meta.hasStemSeparation() ? "demucs" : "basic",
								"beatmap-cache"
							));
						}
						completeAnalysis(cached, control, deadline, onComplete, onError);
						return;
					}
					LOGGER.info("BeatBlock AudioAnalysis: beatmap cache stale (analyzerVersion={}), re-analyzing path={}",
						cached.meta != null ? cached.meta.analyzerVersion() : "null",
						audioPath.getFileName());
					BeatmapAnalysisCache.cleanupDemucsStemArtifacts(cached, beatmapPath);
				}
			} catch (Exception e) {
				LOGGER.warn("BeatBlock AudioAnalysis: existing beatmap unreadable, re-analyzing path={} reason={}",
					audioPath.getFileName(), e.getMessage());
			}
		}

		Path configDir = outputDir.getParent();
		String pythonExe = pythonDiagnostics.resolvePythonExe(configDir, deadline, control);
		if (pythonExe == null) {
			if (control.isCancelled()) {
				onError.accept("分析被取消");
				return;
			}
			if (deadline.isExpired()) {
				onError.accept("分析超时");
				return;
			}
			onError.accept("""
				找不到 Python 解释器。
				请确认已安装 Python，或在 config/beatblock/python_path.txt 中指定完整路径。""");
			return;
		}
		if (control.isCancelled()) {
			onError.accept("分析被取消");
			return;
		}

		PythonProbeInfo pythonProbe = pythonDiagnostics.getProbeInfo(pythonExe, deadline, control);
		if (control.isCancelled()) {
			onError.accept("分析被取消");
			return;
		}
		if (deadline.isExpired()) {
			onError.accept("分析超时");
			return;
		}
		if (!pythonProbe.probeOk()) {
			onError.accept("无法探测 Python 运行环境：" + pythonProbe.detail());
			return;
		}
		if (!pythonProbe.isSupportedVersion()) {
			onError.accept("检测到 Python 版本过新（>=3.13），当前音频分析依赖在该版本上可能无预编译包。\n"
				+ " 请在 config/beatblock/python_path.txt 指定 Python 3.10~3.12 路径后重试。");
			return;
		}
		if (!pythonProbe.hasPip()) {
			onError.accept("当前 Python 没有可用 pip。请先执行 python -m ensurepip --upgrade。\n"
				+ " 当前解释器：" + pythonProbe.executablePath());
			return;
		}

		onProgress.onProgress("DEPENDENCY_INSTALL", 0);
		Path scriptParent = scriptPath.getParent();
		Path requirementsPath = scriptParent != null ? scriptParent.resolve("requirements.txt") : Path.of("requirements.txt");
		String dependencyError = pythonDiagnostics.ensurePythonDependencies(
			pythonExe, requirementsPath, control, onProgress, analysisUseDemucs, deadline);
		if (dependencyError != null) {
			if (allowDemucsFallback && analysisUseDemucs
				&& !control.isCancelled() && !deadline.isExpired()
				&& PythonEnvironmentDiagnostics.looksLikeDemucsMissing(dependencyError)) {
				LOGGER.warn("BeatBlock AudioAnalysis: Demucs dependencies unavailable, fallback to basic mode path={} reason={}",
					audioPath.getFileName(), ProcessIo.sanitizeProcessOutput(dependencyError));
				onProgress.onProgress("DEMUCS_FALLBACK", 100);
				runAnalysisInternal(audioPath, onProgress, onComplete, onError, onSummary, control, false, false, deadline);
				return;
			}
			if (control.isCancelled()) {
				onError.accept("分析被取消");
				return;
			}
			if (deadline.isExpired()) {
				onError.accept("分析超时");
				return;
			}
			onError.accept(dependencyError);
			return;
		}
		onProgress.onProgress("DEPENDENCY_INSTALL", 100);

		List<String> cmd = new ArrayList<>();
		cmd.add(pythonExe);
		cmd.add(scriptPath.toAbsolutePath().toString());
		cmd.add(audioPath.toAbsolutePath().toString());
		cmd.add(beatmapPath.toAbsolutePath().toString());
		cmd.add("--waveform");
		if (analysisUseDemucs) {
			cmd.add("--demucs");
		}

		Process process;
		try {
			if (deadline.isExpired()) {
				onError.accept("分析超时");
				return;
			}
			process = new ProcessBuilder(cmd)
				.redirectErrorStream(false)
				.start();
			control.attachProcess(process);
		} catch (IOException e) {
			onError.accept("无法启动 Python：" + e.getMessage()
				+ "\n请确认 Python 已安装，路径：" + pythonExe);
			return;
		}

		ProcessIo.OutputBudget outputBudget = new ProcessIo.OutputBudget(ProcessIo.MAX_OUTPUT_BYTES);
		FutureTask<String> stdoutTask = new FutureTask<>(
			() -> AnalyzerProcessIo.consumeStdout(
				process.getInputStream(), process, onProgress, outputBudget)
		);
		FutureTask<String> stderrTask = new FutureTask<>(
			() -> ProcessIo.consumeLines(process.getErrorStream(), process, outputBudget)
		);
		Thread stdoutThread = new Thread(stdoutTask, "beatblock-analyzer-stdout");
		stdoutThread.setDaemon(true);
		stdoutThread.start();
		Thread stderrThread = new Thread(stderrTask, "beatblock-analyzer-stderr");
		stderrThread.setDaemon(true);
		stderrThread.start();

		int exitCode;
		DrainResult stdoutDrain;
		DrainResult stderrDrain;
		try {
			while (true) {
				if (control.isCancelled() || Thread.currentThread().isInterrupted()) {
					abortDrain(process, stdoutTask, stderrTask, stdoutThread, stderrThread);
					onError.accept(control.isCancelled() ? "分析被取消" : "分析被中断");
					return;
				}
				if (deadline.isExpired()) {
					abortDrain(process, stdoutTask, stderrTask, stdoutThread, stderrThread);
					onError.accept("分析超时");
					return;
				}
				long waitMillis = Math.min(500L, Math.max(1L, deadline.remainingMillis()));
				if (process.waitFor(waitMillis, TimeUnit.MILLISECONDS)) break;
			}
			exitCode = process.exitValue();
			stdoutDrain = drainWithTimeout(
				stdoutTask, stdoutThread, process.getInputStream(), deadline, control, process);
			if (stdoutDrain.failure != null) {
				onError.accept(processFailureMessage(stdoutDrain.failure));
				return;
			}
			if (stdoutDrain.abortReason != null) {
				onError.accept(stdoutDrain.abortReason);
				return;
			}
			stderrDrain = drainWithTimeout(
				stderrTask, stderrThread, process.getErrorStream(), deadline, control, process);
			if (stderrDrain.failure != null) {
				onError.accept(processFailureMessage(stderrDrain.failure));
				return;
			}
			if (stderrDrain.abortReason != null) {
				onError.accept(stderrDrain.abortReason);
				return;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			abortDrain(process, stdoutTask, stderrTask, stdoutThread, stderrThread);
			onError.accept("分析被中断");
			return;
		} finally {
			control.clearProcess(process);
			ProcessIo.abortProcess(process);
		}

		if (failIfInactive(control, deadline, onError)) return;
		AnalyzerProcessIo.StdoutParseResult stdoutResult =
			AnalyzerProcessIo.parseStdoutResult(stdoutDrain.text);
		String stderrText = stderrDrain.text;

		if (exitCode != 0) {
			String detail = ProcessIo.sanitizeProcessOutput(stderrText);
			if (detail.isEmpty() && stdoutResult.errorText() != null && !stdoutResult.errorText().isBlank()) {
				detail = ProcessIo.sanitizeProcessOutput(stdoutResult.errorText());
			}
			if (detail.isEmpty() && stdoutResult.resultJson() != null && !stdoutResult.resultJson().isBlank()) {
				detail = ProcessIo.sanitizeProcessOutput(stdoutResult.resultJson());
			}
			String hint = PythonEnvironmentDiagnostics.explainPythonError(detail);
			if (allowDemucsFallback && analysisUseDemucs && !deadline.isExpired()
				&& PythonEnvironmentDiagnostics.looksLikeDemucsMissing(detail + "\n" + hint)) {
				LOGGER.warn("BeatBlock AudioAnalysis: Demucs runtime unavailable, fallback to basic mode path={} detail={}",
					audioPath.getFileName(), detail);
				onProgress.onProgress("DEMUCS_FALLBACK", 100);
				runAnalysisInternal(audioPath, onProgress, onComplete, onError, onSummary, control, false, false, deadline);
				return;
			}
			if (!detail.isEmpty()) {
				if (!hint.isEmpty()) {
					onError.accept("Python 分析脚本退出码：" + exitCode + "\n" + hint + "\n\n" + detail);
				} else {
					onError.accept("Python 分析脚本退出码：" + exitCode + "\n" + detail);
				}
			} else if (!hint.isEmpty()) {
				onError.accept("Python 分析脚本退出码：" + exitCode + "\n" + hint);
			} else {
				onError.accept("Python 分析脚本退出码：" + exitCode);
			}
			return;
		}

		if (onSummary != null && stdoutResult.resultJson() != null && !stdoutResult.resultJson().isBlank()) {
			AnalysisSummary summary = AnalyzerProcessIo.parseResultSummary(stdoutResult.resultJson());
			if (summary != null) {
				onSummary.accept(summary);
			}
		}
		if (failIfInactive(control, deadline, onError)) return;

		try {
			Beatmap beatmap = BeatmapReader.read(beatmapPath);
			completeAnalysis(beatmap, control, deadline, onComplete, onError);
		} catch (Exception e) {
			onError.accept("读取 beatmap 文件失败：" + e.getMessage());
		}
	}

	private static void abortDrain(Process process, FutureTask<?> stdoutTask, FutureTask<?> stderrTask,
		Thread stdoutThread, Thread stderrThread) {
		stdoutTask.cancel(true);
		stderrTask.cancel(true);
		stdoutThread.interrupt();
		stderrThread.interrupt();
		ProcessIo.abortProcess(process);
	}

	private static String processFailureMessage(Throwable failure) {
		if (failure instanceof ProcessIo.ProcessOutputException outputFailure) {
			return "分析进程输出超过限制或被终止：" + outputFailure.getMessage();
		}
		return "读取分析进程输出失败：" + failure.getMessage();
	}

	private static void abortPipe(Process process, FutureTask<?> task, Thread thread) {
		task.cancel(true);
		thread.interrupt();
		ProcessIo.abortProcess(process);
	}

	private record DrainResult(String text, String abortReason, Throwable failure) {}

	/**
	 * Drain one pipe against the same overall deadline. Cancellation and interruption are preserved.
	 */
	private static DrainResult drainWithTimeout(FutureTask<String> task, Thread thread, InputStream stream,
		ProcessIo.Deadline deadline, AnalysisCancelControl control, Process process) {
		try {
			long remainingNanos = deadline.remainingNanos();
			if (remainingNanos <= 0) throw new TimeoutException();
			return new DrainResult(task.get(remainingNanos, TimeUnit.NANOSECONDS), null, null);
		} catch (TimeoutException | CancellationException e) {
			abortPipe(process, task, thread);
			String reason = control.isCancelled() ? "分析被取消" : "分析超时";
			return new DrainResult("", reason, null);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			abortPipe(process, task, thread);
			return new DrainResult("", "分析被中断", null);
		} catch (ExecutionException e) {
			Throwable cause = e.getCause();
			if (cause instanceof ProcessIo.ProcessOutputException outputFailure) {
				return new DrainResult("", null, outputFailure);
			}
			return new DrainResult("", null, cause);
		}
	}

	private static boolean failIfInactive(AnalysisCancelControl control, ProcessIo.Deadline deadline,
		Consumer<String> onError) {
		String reason = inactiveReason(control, deadline);
		if (reason == null) return false;
		onError.accept(reason);
		return true;
	}

	private static void completeAnalysis(Beatmap beatmap, AnalysisCancelControl control,
		ProcessIo.Deadline deadline, Consumer<Beatmap> onComplete, Consumer<String> onError) {
		if (failIfInactive(control, deadline, onError)) return;
		onComplete.accept(beatmap);
	}

	private static @Nullable String inactiveReason(AnalysisCancelControl control, ProcessIo.Deadline deadline) {
		if (control.isCancelled()) return "分析被取消";
		if (Thread.currentThread().isInterrupted()) return "分析被中断";
		if (deadline.isExpired()) return "分析超时";
		return null;
	}
}
