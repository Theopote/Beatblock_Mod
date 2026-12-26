package com.beatblock.audio.ffmpeg;

import com.beatblock.audio.AudioConversionCancelControl;
import com.beatblock.audio.process.ProcessIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegTranscoderTest {

	@TempDir
	Path tempDir;

	@Test
	void buildMp3CommandUsesLibmp3lame() {
		Path input = tempDir.resolve("song.flac");
		Path output = tempDir.resolve("song.mp3");

		List<String> cmd = FfmpegTranscoder.buildMp3Command("ffmpeg.exe", input, output);
		assertEquals("ffmpeg.exe", cmd.get(0));
		assertTrue(cmd.contains("-codec:a"));
		assertTrue(cmd.contains("libmp3lame"));
		assertTrue(cmd.contains("-q:a"));
		assertTrue(cmd.contains("2"));
		assertEquals(output.toAbsolutePath().toString(), cmd.get(cmd.size() - 1));
	}

	@Test
	void resolveMp3OutputPathAvoidsExistingFile() throws Exception {
		Path input = tempDir.resolve("track.wav");
		Files.createFile(input);
		Path existing = tempDir.resolve("track.mp3");
		Files.createFile(existing);

		Path resolved = FfmpegTranscoder.resolveMp3OutputPath(input, tempDir);
		assertEquals(tempDir.resolve("track_converted_1.mp3"), resolved);
	}

	@Test
	void transcodeToMp3ReturnsAlreadyMp3WithoutExecutable() throws Exception {
		Path input = tempDir.resolve("ready.mp3");
		Files.writeString(input, "fake");

		var outcome = FfmpegTranscoder.transcodeToMp3(input, tempDir, () -> null, null);
		assertInstanceOf(FfmpegTranscodeOutcome.AlreadyMp3.class, outcome);
		assertEquals(input, ((FfmpegTranscodeOutcome.AlreadyMp3) outcome).path());
	}

	@Test
	void transcodeToMp3FailsWhenExecutableMissing() throws Exception {
		Path input = tempDir.resolve("track.flac");
		Files.writeString(input, "fake");

		var outcome = FfmpegTranscoder.transcodeToMp3(input, tempDir, () -> null, null);
		assertInstanceOf(FfmpegTranscodeOutcome.Failure.class, outcome);
		assertTrue(((FfmpegTranscodeOutcome.Failure) outcome).message().contains("找不到 ffmpeg"));
	}

	@Test
	void transcodeToMp3FailsWhenInputMissing() {
		var outcome = FfmpegTranscoder.transcodeToMp3(tempDir.resolve("missing.wav"), tempDir, () -> "ffmpeg", null);
		assertInstanceOf(FfmpegTranscodeOutcome.Failure.class, outcome);
		assertEquals("待转换文件不存在。", ((FfmpegTranscodeOutcome.Failure) outcome).message());
	}

	public static class EncoderStub {
		public static void main(String[] args) throws Exception {
			switch (args[0]) {
				case "hang" -> Thread.sleep(30000);
				case "overflow" -> System.out.println("x".repeat(70000));
				case "flood" -> {
					for (int i = 0; i < 1100; i++) System.out.println("x".repeat(1024));
				}
				case "fail" -> System.exit(1);
				case "success" -> {
					System.out.println("Duration: 00:00:10.00");
					System.out.println("time=00:00:05.00");
				}
			}
		}
	}

	private Process stub(String mode) throws IOException {
		return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
			"-cp", Path.of(java.net.URI.create(
				EncoderStub.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm())).toString(), EncoderStub.class.getName(), mode)
			.redirectErrorStream(true).start();
	}

	private FfmpegTranscodeOutcome convert(FfmpegTranscoder.ProcessStarter starter,
		AudioConversionCancelControl control, FfmpegTranscoder.ProgressListener listener, long timeoutMs) {
		return FfmpegTranscoder.convert(tempDir.resolve("track.wav"), tempDir, control, listener,
			starter, ProcessIo.Deadline.after(timeoutMs, TimeUnit.MILLISECONDS));
	}

	@Test
	void publishesOnlyCompletedAudioAndReportsProgress() throws Exception {
		var progress = new ArrayList<Integer>();
		var result = convert(path -> {
			Files.writeString(path, "encoded");
			return stub("success");
		}, null, (message, percent) -> progress.add(percent), 5000);
		var success = assertInstanceOf(FfmpegTranscodeOutcome.Success.class, result);
		assertEquals("encoded", Files.readString(success.outputPath()));
		assertEquals(List.of(4, 50), progress);
	}

	@Test
	@Timeout(15)
	void failuresRemovePartialFilesAndPreserveLateConflicts() throws Exception {
		for (String mode : List.of("hang", "overflow", "flood", "fail", "startup", "empty", "conflict")) {
			var result = convert(path -> {
				if (!mode.equals("empty")) Files.writeString(path, "partial");
				if (mode.equals("startup")) throw new IOException("startup");
				if (mode.equals("conflict")) Files.writeString(tempDir.resolve("track.mp3"), "existing");
				return stub(mode);
			}, null, null, mode.equals("hang") ? 300 : 5000);
			var failure = assertInstanceOf(FfmpegTranscodeOutcome.Failure.class, result, mode);
			if (mode.equals("hang")) assertTrue(failure.message().contains("超时"));
			try (var files = Files.list(tempDir)) {
				assertEquals(mode.equals("conflict") ? 1L : 0L, files.count(), mode);
			}
		}
		assertEquals("existing", Files.readString(tempDir.resolve("track.mp3")));
	}

	@Test
	@Timeout(10)
	void cancellationDuringProcessStartupCleansPartialFile() throws Exception {
		var control = new AudioConversionCancelControl();
		var result = convert(path -> {
			Files.writeString(path, "partial");
			Process child = stub("hang");
			control.cancel();
			return child;
		}, control, null, 5000);
		assertTrue(assertInstanceOf(FfmpegTranscodeOutcome.Failure.class, result).message().contains("取消"));
		try (var files = Files.list(tempDir)) {
			assertEquals(0L, files.count());
		}
	}

	@Test
	@Timeout(10)
	void interruptedWorkerPreservesInterruptAndCleansOutput() throws Exception {
		try {
			var result = convert(path -> {
				Files.writeString(path, "partial");
				Process child = stub("hang");
				Thread.currentThread().interrupt();
				return child;
			}, null, null, 5000);
			assertTrue(Thread.currentThread().isInterrupted());
			assertTrue(assertInstanceOf(FfmpegTranscodeOutcome.Failure.class, result).message().contains("取消"));
		} finally {
			Thread.interrupted();
		}
		try (var files = Files.list(tempDir)) {
			assertEquals(0L, files.count());
		}
	}
}
