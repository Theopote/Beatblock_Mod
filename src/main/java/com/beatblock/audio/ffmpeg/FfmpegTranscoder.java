package com.beatblock.audio.ffmpeg;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.beatblock.audio.process.ProcessIo;
import com.beatblock.audio.AudioConversionCancelControl;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 通过 ffmpeg 将音频文件转码为 MP3（libmp3lame）。
 */
public final class FfmpegTranscoder {

	private static final Logger LOGGER = LoggerFactory.getLogger(FfmpegTranscoder.class);

	@FunctionalInterface
	public interface ProgressListener {
		void onProgress(String message, int percent);
	}

	private FfmpegTranscoder() {}

	public static FfmpegTranscodeOutcome transcodeToMp3(
		Path inputAudio,
		Path fallbackOutputDir,
		ProgressListener onProgress
	) {
		return transcodeToMp3(inputAudio, fallbackOutputDir, null, FfmpegLocator::resolveExecutable, onProgress);
	}

	static FfmpegTranscodeOutcome transcodeToMp3(
		Path inputAudio,
		Path fallbackOutputDir,
		ExecutableResolver executableResolver,
		ProgressListener onProgress
	) {
		return transcodeToMp3(inputAudio, fallbackOutputDir, null, executableResolver, onProgress);
	}

	static FfmpegTranscodeOutcome transcodeToMp3(
		Path inputAudio,
		Path fallbackOutputDir,
		AudioConversionCancelControl control,
		ExecutableResolver executableResolver,
		ProgressListener onProgress
	) {
		if (inputAudio == null || !Files.isRegularFile(inputAudio)) {
			return new FfmpegTranscodeOutcome.Failure("待转换文件不存在。");
		}

		Path inputFileName = inputAudio.getFileName();
		String fileName = inputFileName != null ? inputFileName.toString() : "";
		if (fileName.toLowerCase().endsWith(".mp3")) {
			return new FfmpegTranscodeOutcome.AlreadyMp3(inputAudio);
		}

		String ffmpeg = executableResolver != null ? executableResolver.resolve() : null;
		if (ffmpeg == null) {
			Path gameDir = fallbackOutputDir != null
				? fallbackOutputDir
				: FabricLoader.getInstance().getGameDir();
			return new FfmpegTranscodeOutcome.Failure(
				"找不到 ffmpeg。请将 ffmpeg.exe 放到游戏目录（" + gameDir + "）下，"
					+ "或在 config/beatblock/ffmpeg_path.txt 中写入 ffmpeg.exe 的完整路径。"
			);
		}

		if (onProgress != null) {
			onProgress.onProgress("已找到 ffmpeg，准备转换...", 2);
		}

		return convert(inputAudio, fallbackOutputDir, control, onProgress,
			output -> new ProcessBuilder(buildMp3Command(ffmpeg, inputAudio, output))
				.redirectErrorStream(true).start(),
			ProcessIo.Deadline.after(30, TimeUnit.MINUTES));
	}

	@FunctionalInterface
	interface ProcessStarter {
		Process start(Path temporary) throws IOException;
	}

