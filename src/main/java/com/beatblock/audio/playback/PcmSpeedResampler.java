package com.beatblock.audio.playback;

import javax.sound.sampled.AudioFormat;

/**
 * Pure-Java linear-interpolation PCM speed resampler for {@link StreamMusicBackend}.
 * <p>
 * Supports 16-bit signed little-endian PCM (the canonical decoded format across BeatBlock)
 * and 8-bit PCM across any channel count. Tracks fractional source frame cursors so audio
 * playback speed stays strictly synchronized with timeline timestamps.
 */
public final class PcmSpeedResampler {

	public static final double MIN_SPEED = 0.25;
	public static final double MAX_SPEED = 4.0;
	private static final double UNITY_EPS = 1e-4;

	private PcmSpeedResampler() {}

	public static double clampSpeed(double speed) {
		if (!Double.isFinite(speed)) {
			return 1.0;
		}
		return Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
	}

	public static boolean isUnitySpeed(double speed) {
		return Math.abs(clampSpeed(speed) - 1.0) <= UNITY_EPS;
	}

	public record ResampleResult(int outputBytesWritten, double nextSourceFrame) {}

	/**
	 * Resamples PCM starting at {@code sourceFrameCursor} into {@code outBuf} at {@code speed}.
	 *
	 * @param src               source PCM bytes
	 * @param format            source PCM format
	 * @param sourceFrameCursor fractional source frame index to start reading from
	 * @param speed             playback speed multiplier in [{@value #MIN_SPEED}, {@value #MAX_SPEED}]
	 * @param outBuf            destination buffer (bytes written will be a multiple of frameSize)
	 * @return bytes written into {@code outBuf} and the updated fractional source frame cursor
	 */
	public static ResampleResult resample(
		byte[] src,
		AudioFormat format,
		double sourceFrameCursor,
		double speed,
		byte[] outBuf
	) {
		if (src == null || src.length == 0 || format == null || outBuf == null || outBuf.length == 0) {
			return new ResampleResult(0, sourceFrameCursor);
		}
		int frameSize = Math.max(1, format.getFrameSize());
		int totalSrcFrames = src.length / frameSize;
		if (totalSrcFrames <= 0 || sourceFrameCursor >= totalSrcFrames) {
			return new ResampleResult(0, totalSrcFrames);
		}

		double clampedSpeed = clampSpeed(speed);
		int maxOutFrames = outBuf.length / frameSize;
		if (maxOutFrames <= 0) {
			return new ResampleResult(0, sourceFrameCursor);
		}

		int channels = Math.max(1, format.getChannels());
		int sampleBits = format.getSampleSizeInBits();
		boolean bigEndian = format.isBigEndian();
		boolean signed = format.getEncoding() == AudioFormat.Encoding.PCM_SIGNED;

		if (isUnitySpeed(clampedSpeed)) {
			int startFrame = Math.max(0, (int) Math.floor(sourceFrameCursor));
			int framesAvailable = Math.max(0, totalSrcFrames - startFrame);
			int framesToCopy = Math.min(maxOutFrames, framesAvailable);
			int bytesToCopy = framesToCopy * frameSize;
			if (bytesToCopy > 0) {
				System.arraycopy(src, startFrame * frameSize, outBuf, 0, bytesToCopy);
			}
			return new ResampleResult(bytesToCopy, startFrame + framesToCopy);
		}

		double cursor = Math.max(0.0, sourceFrameCursor);
		int outFrames = 0;
		int outOffset = 0;

		if (sampleBits == 16 && signed && frameSize == channels * 2) {
			while (outFrames < maxOutFrames && cursor < totalSrcFrames) {
				int idx0 = (int) cursor;
				int idx1 = Math.min(idx0 + 1, totalSrcFrames - 1);
				double frac = cursor - idx0;
				int base0 = idx0 * frameSize;
				int base1 = idx1 * frameSize;

				for (int ch = 0; ch < channels; ch++) {
					int off0 = base0 + ch * 2;
					int off1 = base1 + ch * 2;
					short s0 = readInt16(src, off0, bigEndian);
					short s1 = readInt16(src, off1, bigEndian);
					int interp = (int) Math.round(s0 + (s1 - s0) * frac);
					if (interp > Short.MAX_VALUE) interp = Short.MAX_VALUE;
					else if (interp < Short.MIN_VALUE) interp = Short.MIN_VALUE;
					writeInt16(outBuf, outOffset + ch * 2, (short) interp, bigEndian);
				}

				outOffset += frameSize;
				outFrames++;
				cursor += clampedSpeed;
			}
			return new ResampleResult(outOffset, Math.min(cursor, totalSrcFrames));
		}

		// Nearest-frame fallback for 8-bit or uncommon PCM layouts
		while (outFrames < maxOutFrames && cursor < totalSrcFrames) {
			int idx = Math.min((int) cursor, totalSrcFrames - 1);
			System.arraycopy(src, idx * frameSize, outBuf, outOffset, frameSize);
			outOffset += frameSize;
			outFrames++;
			cursor += clampedSpeed;
		}
		return new ResampleResult(outOffset, Math.min(cursor, totalSrcFrames));
	}

	private static short readInt16(byte[] buf, int offset, boolean bigEndian) {
		if (bigEndian) {
			return (short) (((buf[offset] & 0xFF) << 8) | (buf[offset + 1] & 0xFF));
		}
		return (short) ((buf[offset] & 0xFF) | ((buf[offset + 1] & 0xFF) << 8));
	}

	private static void writeInt16(byte[] buf, int offset, short value, boolean bigEndian) {
		if (bigEndian) {
			buf[offset] = (byte) ((value >> 8) & 0xFF);
			buf[offset + 1] = (byte) (value & 0xFF);
		} else {
			buf[offset] = (byte) (value & 0xFF);
			buf[offset + 1] = (byte) ((value >> 8) & 0xFF);
		}
	}
}
