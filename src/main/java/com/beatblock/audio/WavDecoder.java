package com.beatblock.audio;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * 从 WAV 文件或流解码为单声道 float[]（-1..1），供波形与频段分析使用。
 * <p>
 * AE.3.4.2 BB-440/441: reject oversize before allocation; never silently truncate;
 * PCM RIFF fallback streams chunks (no {@code Files.readAllBytes} of unbounded files).
 */
public final class WavDecoder {

	private static final Logger LOGGER = LoggerFactory.getLogger(WavDecoder.class);
	/** Raw PCM payload cap (aligned with AudioDecoder / preparation services). */
	static final int MAX_PCM_BYTES = 256 * 1024 * 1024;
	/** File size gate before opening a decode path. */
	static final long MAX_FILE_BYTES = MAX_PCM_BYTES + 64L * 1024L;
	/** Peak heap while decoding (raw PCM buffer + float[] mono). */
	static final long MAX_DECODE_HEAP_BYTES = MAX_PCM_BYTES + (long) MAX_PCM_BYTES * 2L;
	private static final long MAX_DURATION_SECONDS = 60L * 60L;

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
		try {
			long fileSize = Files.size(p);
			if (fileSize > MAX_FILE_BYTES) {
				LOGGER.warn("BeatBlock: WAV 文件过大 ({} bytes > {}): {}", fileSize, MAX_FILE_BYTES, path);
				return null;
			}
		} catch (IOException ex) {
			LOGGER.warn("BeatBlock: 无法读取 WAV 大小: {}", path, ex);
			return null;
		}

