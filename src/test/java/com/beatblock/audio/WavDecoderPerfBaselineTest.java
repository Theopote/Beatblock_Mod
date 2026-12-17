package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Audio Patch BB-447: multi-minute PCM decode baseline (structural, not flaky ms asserts).
 */
class WavDecoderPerfBaselineTest {

	private static final Logger LOGGER = LoggerFactory.getLogger(WavDecoderPerfBaselineTest.class);

	private static final int SAMPLE_RATE = 44_100;
	private static final int DURATION_SECONDS = 180; // 3 minutes
	private static final int FRAMES = SAMPLE_RATE * DURATION_SECONDS;

	@TempDir
	Path tmp;

	@Test
	void threeMinuteMonoPcmDecodesWithBatchedReads() throws Exception {
		Path wav = tmp.resolve("three-min.wav");
		writeSilentMonoWavStreaming(wav, SAMPLE_RATE, FRAMES);

		WavDecoder.DecodeMetrics metrics = WavDecoder.decodePcmWaveFileMetrics(wav);
		assertNotNull(metrics);
		assertEquals(FRAMES, metrics.sampleCount());
		assertEquals(SAMPLE_RATE, metrics.sampleRate());
		assertEquals(DURATION_SECONDS, metrics.durationSeconds(), 0.05);
		assertEquals((long) FRAMES * 4L, metrics.theoreticalHeapBytes());

		// 64 KiB / 2 bytes/frame ≈ 32768 frames/batch → ~243 batches for 3 min; must be ≪ frames.
		assertTrue(
			metrics.bufferBatches() < metrics.sampleCount() / 1000,
			() -> "expected batched reads, got batches=" + metrics.bufferBatches()
				+ " frames=" + metrics.sampleCount()
		);
		assertTrue(metrics.bufferBatches() > 0);

		LOGGER.info(
			"WavDecoderPerfBaseline: millis={} samples={} duration={}s batches={} heapBytes={}",
			metrics.decodeMillis(),
			metrics.sampleCount(),
			metrics.durationSeconds(),
			metrics.bufferBatches(),
			metrics.theoreticalHeapBytes()
		);
	}

	/** Stream-write a silent PCM WAV without holding the full payload on the Java heap twice. */
	private static void writeSilentMonoWavStreaming(Path out, int sampleRate, int frames) throws Exception {
		int dataBytes = frames * 2;
		try (FileChannel ch = FileChannel.open(
			out,
			StandardOpenOption.CREATE,
			StandardOpenOption.TRUNCATE_EXISTING,
			StandardOpenOption.WRITE
		)) {
			ByteBuffer hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
			hdr.put("RIFF".getBytes(StandardCharsets.US_ASCII));
			hdr.putInt(36 + dataBytes);
			hdr.put("WAVE".getBytes(StandardCharsets.US_ASCII));
			hdr.put("fmt ".getBytes(StandardCharsets.US_ASCII));
			hdr.putInt(16);
			hdr.putShort((short) 1);
			hdr.putShort((short) 1);
			hdr.putInt(sampleRate);
			hdr.putInt(sampleRate * 2);
			hdr.putShort((short) 2);
			hdr.putShort((short) 16);
			hdr.put("data".getBytes(StandardCharsets.US_ASCII));
			hdr.putInt(dataBytes);
			hdr.flip();
			while (hdr.hasRemaining()) {
				ch.write(hdr);
			}

			byte[] zeroChunk = new byte[64 * 1024];
			ByteBuffer z = ByteBuffer.wrap(zeroChunk);
			int remaining = dataBytes;
			while (remaining > 0) {
				int n = Math.min(remaining, zeroChunk.length);
				z.clear();
				z.limit(n);
				while (z.hasRemaining()) {
					ch.write(z);
				}
				remaining -= n;
			}
		}
	}
}
