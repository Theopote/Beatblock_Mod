package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-440/441 + Audio Patch BB-447～450: memory gates, RIFF bounds, batched decode, no silent truncate.
 */
class WavDecoderSafetyTest {

	@TempDir
	Path tmp;

	@Test
	void validSmallPcmWaveDecodesWithExpectedDuration() throws Exception {
		Path wav = tmp.resolve("ok.wav");
		writePcmWav(wav, 44100, 1, shorts((short) 0, 44100));
		DecodedAudio audio = WavDecoder.decodePcmWaveFileForTest(wav);
		assertNotNull(audio);
		assertEquals(44100, audio.getSampleRate());
		assertEquals(44100, audio.getSampleCount());
		assertEquals(1.0, audio.getDurationSeconds(), 1e-3);
	}

	@Test
	void ae34CommittedWaveStillDecodes() {
		Path wav = Paths.get("src/test/resources/portable/ae34/AE34-Spatial-Wave/spatial-wave.wav");
		assertTrue(Files.isRegularFile(wav));
		DecodedAudio audio = WavDecoder.loadFromPath(wav.toAbsolutePath().toString());
		assertNotNull(audio);
		assertEquals(20.0, audio.getDurationSeconds(), 0.15);
		assertTrue(audio.getSampleRate() >= 8000);
		assertTrue(audio.getSampleCount() > 0);
	}

	@Test
	void claimedHugeDataChunkIsRejectedWithoutReadAllBytes() throws Exception {
		Path wav = tmp.resolve("huge-claim.wav");
		ByteBuffer bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
		bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(36);
		bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(16);
		bb.putShort((short) 1);
		bb.putShort((short) 1);
		bb.putInt(44100);
		bb.putInt(88200);
		bb.putShort((short) 2);
		bb.putShort((short) 16);
		bb.put("data".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(600 * 1024 * 1024);
		Files.write(wav, bb.array());
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
		assertNull(WavDecoder.loadFromPath(wav.toAbsolutePath().toString()));
	}

	@Test
	void corruptRiffRejected() throws Exception {
		Path wav = tmp.resolve("bad.wav");
		Files.writeString(wav, "NOT_A_WAV_FILE");
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
		assertNull(WavDecoder.loadFromPath(wav.toAbsolutePath().toString()));
	}

	@Test
	void nonAlignedDataChunkRejected() throws Exception {
		Path wav = tmp.resolve("odd.wav");
		ByteBuffer bb = ByteBuffer.allocate(47).order(ByteOrder.LITTLE_ENDIAN);
		bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(39);
		bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(16);
		bb.putShort((short) 1);
		bb.putShort((short) 1);
		bb.putInt(44100);
		bb.putInt(88200);
		bb.putShort((short) 2);
		bb.putShort((short) 16);
		bb.put("data".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(3);
		bb.put((byte) 0);
		bb.put((byte) 0);
		bb.put((byte) 0);
		Files.write(wav, Arrays.copyOf(bb.array(), bb.position()));
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
	}

	@Test
	void fileSizeGateRejectsWithTightLimits() throws Exception {
		Path wav = tmp.resolve("gate.wav");
		writePcmWav(wav, 44100, 1, shorts((short) 0, 100));
		long size = Files.size(wav);
		WavDecoder.DecodeLimits tight = new WavDecoder.DecodeLimits(
			size - 1,
			WavDecoder.MAX_PCM_BYTES,
			WavDecoder.MAX_DECODE_HEAP_BYTES
		);
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav, tight));
		assertNull(WavDecoder.loadFromPath(wav.toAbsolutePath().toString(), tight));
	}

