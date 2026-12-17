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
 * <p>
 * Audio Patch BB-447～450: batched PCM reads, accurate RIFF bounds, bounded JavaSound convert,
 * and package-visible {@link DecodeLimits} for CI-safe oversize tests.
 */
public final class WavDecoder {

	private static final Logger LOGGER = LoggerFactory.getLogger(WavDecoder.class);
	/** Raw PCM payload cap (aligned with AudioDecoder / preparation services). */
	static final int MAX_PCM_BYTES = 256 * 1024 * 1024;
	/** File size gate before opening a decode path. */
	static final long MAX_FILE_BYTES = MAX_PCM_BYTES + 64L * 1024L;
	/**
	 * Peak heap budget for decode gates. With BB-450, runtime peak is ~float[] + 64 KiB scratch;
	 * the gate still admits historical PCM+float budgets so callers are not tightened silently.
	 */
	static final long MAX_DECODE_HEAP_BYTES = MAX_PCM_BYTES + (long) MAX_PCM_BYTES * 2L;
	private static final long MAX_DURATION_SECONDS = 60L * 60L;
	/** BB-447: reusable PCM read buffer target size. */
	static final int READ_BUFFER_BYTES = 64 * 1024;

	/** Production / testable decode caps. */
	record DecodeLimits(long maxFileBytes, int maxPcmBytes, long maxDecodeHeapBytes) {
		static final DecodeLimits DEFAULT = new DecodeLimits(MAX_FILE_BYTES, MAX_PCM_BYTES, MAX_DECODE_HEAP_BYTES);
	}

	/** Optional PCM-path instrumentation for perf baselines. */
	record DecodeMetrics(
		int sampleCount,
		int sampleRate,
		double durationSeconds,
		long decodeMillis,
		int bufferBatches,
		long theoreticalHeapBytes
	) {}

	/**
	 * 从文件路径加载 WAV，返回解码后的音频；失败返回 null。
	 */
	public static @Nullable DecodedAudio loadFromPath(@Nullable String path) {
		return loadFromPath(path, DecodeLimits.DEFAULT);
	}

