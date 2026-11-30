package com.beatblock.audio;

import org.jspecify.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

/** Immutable decoded PCM plus the canonical local path that passed {@link AudioPathPolicy}. */
public record PreparedAudio(
	Path path,
	byte[] pcm,
	AudioFormat format,
	double durationSeconds,
	@Nullable String cacheKey
) {
	public PreparedAudio {
		pcm = pcm != null ? pcm.clone() : new byte[0];
		format = new AudioFormat(
			format.getEncoding(),
			format.getSampleRate(),
			format.getSampleSizeInBits(),
			format.getChannels(),
			format.getFrameSize(),
			format.getFrameRate(),
			format.isBigEndian()
		);
	}

	public AudioFormat format() {
		return new AudioFormat(
			format.getEncoding(),
			format.getSampleRate(),
			format.getSampleSizeInBits(),
			format.getChannels(),
			format.getFrameSize(),
			format.getFrameRate(),
			format.isBigEndian()
		);
	}

	public byte[] pcm() {
		return pcm.clone();
	}

	PreparedAudio withResolvedPath(Path resolvedPath, @Nullable String resolvedCacheKey) {
		return new PreparedAudio(resolvedPath, pcm, format, durationSeconds, resolvedCacheKey);
	}

	byte[] pcmForPlayback() {
		return pcm;
	}

	public int sizeBytes() {
		return pcm.length;
	}

	/** Mono samples used by the existing timeline analysis pipeline. */
	public DecodedAudio toDecodedAudio() {
		int channels = Math.max(1, format.getChannels());
		int frameSize = channels * 2;
		int frames = pcm.length / frameSize;
		float[] mono = new float[frames];
		ByteBuffer buffer = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
		for (int frame = 0; frame < frames; frame++) {
			float sum = 0.0f;
			for (int channel = 0; channel < channels; channel++) {
				sum += buffer.getShort() / 32768.0f;
			}
			mono[frame] = sum / channels;
		}
		return new DecodedAudio(mono, (int) format.getSampleRate(), durationSeconds);
	}
}
