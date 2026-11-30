package com.beatblock.audio.ffmpeg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

import com.beatblock.audio.process.ProcessIo;

/**
 * 通过 ffmpeg 进程将任意音频文件解码为 16-bit signed LE PCM 字节。
 */
public final class FfmpegPcmDecoder {

	private FfmpegPcmDecoder() {}

	public static byte[] decodeToPcm(Path inputFile, int sampleRate, int channels, int maxOutputBytes)
		throws IOException, InterruptedException {
		if (inputFile == null) throw new IOException("ffmpeg input path is null");
		if (sampleRate <= 0 || channels <= 0 || maxOutputBytes <= 0) {
			throw new IOException("invalid ffmpeg PCM decode parameters");
		}
		String ffmpeg = FfmpegLocator.resolveExecutable();
		if (ffmpeg == null) {
			throw new IOException("ffmpeg not found");
		}

		List<String> command = List.of(
			ffmpeg, "-y", "-i", inputFile.toAbsolutePath().toString(),
			"-vn", "-ar", String.valueOf(sampleRate), "-ac", String.valueOf(channels),
			"-acodec", "pcm_s16le", "-f", "s16le", "pipe:1"
		);
		Process process = new ProcessBuilder(command)
			.redirectError(ProcessBuilder.Redirect.DISCARD)
			.start();

		ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(Math.min(maxOutputBytes, 1 << 20));
		FutureTask<Void> readTask = new FutureTask<>(() -> {
			try (var input = process.getInputStream()) {
				byte[] buffer = new byte[8192];
				int read;
				while (true) {
					if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
					read = input.read(buffer);
					if (read == -1) break;
					if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
					pcmOut.write(buffer, 0, read);
					if (pcmOut.size() > maxOutputBytes) {
						throw new IOException("decoded PCM exceeds size limit (" + maxOutputBytes + " bytes)");
					}
				}
			}
			return null;
		});
		Thread reader = new Thread(readTask, "BeatBlock-ffmpeg-pcm-reader");
		reader.setDaemon(true);
		reader.start();

		try {
			readTask.get();
			int exitCode = process.waitFor();
			if (exitCode != 0 || pcmOut.size() == 0) {
				throw new IOException("ffmpeg exited with code=" + exitCode + " outBytes=" + pcmOut.size());
			}
			return pcmOut.toByteArray();
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw ex;
		} catch (ExecutionException ex) {
			Throwable cause = ex.getCause();
			if (cause instanceof InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw interrupted;
			}
			if (cause instanceof IOException io) {
				throw io;
			}
			throw new IOException("ffmpeg PCM read failed", cause);
		} finally {
			readTask.cancel(true);
			ProcessIo.abortProcess(process);
		}
	}
}