		// Prefer stream + mark support: AudioSystem.getAudioInputStream(File) fails on some
		// JDKs / Fabric test classpaths for otherwise-valid PCM WAVs (BB-438).
		try (InputStream raw = Files.newInputStream(p);
			 InputStream in = raw.markSupported() ? raw : new BufferedInputStream(raw);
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
	 * BB-440: stream canonical little-endian PCM WAVE without loading the whole file first.
	 */
	static @Nullable DecodedAudio decodePcmWaveFile(Path path) throws IOException {
		long fileSize = Files.size(path);
		if (fileSize < 44L || fileSize > MAX_FILE_BYTES) {
			LOGGER.warn("BeatBlock: PCM RIFF file size rejected: {}", fileSize);
			return null;
		}

		try (SeekableByteChannel channel = Files.newByteChannel(path, StandardOpenOption.READ)) {
			ByteBuffer hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
			if (channel.read(hdr) != 12) return null;
			hdr.flip();
			if (!"RIFF".equals(fourCc(hdr)) ) return null;
			long riffSize = Integer.toUnsignedLong(hdr.getInt());
			if (!"WAVE".equals(fourCc(hdr))) return null;
			// RIFF size is bytes after the size field; file should be at least 8 + riffSize.
			if (riffSize + 8L > fileSize + 8L) {
				// Allow minor padding; reject clearly impossible claims.
				if (riffSize > fileSize) {
					LOGGER.warn("BeatBlock: RIFF size exceeds file: riff={} file={}", riffSize, fileSize);
					return null;
				}
			}

			int audioFormat = -1;
			int channels = -1;
			int sampleRate = -1;
			int bits = -1;
			int blockAlign = -1;
			long dataOffset = -1;
			long dataBytes = -1;

			ByteBuffer chunkHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
			while (channel.position() + 8 <= fileSize) {
				chunkHdr.clear();
				if (channel.read(chunkHdr) != 8) break;
				chunkHdr.flip();
				String chunkId = fourCc(chunkHdr);
				long chunkSize = Integer.toUnsignedLong(chunkHdr.getInt());
				long chunkDataPos = channel.position();
				if (chunkSize > fileSize - chunkDataPos) {
					LOGGER.warn("BeatBlock: chunk size out of bounds id={} size={}", chunkId, chunkSize);
					return null;
				}
				if ("fmt ".equals(chunkId)) {
					if (chunkSize < 16) return null;
					ByteBuffer fmt = ByteBuffer.allocate((int) Math.min(chunkSize, 64)).order(ByteOrder.LITTLE_ENDIAN);
					if (channel.read(fmt) != fmt.capacity()) return null;
					fmt.flip();
					audioFormat = fmt.getShort() & 0xFFFF;
					channels = fmt.getShort() & 0xFFFF;
					sampleRate = fmt.getInt();
					fmt.getInt(); // byte rate
					blockAlign = fmt.getShort() & 0xFFFF;
					bits = fmt.getShort() & 0xFFFF;
					channel.position(chunkDataPos + chunkSize + (chunkSize & 1L));
				} else if ("data".equals(chunkId)) {
					dataOffset = chunkDataPos;
					dataBytes = chunkSize;
					break;
				} else {
					channel.position(chunkDataPos + chunkSize + (chunkSize & 1L));
				}
			}

			if (audioFormat != 1 || channels < 1 || sampleRate < 1 || bits != 16
				|| blockAlign < 1 || dataOffset < 0 || dataBytes < 2) {
				return null;
			}
			int frameSize = channels * (bits / 8);
			if (blockAlign != frameSize) {
				LOGGER.warn("BeatBlock: blockAlign mismatch align={} frameSize={}", blockAlign, frameSize);
				return null;
			}
			if (dataBytes % blockAlign != 0) {
				LOGGER.warn("BeatBlock: data chunk not frame-aligned: {}", dataBytes);
				return null;
			}
			if (dataBytes > MAX_PCM_BYTES) {
				LOGGER.warn("BeatBlock: PCM data too large: {}", dataBytes);
				return null;
			}
			long frames = dataBytes / blockAlign;
			if (frames <= 0 || frames > MAX_DURATION_SECONDS * (long) sampleRate) {
				return null;
			}
			long projectedHeap = dataBytes + frames * 4L; // stream PCM then float[] (peak ~float only if streamed)
			// Stream into float[] only — projected cost is float array.
			projectedHeap = frames * 4L;
			if (projectedHeap > MAX_DECODE_HEAP_BYTES || projectedHeap > Integer.MAX_VALUE) {
				LOGGER.warn("BeatBlock: projected decode heap too large: {}", projectedHeap);
				return null;
			}

			channel.position(dataOffset);
			float[] mono = new float[(int) frames];
			byte[] frameBuf = new byte[blockAlign];
			ByteBuffer frameBb = ByteBuffer.wrap(frameBuf).order(ByteOrder.LITTLE_ENDIAN);
			for (int i = 0; i < frames; i++) {
				int got = 0;
				while (got < blockAlign) {
					int n = channel.read(ByteBuffer.wrap(frameBuf, got, blockAlign - got));
					if (n < 0) {
						LOGGER.warn("BeatBlock: unexpected EOF in PCM data at frame {}", i);
						return null;
					}
					got += n;
				}
				frameBb.clear();
				float sum = 0f;
				for (int c = 0; c < channels; c++) {
					sum += frameBb.getShort() / 32768f;
				}
				mono[i] = sum / channels;
			}
			return new DecodedAudio(mono, sampleRate, frames / (double) sampleRate);
		}
	}

	private static String fourCc(ByteBuffer bb) {
		byte[] four = new byte[4];
		bb.get(four);
		return new String(four, StandardCharsets.US_ASCII);
	}

	/**
	 * BB-441: never silently truncate — oversize or short reads fail closed.
	 */
	static @Nullable DecodedAudio decodeToMonoFloat(AudioInputStream ais) throws IOException {
		AudioFormat fmt = ais.getFormat();
		int sampleRate = (int) fmt.getSampleRate();
		int channels = fmt.getChannels();
		int bits = fmt.getSampleSizeInBits();
		boolean bigEndian = fmt.isBigEndian();
		int bytesPerFrame = fmt.getFrameSize();
		if (sampleRate < 1 || channels < 1 || bytesPerFrame < 1) {
			LOGGER.warn("BeatBlock: invalid AudioFormat");
			return null;
		}

		long frameCount = ais.getFrameLength();
		if (frameCount <= 0 || frameCount > MAX_DURATION_SECONDS * (long) sampleRate) {
			LOGGER.warn("BeatBlock: 无效或过长的帧数: {}", frameCount);
			return null;
		}
		long pcmBytes;
		try {
			pcmBytes = Math.multiplyExact(frameCount, bytesPerFrame);
		} catch (ArithmeticException ex) {
			LOGGER.warn("BeatBlock: PCM byte size overflow frames={} bpf={}", frameCount, bytesPerFrame);
			return null;
		}
		if (pcmBytes > MAX_PCM_BYTES) {
			LOGGER.warn("BeatBlock: PCM exceeds limit ({} > {}): refuse decode", pcmBytes, MAX_PCM_BYTES);
			return null;
		}
		long floatBytes = Math.multiplyExact(frameCount, 4L);
		if (pcmBytes + floatBytes > MAX_DECODE_HEAP_BYTES) {
			LOGGER.warn("BeatBlock: decode heap budget exceeded pcm={} float={}", pcmBytes, floatBytes);
			return null;
		}
		if (pcmBytes > Integer.MAX_VALUE) {
			return null;
		}

		byte[] raw = new byte[(int) pcmBytes];
		int totalRead = 0;
		int r;
		while (totalRead < raw.length && (r = ais.read(raw, totalRead, raw.length - totalRead)) != -1) {
			totalRead += r;
		}
		if (totalRead != raw.length) {
			LOGGER.warn("BeatBlock: short PCM read expected={} got={}", raw.length, totalRead);
			return null;
		}
		int frames = totalRead / bytesPerFrame;
		if (frames != frameCount) {
			LOGGER.warn("BeatBlock: frame count mismatch expected={} got={}", frameCount, frames);
			return null;
		}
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
		return new DecodedAudio(mono, sampleRate, frames / (double) sampleRate);
	}

	/** Test seam: craft / inspect PCM RIFF decode without JavaSound. */
	static @Nullable DecodedAudio decodePcmWaveFileForTest(Path path) throws IOException {
		return decodePcmWaveFile(path);
	}
}
