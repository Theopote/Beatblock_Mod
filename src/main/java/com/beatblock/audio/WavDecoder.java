package com.beatblock.audio;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 从 WAV 文件或流解码为单声道 float[]（-1..1），供波形与频段分析使用。
 */
public final class WavDecoder {

	private static final Logger LOGGER = LoggerFactory.getLogger(WavDecoder.class);
	private static final int MAX_PCM_BYTES = 512 * 1024 * 1024;

	/**
	 * 从文件路径加载 WAV，返回解码后的音频；失败返回 null。
	 */
	public static @Nullable DecodedAudio loadFromPath(@Nullable String path) {
		if (path == null || path.isEmpty()) return null;
		Path p = Paths.get(path);
		if (!Files.isRegularFile(p)) {
			LOGGER.warn("BeatBlock: 非文件或不存在: {}", path);
			return null;
		}
		// Prefer stream + mark support: AudioSystem.getAudioInputStream(File) fails on some
		// JDKs / Fabric test classpaths for otherwise-valid PCM WAVs (BB-438).
		try (InputStream raw = Files.newInputStream(p);
			 InputStream in = raw.markSupported() ? raw : new java.io.BufferedInputStream(raw);
			 AudioInputStream ais = AudioSystem.getAudioInputStream(in)) {
			return decodeToMonoFloat(ais);
		} catch (Exception audioSystemFailure) {
			// Fabric/Loom test classpaths often lack JavaSound SPI; parse standard PCM RIFF directly.
			try {
				DecodedAudio pcm = decodePcmWaveFile(p);
				if (pcm != null) {
					LOGGER.debug(
						"BeatBlock: PCM RIFF fallback decoded {} after AudioSystem: {}",
						p.getFileName(), audioSystemFailure.toString());
					return pcm;
				}
			} catch (Exception fallbackFailure) {
				LOGGER.warn("BeatBlock: PCM RIFF fallback failed: {}", path, fallbackFailure);
			}
			LOGGER.warn("BeatBlock: 无法加载 WAV: {}", path, audioSystemFailure);
			return null;
		}
	}

	/**
	 * 从 InputStream 加载 WAV（例如资源流），返回解码后的音频；失败返回 null。
	 */
	public static @Nullable DecodedAudio loadFromStream(@Nullable InputStream in) {
		if (in == null) return null;
		try (AudioInputStream ais = AudioSystem.getAudioInputStream(in)) {
			return decodeToMonoFloat(ais);
		} catch (Exception e) {
			LOGGER.warn("BeatBlock: 无法从流解码 WAV", e);
			return null;
		}
	}

	/**
	 * BB-438: decode canonical little-endian PCM WAVE (fmt + data chunks) without JavaSound SPI.
	 */
	static @Nullable DecodedAudio decodePcmWaveFile(Path path) throws IOException {
		byte[] file = Files.readAllBytes(path);
		if (file.length < 44) return null;
		ByteBuffer bb = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
		if (!"RIFF".equals(readFourCc(bb))) return null;
		bb.getInt(); // riff size
		if (!"WAVE".equals(readFourCc(bb))) return null;

		int audioFormat = -1;
		int channels = -1;
		int sampleRate = -1;
		int bits = -1;
		int dataOffset = -1;
		int dataBytes = -1;

		while (bb.remaining() >= 8) {
			String chunkId = readFourCc(bb);
			int chunkSize = bb.getInt();
			if (chunkSize < 0 || chunkSize > bb.remaining()) {
				return null;
			}
			int chunkStart = bb.position();
			if ("fmt ".equals(chunkId)) {
				if (chunkSize < 16) return null;
				audioFormat = bb.getShort() & 0xFFFF;
				channels = bb.getShort() & 0xFFFF;
				sampleRate = bb.getInt();
				bb.getInt(); // byte rate
				bb.getShort(); // block align
				bits = bb.getShort() & 0xFFFF;
			} else if ("data".equals(chunkId)) {
				dataOffset = chunkStart;
				dataBytes = chunkSize;
				break;
			}
			bb.position(chunkStart + chunkSize + (chunkSize & 1)); // word-align
		}

		if (audioFormat != 1 || channels < 1 || sampleRate < 1 || bits != 16 || dataOffset < 0 || dataBytes < 2) {
			return null;
		}
		if (dataBytes > MAX_PCM_BYTES) {
			LOGGER.warn("BeatBlock: PCM data too large: {}", dataBytes);
			return null;
		}
		int frameSize = channels * 2;
		int frames = dataBytes / frameSize;
		if (frames <= 0 || frames > 60L * 60L * sampleRate) {
			return null;
		}
		ByteBuffer pcm = ByteBuffer.wrap(file, dataOffset, frames * frameSize).order(ByteOrder.LITTLE_ENDIAN);
		float[] mono = new float[frames];
		for (int i = 0; i < frames; i++) {
			float sum = 0f;
			for (int c = 0; c < channels; c++) {
				sum += pcm.getShort() / 32768f;
			}
			mono[i] = sum / channels;
		}
		return new DecodedAudio(mono, sampleRate, frames / (double) sampleRate);
	}

	private static String readFourCc(ByteBuffer bb) {
		byte[] four = new byte[4];
		bb.get(four);
		return new String(four, StandardCharsets.US_ASCII);
	}

	private static @Nullable DecodedAudio decodeToMonoFloat(AudioInputStream ais) throws IOException {
		AudioFormat fmt = ais.getFormat();
		int sampleRate = (int) fmt.getSampleRate();
		int channels = fmt.getChannels();
		int bits = fmt.getSampleSizeInBits();
		boolean bigEndian = fmt.isBigEndian();

		long frameCount = ais.getFrameLength();
		if (frameCount <= 0 || frameCount > 60 * 60 * sampleRate) {
			LOGGER.warn("BeatBlock: 无效或过长的帧数: {}", frameCount);
			return null;
		}
		int bytesPerFrame = fmt.getFrameSize();
		byte[] raw = new byte[(int) Math.min(frameCount * bytesPerFrame, MAX_PCM_BYTES)];
		int totalRead = 0;
		int r;
		while (totalRead < raw.length && (r = ais.read(raw, totalRead, raw.length - totalRead)) != -1) {
			totalRead += r;
		}
		int frames = totalRead / bytesPerFrame;
		float[] mono = new float[frames];
		ByteBuffer bb = ByteBuffer.wrap(raw, 0, totalRead).order(bigEndian ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);

		for (int i = 0; i < frames; i++) {
			float sample = 0;
			for (int c = 0; c < channels; c++) {
				if (bits == 16) {
					sample += bb.getShort() / 32768f;
				} else if (bits == 24) {
					int b0 = bb.get() & 0xFF;
					int b1 = bb.get() & 0xFF;
					int b2 = bb.get() & 0xFF;
					int s = bigEndian ? (b0 << 16) | (b1 << 8) | b2 : (b2 << 16) | (b1 << 8) | b0;
					if ((s & 0x800000) != 0) s |= 0xFF000000;
					sample += (s / 8388608f);
				} else if (bits == 32 && fmt.getEncoding() == AudioFormat.Encoding.PCM_SIGNED) {
					sample += bb.getInt() / 2147483648f;
				} else {
					bb.position(bb.position() + (bits / 8));
				}
			}
			mono[i] = (channels > 0) ? (sample / channels) : 0;
		}
		double durationSeconds = frames / (double) sampleRate;
		return new DecodedAudio(mono, sampleRate, durationSeconds);
	}
}