	@Test
	void pcmPayloadOversizeRejectedUnderTightPcmCap() throws Exception {
		Path wav = tmp.resolve("pcm-cap.wav");
		// Valid tiny WAV; cap pcm below actual dataBytes so gate fires without huge allocation.
		writePcmWav(wav, 44100, 1, shorts((short) 100, 64));
		WavDecoder.DecodeLimits tight = new WavDecoder.DecodeLimits(
			WavDecoder.MAX_FILE_BYTES,
			100, // data is 128 bytes
			WavDecoder.MAX_DECODE_HEAP_BYTES
		);
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav, tight));
	}

	@Test
	void javaSoundDeclaredFrameCountOversizeRejected() throws Exception {
		byte[] pcm = new byte[8]; // 4 frames mono 16-bit
		AudioFormat format = new AudioFormat(44100f, 16, 1, true, false);
		AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(pcm), format, 4);
		WavDecoder.DecodeLimits tight = new WavDecoder.DecodeLimits(
			WavDecoder.MAX_FILE_BYTES,
			4, // pcmBytes would be 8
			WavDecoder.MAX_DECODE_HEAP_BYTES
		);
		assertNull(WavDecoder.decodeToMonoFloat(ais, tight));
	}

	@Test
	void javaSoundShortReadRejected() throws Exception {
		byte[] pcm = new byte[4]; // only 2 frames worth
		AudioFormat format = new AudioFormat(44100f, 16, 1, true, false);
		AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(pcm), format, 8);
		assertNull(WavDecoder.decodeToMonoFloat(ais));
	}

	@Test
	void riffEndExceedingFileRejected() throws Exception {
		Path wav = tmp.resolve("riff-over.wav");
		ByteBuffer bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
		bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(1_000_000); // claims far past actual file
		bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(16);
		bb.putShort((short) 1);
		bb.putShort((short) 1);
		bb.putInt(44100);
		bb.putInt(88200);
		bb.putShort((short) 2);
		bb.putShort((short) 16);
		bb.put("data".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(0);
		Files.write(wav, bb.array());
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
	}

	@Test
	void chunkPastRiffEndRejected() throws Exception {
		Path wav = tmp.resolve("chunk-past.wav");
		// riffSize says container ends before the claimed data payload finishes
		ByteBuffer bb = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
		bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(28); // riffEnd = 36 — only covers through fmt, not a large data claim
		bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(16);
		bb.putShort((short) 1);
		bb.putShort((short) 1);
		bb.putInt(44100);
		bb.putInt(88200);
		bb.putShort((short) 2);
		bb.putShort((short) 16);
		// Append a data chunk header that would start at 36; chunkSize pushes past riffEnd=36
		bb.put("data".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(10);
		Files.write(wav, Arrays.copyOf(bb.array(), bb.position()));
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
	}

	@Test
	void oddSizedJunkChunkPaddingStillDecodes() throws Exception {
		Path wav = tmp.resolve("pad.wav");
		short[] samples = {(short) 1000, (short) -1000, (short) 500};
		writePcmWavWithOddJunkChunk(wav, 44100, samples);
		DecodedAudio audio = WavDecoder.decodePcmWaveFileForTest(wav);
		assertNotNull(audio);
		assertEquals(3, audio.getSampleCount());
		assertEquals(1000 / 32768f, audio.getSamples()[0], 1e-5);
		assertEquals(-1000 / 32768f, audio.getSamples()[1], 1e-5);
		assertEquals(500 / 32768f, audio.getSamples()[2], 1e-5);
	}

	@Test
	void nonZeroMonoSamplesDecodeCorrectly() throws Exception {
		Path wav = tmp.resolve("mono-nz.wav");
		short[] samples = {(short) 16384, (short) -16384, (short) 0, (short) 8192};
		writePcmWav(wav, 22050, 1, samples);
		DecodedAudio audio = WavDecoder.decodePcmWaveFileForTest(wav);
		assertNotNull(audio);
		assertEquals(4, audio.getSampleCount());
		assertEquals(0.5f, audio.getSamples()[0], 1e-5);
		assertEquals(-0.5f, audio.getSamples()[1], 1e-5);
		assertEquals(0f, audio.getSamples()[2], 1e-5);
		assertEquals(0.25f, audio.getSamples()[3], 1e-5);
	}

	@Test
	void stereoAveragesToMono() throws Exception {
		Path wav = tmp.resolve("stereo.wav");
		// interleaved L,R per frame
		short[] interleaved = {
			(short) 10000, (short) 20000,
			(short) -8000, (short) 8000
		};
		writePcmWav(wav, 44100, 2, interleaved);
		DecodedAudio audio = WavDecoder.decodePcmWaveFileForTest(wav);
		assertNotNull(audio);
		assertEquals(2, audio.getSampleCount());
		float expected0 = ((10000 / 32768f) + (20000 / 32768f)) / 2f;
		float expected1 = ((-8000 / 32768f) + (8000 / 32768f)) / 2f;
		assertEquals(expected0, audio.getSamples()[0], 1e-5);
		assertEquals(expected1, audio.getSamples()[1], 1e-5);
	}

	@Test
	void truncatedDataChunkShortReadRejected() throws Exception {
		Path wav = tmp.resolve("short-data.wav");
		// RIFF container claims room for 8 data bytes, but file only contains 4.
		ByteBuffer bb = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
		bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(44); // riffEnd = 52 (header + claimed data)
		bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(16);
		bb.putShort((short) 1);
		bb.putShort((short) 1);
		bb.putInt(44100);
		bb.putInt(88200);
		bb.putShort((short) 2);
		bb.putShort((short) 16);
		bb.put("data".getBytes(StandardCharsets.US_ASCII));
		bb.putInt(8); // claims 4 frames
		bb.putShort((short) 1);
		bb.putShort((short) 2); // only 4 bytes follow → EOF on batch read
		Files.write(wav, Arrays.copyOf(bb.array(), bb.position()));
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
	}

	private static short[] shorts(short value, int count) {
		short[] out = new short[count];
		Arrays.fill(out, value);
		return out;
	}

	private static void writePcmWav(Path out, int sampleRate, int channels, short[] interleaved) throws Exception {
		int frames = interleaved.length / channels;
		int blockAlign = channels * 2;
		int dataBytes = frames * blockAlign;
		ByteBuffer file = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
		file.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		file.putInt(36 + dataBytes);
		file.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		file.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		file.putInt(16);
		file.putShort((short) 1);
		file.putShort((short) channels);
		file.putInt(sampleRate);
		file.putInt(sampleRate * blockAlign);
		file.putShort((short) blockAlign);
		file.putShort((short) 16);
		file.put("data".getBytes(StandardCharsets.US_ASCII));
		file.putInt(dataBytes);
		for (short s : interleaved) {
			file.putShort(s);
		}
		Files.write(out, file.array());
	}

	/** Insert odd-sized junk chunk (5 bytes + pad) between fmt and data. */
	private static void writePcmWavWithOddJunkChunk(Path out, int sampleRate, short[] monoSamples) throws Exception {
		int dataBytes = monoSamples.length * 2;
		int junkSize = 5;
		int junkPadded = junkSize + 1; // RIFF pad
		int riffSize = 4 + (8 + 16) + (8 + junkPadded) + (8 + dataBytes);
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		ByteBuffer hdr = ByteBuffer.allocate(12 + 8 + 16 + 8 + junkPadded + 8).order(ByteOrder.LITTLE_ENDIAN);
		hdr.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		hdr.putInt(riffSize);
		hdr.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		hdr.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		hdr.putInt(16);
		hdr.putShort((short) 1);
		hdr.putShort((short) 1);
		hdr.putInt(sampleRate);
		hdr.putInt(sampleRate * 2);
		hdr.putShort((short) 2);
		hdr.putShort((short) 16);
		hdr.put("JUNK".getBytes(StandardCharsets.US_ASCII));
		hdr.putInt(junkSize);
		hdr.put(new byte[] {1, 2, 3, 4, 5});
		hdr.put((byte) 0); // pad
		hdr.put("data".getBytes(StandardCharsets.US_ASCII));
		hdr.putInt(dataBytes);
		bos.write(Arrays.copyOf(hdr.array(), hdr.position()));
		ByteBuffer pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN);
		for (short s : monoSamples) {
			pcm.putShort(s);
		}
		bos.write(pcm.array());
		Files.write(out, bos.toByteArray());
	}
}
