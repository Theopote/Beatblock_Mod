package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import java.io.ByteArrayInputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioPreparationServiceTest {

	@TempDir
	Path temp;

	@Test
	void cacheKeysDistinguishPathCase() throws Exception {
		Path upper = Files.writeString(temp.resolve("Song.wav"), "audio");
		Path lower = Files.writeString(temp.resolve("song.wav"), "audio");

		assertNotEquals(AudioPreparationService.cacheKey(upper),
			AudioPreparationService.cacheKey(lower));
	}

	@Test
	void interruptedJavaSoundDecodeStopsAndPreservesInterrupt() throws Exception {
		AudioFormat format = new AudioFormat(44_100f, 16, 1, true, false);
		try (AudioInputStream stream = new AudioInputStream(
			new ByteArrayInputStream(new byte[32]), format, 16)) {
			Thread.currentThread().interrupt();
			try {
				InterruptedIOException failure = assertThrows(InterruptedIOException.class,
					() -> AudioPreparationService.readAllBytes(stream));
				assertTrue(failure.getMessage().contains("中断"));
				assertTrue(Thread.currentThread().isInterrupted());
			} finally {
				Thread.interrupted();
			}
		}
	}
}