	static @Nullable DecodedAudio loadFromPath(@Nullable String path, DecodeLimits limits) {
		if (path == null || path.isEmpty()) return null;
		Path p = Paths.get(path);
		if (!Files.isRegularFile(p)) {
			LOGGER.warn("BeatBlock: 非文件或不存在: {}", path);
			return null;
		}
		try {
			long fileSize = Files.size(p);
			if (fileSize > limits.maxFileBytes()) {
				LOGGER.warn("BeatBlock: WAV 文件过大 ({} bytes > {}): {}", fileSize, limits.maxFileBytes(), path);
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
			return decodeToMonoFloat(ais, limits);
		} catch (Exception audioSystemFailure) {
			// Fabric/Loom test classpaths often lack JavaSound SPI; parse standard PCM RIFF directly.
			try {
				DecodedAudio pcm = decodePcmWaveFile(p, limits, null);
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
			return decodeToMonoFloat(ais, DecodeLimits.DEFAULT);
		} catch (Exception e) {
			LOGGER.warn("BeatBlock: 无法从流解码 WAV", e);
			return null;
		}
	}

	/**
	 * BB-440/447/448: stream canonical little-endian PCM WAVE with batched reads and RIFF bounds.
	 */
	static @Nullable DecodedAudio decodePcmWaveFile(Path path) throws IOException {
		return decodePcmWaveFile(path, DecodeLimits.DEFAULT, null);
	}

	static @Nullable DecodedAudio decodePcmWaveFile(
		Path path,
		DecodeLimits limits,
		int @Nullable [] batchCounterOut
	) throws IOException {
		long fileSize = Files.size(path);
		if (fileSize < 44L || fileSize > limits.maxFileBytes()) {
			LOGGER.warn("BeatBlock: PCM RIFF file size rejected: {}", fileSize);
			return null;
		}

		try (SeekableByteChannel channel = Files.newByteChannel(path, StandardOpenOption.READ)) {
			ByteBuffer hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
			if (!readFully(channel, hdr)) return null;
			hdr.flip();
			if (!"RIFF".equals(fourCc(hdr))) return null;
			long riffSize = Integer.toUnsignedLong(hdr.getInt());
			if (!"WAVE".equals(fourCc(hdr))) return null;
			// RIFF size is bytes after the 8-byte "RIFF" + size fields.
			long riffEnd = 8L + riffSize;
			if (riffEnd > fileSize || riffEnd < 12L) {
				LOGGER.warn("BeatBlock: RIFF size out of bounds: riffEnd={} file={}", riffEnd, fileSize);
				return null;
			}

			int audioFormat = -1;
			int channels = -1;
			int sampleRate = -1;
			int bits = -1;
			int blockAlign = -1;
			long dataOffset = -1;
			long dataBytes = -1;

			ByteBuffer chunkHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
			while (channel.position() + 8 <= riffEnd) {
				chunkHdr.clear();
				if (!readFully(channel, chunkHdr)) break;
				chunkHdr.flip();
				String chunkId = fourCc(chunkHdr);
				long chunkSize = Integer.toUnsignedLong(chunkHdr.getInt());
				long chunkDataPos = channel.position();
				long paddedSize = chunkSize + (chunkSize & 1L);
				if (chunkDataPos + paddedSize > riffEnd) {
					LOGGER.warn("BeatBlock: chunk exceeds RIFF end id={} size={}", chunkId, chunkSize);
					return null;
				}
				if ("fmt ".equals(chunkId)) {
					if (chunkSize < 16) return null;
					int fmtRead = (int) Math.min(chunkSize, 64L);
					ByteBuffer fmt = ByteBuffer.allocate(fmtRead).order(ByteOrder.LITTLE_ENDIAN);
					if (!readFully(channel, fmt)) return null;
					fmt.flip();
					audioFormat = fmt.getShort() & 0xFFFF;
					channels = fmt.getShort() & 0xFFFF;
					sampleRate = fmt.getInt();
					fmt.getInt(); // byte rate
					blockAlign = fmt.getShort() & 0xFFFF;
					bits = fmt.getShort() & 0xFFFF;
					channel.position(chunkDataPos + paddedSize);
				} else if ("data".equals(chunkId)) {
					dataOffset = chunkDataPos;
					dataBytes = chunkSize;
					break;
				} else {
					channel.position(chunkDataPos + paddedSize);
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
			if (dataBytes > limits.maxPcmBytes()) {
				LOGGER.warn("BeatBlock: PCM data too large: {}", dataBytes);
				return null;
			}
			if (dataOffset + dataBytes > riffEnd) {
				LOGGER.warn("BeatBlock: data chunk exceeds RIFF end");
				return null;
			}
			long frames = dataBytes / blockAlign;
			if (frames <= 0 || frames > MAX_DURATION_SECONDS * (long) sampleRate) {
				return null;
			}
			long floatBytes = frames * 4L;
			if (floatBytes > limits.maxDecodeHeapBytes()) {
				LOGGER.warn("BeatBlock: float heap budget exceeded frames={}", frames);
				return null;
			}

			channel.position(dataOffset);
			float[] mono = new float[(int) frames];
			int bufCap = alignedBufferCapacity(blockAlign);
			byte[] scratch = new byte[bufCap];
			ByteBuffer pcmBb = ByteBuffer.wrap(scratch).order(ByteOrder.LITTLE_ENDIAN);
			long remaining = dataBytes;
			int out = 0;
			int batches = 0;
			int pending = 0;

			while (remaining > 0 || pending > 0) {
				int space = bufCap - pending;
				int toRead = (int) Math.min(space, remaining);
				if (toRead > 0) {
					pcmBb.clear();
					pcmBb.position(pending);
					pcmBb.limit(pending + toRead);
					if (!readFully(channel, pcmBb)) {
						LOGGER.warn("BeatBlock: unexpected EOF in PCM data at frame {}", out);
						return null;
					}
					remaining -= toRead;
					pending += toRead;
					batches++;
				}

				int completeBytes = pending - (pending % blockAlign);
				pcmBb.clear();
				pcmBb.limit(completeBytes);
				int framesInBatch = completeBytes / blockAlign;
				for (int i = 0; i < framesInBatch; i++) {
					float sum = 0f;
					for (int c = 0; c < channels; c++) {
						sum += pcmBb.getShort() / 32768f;
					}
					mono[out++] = sum / channels;
				}
				int leftover = pending - completeBytes;
				if (leftover > 0) {
					System.arraycopy(scratch, completeBytes, scratch, 0, leftover);
				}
				pending = leftover;

				if (toRead == 0 && leftover > 0) {
					LOGGER.warn("BeatBlock: trailing incomplete PCM frame");
					return null;
				}
			}

			if (out != frames) {
				LOGGER.warn("BeatBlock: frame count mismatch expected={} got={}", frames, out);
				return null;
			}
			if (batchCounterOut != null && batchCounterOut.length > 0) {
				batchCounterOut[0] = batches;
			}
			return new DecodedAudio(mono, sampleRate, frames / (double) sampleRate);
		}
	}

	private static int alignedBufferCapacity(int blockAlign) {
		int cap = READ_BUFFER_BYTES - (READ_BUFFER_BYTES % blockAlign);
		if (cap < blockAlign) {
			cap = blockAlign;
		}
		return cap;
	}

	/** BB-448: fill buffer completely; return false on EOF before full. */
	static boolean readFully(SeekableByteChannel channel, ByteBuffer buffer) throws IOException {
		while (buffer.hasRemaining()) {
			int n = channel.read(buffer);
			if (n < 0) {
				return false;
			}
		}
		return true;
	}

	private static String fourCc(ByteBuffer bb) {
		byte[] four = new byte[4];
		bb.get(four);
		return new String(four, StandardCharsets.US_ASCII);
	}

	/**
	 * BB-441/450: never silently truncate; convert with a bounded PCM scratch (no full raw[]).
	 */
	static @Nullable DecodedAudio decodeToMonoFloat(AudioInputStream ais) throws IOException {
		return decodeToMonoFloat(ais, DecodeLimits.DEFAULT);
	}

	static @Nullable DecodedAudio decodeToMonoFloat(AudioInputStream ais, DecodeLimits limits) throws IOException {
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
		if (pcmBytes > limits.maxPcmBytes()) {
			LOGGER.warn("BeatBlock: PCM exceeds limit ({} > {}): refuse decode", pcmBytes, limits.maxPcmBytes());
			return null;
		}
		long floatBytes;
		try {
			floatBytes = Math.multiplyExact(frameCount, 4L);
		} catch (ArithmeticException ex) {
			LOGGER.warn("BeatBlock: float size overflow frames={}", frameCount);
			return null;
		}
		// Peak ≈ float[] + scratch; still enforce historical pcm+float budget gate.
		if (pcmBytes + floatBytes > limits.maxDecodeHeapBytes()) {
			LOGGER.warn("BeatBlock: decode heap budget exceeded pcm={} float={}", pcmBytes, floatBytes);
			return null;
		}

		int frames = (int) frameCount;
		float[] mono = new float[frames];
		int bufCap = alignedBufferCapacity(bytesPerFrame);
		byte[] scratch = new byte[bufCap];
		ByteOrder order = bigEndian ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
		long remaining = pcmBytes;
		int out = 0;
		int pending = 0;

		while (remaining > 0 || pending > 0) {
			int space = bufCap - pending;
			int toRead = (int) Math.min(space, remaining);
			if (toRead > 0) {
				int got = 0;
				while (got < toRead) {
					int n = ais.read(scratch, pending + got, toRead - got);
					if (n < 0) {
						LOGGER.warn("BeatBlock: short PCM read expected={} remaining={}", pcmBytes, remaining - got);
						return null;
					}
					got += n;
				}
				remaining -= toRead;
				pending += toRead;
			}

			int completeBytes = pending - (pending % bytesPerFrame);
			ByteBuffer bb = ByteBuffer.wrap(scratch, 0, completeBytes).order(order);
			int framesInBatch = completeBytes / bytesPerFrame;
			for (int i = 0; i < framesInBatch; i++) {
				float sample = 0f;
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
						int skip = bits / 8;
						if (skip < 1 || bb.remaining() < skip) {
							LOGGER.warn("BeatBlock: unsupported PCM bit depth {}", bits);
							return null;
						}
						bb.position(bb.position() + skip);
					}
				}
				mono[out++] = sample / channels;
			}
			int leftover = pending - completeBytes;
			if (leftover > 0) {
				System.arraycopy(scratch, completeBytes, scratch, 0, leftover);
			}
			pending = leftover;

			if (toRead == 0 && leftover > 0) {
				LOGGER.warn("BeatBlock: trailing incomplete PCM frame");
				return null;
			}
		}

		if (out != frames) {
			LOGGER.warn("BeatBlock: frame count mismatch expected={} got={}", frames, out);
			return null;
		}
		return new DecodedAudio(mono, sampleRate, frames / (double) sampleRate);
	}

	/** Test seam: craft / inspect PCM RIFF decode without JavaSound. */
	static @Nullable DecodedAudio decodePcmWaveFileForTest(Path path) throws IOException {
		return decodePcmWaveFile(path, DecodeLimits.DEFAULT, null);
	}

	static @Nullable DecodedAudio decodePcmWaveFileForTest(Path path, DecodeLimits limits) throws IOException {
		return decodePcmWaveFile(path, limits, null);
	}

	/** Perf / test seam returning decode metrics for the PCM RIFF path. */
	static @Nullable DecodeMetrics decodePcmWaveFileMetrics(Path path) throws IOException {
		int[] batches = new int[1];
		long start = System.nanoTime();
		DecodedAudio audio = decodePcmWaveFile(path, DecodeLimits.DEFAULT, batches);
		long millis = (System.nanoTime() - start) / 1_000_000L;
		if (audio == null) return null;
		return new DecodeMetrics(
			audio.getSampleCount(),
			audio.getSampleRate(),
			audio.getDurationSeconds(),
			millis,
			batches[0],
			(long) audio.getSampleCount() * 4L
		);
	}
}
