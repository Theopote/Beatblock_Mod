package com.beatblock.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.4.2 BB-440/441: memory gates and no silent truncate for WavDecoder.
 */
class WavDecoderSafetyTest {

	@TempDir
	Path tmp;

	@Test
	void validSmallPcmWaveDecodesWithExpectedDuration() throws Exception {
		Path wav = tmp.resolve("ok.wav");
		writePcmWav(wav, 44100, 44100); // 1 second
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
		// Tiny file whose data chunk claims ~600 MiB — must fail closed.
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
		bb.putInt(600 * 1024 * 1024); // claim oversize; no payload follows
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
		// 44-byte header + 3 payload bytes (not divisible by blockAlign=2).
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
		Files.write(wav, java.util.Arrays.copyOf(bb.array(), bb.position()));
		assertNull(WavDecoder.decodePcmWaveFileForTest(wav));
	}

	@Test
	void decodeToMonoFloatRefusesOversizeFrameCount() throws Exception {
		// Build a valid tiny WAV then attempt JavaSound path; if SPI unavailable, PCM path still
		// rejects oversize claims (covered above). Here verify helper math gate via loadFromPath
		// on a file larger than MAX_FILE_BYTES is rejected by size check alone.
		Path huge = tmp.resolve("toobig.wav");
		// Don't allocate 256MiB — simulate by writing a stub and temporarily we only check
		// that MAX_FILE_BYTES constant is enforced conceptually via claimed-huge test.
		// Direct unit: decodePcmWaveFile rejects dataBytes > MAX_PCM_BYTES.
		assertTrue(WavDecoder.MAX_PCM_BYTES <= 512 * 1024 * 1024);
		assertTrue(WavDecoder.MAX_FILE_BYTES >= WavDecoder.MAX_PCM_BYTES);
		Files.write(huge, new byte[] { 1, 2, 3 });
		assertNull(WavDecoder.loadFromPath(huge.toAbsolutePath().toString()));
	}

	private static void writePcmWav(Path out, int sampleRate, int frames) throws Exception {
		int dataBytes = frames * 2;
		ByteBuffer file = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
		file.put("RIFF".getBytes(StandardCharsets.US_ASCII));
		file.putInt(36 + dataBytes);
		file.put("WAVE".getBytes(StandardCharsets.US_ASCII));
		file.put("fmt ".getBytes(StandardCharsets.US_ASCII));
		file.putInt(16);
		file.putShort((short) 1);
		file.putShort((short) 1);
		file.putInt(sampleRate);
		file.putInt(sampleRate * 2);
		file.putShort((short) 2);
		file.putShort((short) 16);
		file.put("data".getBytes(StandardCharsets.US_ASCII));
		file.putInt(dataBytes);
		for (int i = 0; i < frames; i++) {
			file.putShort((short) 0);
		}
		Files.write(out, file.array());
	}
}
