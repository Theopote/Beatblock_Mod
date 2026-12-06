package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AudioPreparationServiceCacheTest {

	@TempDir
	Path tempDir;

	private static final AudioFormat FORMAT = new AudioFormat(44_100f, 16, 2, true, false);

	@Test
	void enforcesLruByteBudgetAndEvictsEldest() throws Exception {
		Path a = Files.write(tempDir.resolve("a.wav"), new byte[]{1});
		Path b = Files.write(tempDir.resolve("b.wav"), new byte[]{2});
		Path c = Files.write(tempDir.resolve("c.wav"), new byte[]{3});

		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			Runnable::run,
			Runnable::run,
			path -> {
				decodes.incrementAndGet();
				return new PreparedAudio(path, new byte[400], FORMAT, 1.0, null);
			},
			true,
			8,
			1000L,
			true
		);

		assertNotNull(service.prepareBlocking(a.toString(), null));
		assertNotNull(service.prepareBlocking(b.toString(), null));
		assertEquals(2, service.cachedEntryCount());
		assertEquals(800L, service.cachedBytes());
		assertEquals(2, decodes.get());

		// Touch A so B becomes the least-recently-used entry
		assertNotNull(service.prepareBlocking(a.toString(), null));
		assertEquals(2, decodes.get(), "A should be served from cache");

		// Adding C (400B) exceeds 1000B budget -> evicts B, retains A + C (800B)
		assertNotNull(service.prepareBlocking(c.toString(), null));
		assertEquals(2, service.cachedEntryCount());
		assertEquals(800L, service.cachedBytes());
		assertEquals(3, decodes.get());

		// A is still cached; B was evicted and must re-decode
		assertNotNull(service.prepareBlocking(a.toString(), null));
		assertEquals(3, decodes.get());
		assertNotNull(service.prepareBlocking(b.toString(), null));
		assertEquals(4, decodes.get());

		service.clearCache();
		assertEquals(0, service.cachedEntryCount());
		assertEquals(0L, service.cachedBytes());
	}

	@Test
	void oversizedAudioBypassesCacheWithoutExceedingByteBudget() throws Exception {
		Path small = Files.write(tempDir.resolve("small.wav"), new byte[]{1});
		Path huge = Files.write(tempDir.resolve("huge.wav"), new byte[]{2});

		AudioPreparationService service = new AudioPreparationService(
			Runnable::run,
			Runnable::run,
			path -> {
				int size = AudioPathPolicy.sameFile(path, huge) ? 2048 : 256;
				return new PreparedAudio(path, new byte[size], FORMAT, 1.0, null);
			},
			true,
			8,
			1024L,
			true
		);

		assertNotNull(service.prepareBlocking(small.toString(), null));
		assertEquals(256L, service.cachedBytes());

		PreparedAudio oversized = service.prepareBlocking(huge.toString(), null);
		assertNotNull(oversized);
		assertEquals(2048, oversized.sizeBytes());
		assertEquals(1, service.cachedEntryCount());
		assertEquals(256L, service.cachedBytes(), "oversized track must not blow cache byte budget");
	}
}
