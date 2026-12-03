package com.beatblock.audio.playback;

import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PcmSpeedResamplerTest {

	private static final AudioFormat STEREO_16_LE =
		new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 44100f, 16, 2, 4, 44100f, false);
	private static final AudioFormat MONO_16_LE =
		new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 44100f, 16, 1, 2, 44100f, false);

	@Test
	void clampSpeedBoundsAndHandlesNonFiniteValues() {
		assertEquals(0.25, PcmSpeedResampler.clampSpeed(0.01), 1e-9);
		assertEquals(4.0, PcmSpeedResampler.clampSpeed(9.5), 1e-9);
		assertEquals(1.0, PcmSpeedResampler.clampSpeed(Double.NaN), 1e-9);
		assertEquals(1.0, PcmSpeedResampler.clampSpeed(Double.POSITIVE_INFINITY), 1e-9);
		assertTrue(PcmSpeedResampler.isUnitySpeed(1.0));
		assertFalse(PcmSpeedResampler.isUnitySpeed(0.5));
		assertFalse(PcmSpeedResampler.isUnitySpeed(2.0));
	}

	@Test
	void halfSpeedInterpolatesLinearlyAndAdvancesCursorByHalfFrame() {
		// 4 mono 16-bit samples: 0, 1000, 2000, 3000
		byte[] src = encodeInt16Le(new short[]{0, 1000, 2000, 3000});
		byte[] out = new byte[12]; // 6 output frames

		var res = PcmSpeedResampler.resample(src, MONO_16_LE, 0.0, 0.5, out);

		assertEquals(12, res.outputBytesWritten());
		assertEquals(3.0, res.nextSourceFrame(), 1e-6);
		short[] samples = decodeInt16Le(out, res.outputBytesWritten());
		assertEquals(0, samples[0]);
		assertEquals(500, samples[1]);
		assertEquals(1000, samples[2]);
		assertEquals(1500, samples[3]);
		assertEquals(2000, samples[4]);
		assertEquals(2500, samples[5]);
	}

	@Test
	void doubleSpeedConsumesSourceAt2xRateAndPreservesStereoChannels() {
		// 6 stereo frames: L = i*100, R = -i*100
		short[] interleaved = new short[12];
		for (int i = 0; i < 6; i++) {
			interleaved[i * 2] = (short) (i * 100);
			interleaved[i * 2 + 1] = (short) (-i * 100);
		}
		byte[] src = encodeInt16Le(interleaved);
		byte[] out = new byte[12]; // 3 stereo frames

		var res = PcmSpeedResampler.resample(src, STEREO_16_LE, 0.0, 2.0, out);

		assertEquals(12, res.outputBytesWritten());
		assertEquals(6.0, res.nextSourceFrame(), 1e-6);
		short[] decoded = decodeInt16Le(out, res.outputBytesWritten());
		assertEquals(0, decoded[0]);
		assertEquals(0, decoded[1]);
		assertEquals(200, decoded[2]);
		assertEquals(-200, decoded[3]);
		assertEquals(400, decoded[4]);
		assertEquals(-400, decoded[5]);
	}

	@Test
	void multiChunkStreamingReachesExactEndAt15xSpeed() {
		int totalFrames = 100;
		short[] srcSamples = new short[totalFrames];
		for (int i = 0; i < totalFrames; i++) {
			srcSamples[i] = (short) (i * 10);
		}
		byte[] src = encodeInt16Le(srcSamples);
		byte[] chunk = new byte[16]; // 8 frames per chunk

		double cursor = 0.0;
		int totalOutFrames = 0;
		while (cursor < totalFrames) {
			var res = PcmSpeedResampler.resample(src, MONO_16_LE, cursor, 1.5, chunk);
			if (res.outputBytesWritten() == 0) break;
			totalOutFrames += res.outputBytesWritten() / 2;
			cursor = res.nextSourceFrame();
		}

		// 100 source frames at 1.5x should produce ceil(100 / 1.5) = 67 output frames
		assertEquals(67, totalOutFrames);
		assertEquals(totalFrames, cursor, 1e-6);
	}

	private static byte[] encodeInt16Le(short[] samples) {
		ByteBuffer buf = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
		for (short s : samples) {
			buf.putShort(s);
		}
		return buf.array();
	}

	private static short[] decodeInt16Le(byte[] bytes, int length) {
		ByteBuffer buf = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN);
		short[] out = new short[length / 2];
		for (int i = 0; i < out.length; i++) {
			out[i] = buf.getShort();
		}
		return out;
	}
}