	static FfmpegTranscodeOutcome convert(
		Path input, Path fallback, AudioConversionCancelControl control, ProgressListener progress,
		ProcessStarter starter, ProcessIo.Deadline deadline
	) {
		Path temporary = null;
		Process process = null;
		try {
			if (cancelled(control)) return cancelledOutcome();
			Path output = resolveMp3OutputPath(input, fallback);
			Path directory = output.toAbsolutePath().getParent();
			if (directory == null) return new FfmpegTranscodeOutcome.Failure("无法确定音频输出目录。");
			temporary = Files.createTempFile(directory, ".beatblock-", ".mp3");
			if (cancelled(control)) return cancelledOutcome();
			process = starter.start(temporary);
			if (control != null) control.attachProcess(process);

			double[] duration = {0.0};
			String tail = ProcessIo.readProcessOutput(process, deadline, null, line -> {
				if (progress != null && !cancelled(control)) {
					FfmpegProgressParser.parseLine(line, duration, progress::onProgress);
				}
			});
			if (cancelled(control)) return cancelledOutcome();
			int exit = ProcessIo.waitProcess(process, deadline, null);
			if (cancelled(control)) return cancelledOutcome();
			if (deadline.isExpired()) return new FfmpegTranscodeOutcome.Failure("ffmpeg 转换超时。");
			if (exit != 0 || Files.size(temporary) == 0) {
				return new FfmpegTranscodeOutcome.Failure("ffmpeg 转换失败。" + summarizeProcessOutput(tail));
			}
			// No REPLACE_EXISTING: a late naming conflict must preserve the other file.
			Files.move(temporary, output);
			temporary = null;
			return new FfmpegTranscodeOutcome.Success(output);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return cancelledOutcome();
		} catch (IOException ex) {
			if (cancelled(control)) return cancelledOutcome();
			return new FfmpegTranscodeOutcome.Failure("ffmpeg 转换失败。" + summarizeProcessOutput(ex.getMessage()));
		} finally {
			if (process != null) {
				if (process.isAlive()) {
					ProcessIo.abortProcess(process);
					// Allow Windows to release the output handle even on worker interruption.
					boolean interrupted = Thread.interrupted();
					try {
						process.waitFor(1, TimeUnit.SECONDS);
					} catch (InterruptedException ex) {
						interrupted = true;
					} finally {
						if (interrupted) Thread.currentThread().interrupt();
					}
				}
				if (control != null) control.clearProcess(process);
			}
			if (temporary != null) {
				try {
					Files.deleteIfExists(temporary);
				} catch (IOException ex) {
					LOGGER.warn("Failed to clean up temporary MP3 {}", temporary, ex);
				}
			}
		}
	}

	private static boolean cancelled(AudioConversionCancelControl control) {
		return Thread.currentThread().isInterrupted() || (control != null && control.isCancelled());
	}

	private static FfmpegTranscodeOutcome.Failure cancelledOutcome() {
		return new FfmpegTranscodeOutcome.Failure("音频转换已取消。");
	}

	static List<String> buildMp3Command(String ffmpegExecutable, Path inputAudio, Path outputAudio) {
		List<String> cmd = new ArrayList<>();
		cmd.add(ffmpegExecutable);
		cmd.add("-nostdin");
		cmd.add("-y");
		cmd.add("-i");
		cmd.add(inputAudio.toAbsolutePath().toString());
		cmd.add("-vn");
		cmd.add("-codec:a");
		cmd.add("libmp3lame");
		cmd.add("-q:a");
		cmd.add("2");
		cmd.add(outputAudio.toAbsolutePath().toString());
		return List.copyOf(cmd);
	}

	static Path resolveMp3OutputPath(Path inputAudio, Path fallbackOutputDir) {
		Path inputFileName = inputAudio.getFileName();
		String fileName = inputFileName != null ? inputFileName.toString() : "audio";
		String baseName = fileName.replaceAll("\\.[^.]+$", "");
		Path dir = inputAudio.getParent();
		if (dir == null) {
			dir = fallbackOutputDir != null ? fallbackOutputDir : FabricLoader.getInstance().getGameDir();
		}

		Path output = dir.resolve(baseName + ".mp3");
		if (!Files.exists(output) || output.equals(inputAudio)) {
			return output;
		}

		for (int i = 1; i <= 999; i++) {
			Path candidate = dir.resolve(baseName + "_converted_" + i + ".mp3");
			if (!Files.exists(candidate)) {
				return candidate;
			}
		}
		return dir.resolve(baseName + "_converted_" + java.util.UUID.randomUUID() + ".mp3");
	}

	@FunctionalInterface
	interface ExecutableResolver {
		String resolve();
	}

	private static String summarizeProcessOutput(String output) {
		if (output == null || output.isEmpty()) {
			return "";
		}
		String text = output.trim();
		if (text.length() <= 220) {
			return "\n" + text;
		}
		return "\n" + text.substring(text.length() - 220);
	}
}
