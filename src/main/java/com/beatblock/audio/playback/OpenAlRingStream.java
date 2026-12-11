package com.beatblock.audio.playback;

import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.system.MemoryUtil;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.LineUnavailableException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bounded OpenAL streaming ring buffer ({@code alSourceQueueBuffers} + {@code 4 × 64 KB} chunks).
 * <p>
 * Eliminates full-track off-heap {@code DirectByteBuffer} and native OpenAL buffer allocations:
 * peak native/direct memory per active stream is bounded to {@code (bufferCount + 1) × chunkBytes}
 * (~320 KB with default settings, vs ~115 MB per 5-minute 48kHz stereo track).
 */
public final class OpenAlRingStream {

	public static final int DEFAULT_BUFFER_COUNT = 4;
	public static final int DEFAULT_CHUNK_BYTES = 64 * 1024;

	/** Low-level OpenAL + off-heap staging seam (replaceable in unit tests without native AL device). */
	interface AlOps {
		int alGenBuffers();
		void alDeleteBuffers(int buffer);
		void alBufferData(int buffer, int format, ByteBuffer data, int sampleRate);
		int alGenSources();
		void alDeleteSources(int source);
		void alSourcei(int source, int param, int value);
		void alSourcef(int source, int param, float value);
		void alSource3f(int source, int param, float x, float y, float z);
		void alSourceQueueBuffers(int source, int buffer);
		int alSourceUnqueueBuffers(int source);
		void alSourcePlay(int source);
		void alSourcePause(int source);
		void alSourceStop(int source);
		int alGetSourcei(int source, int param);
		boolean alIsSource(int source);
		boolean alIsBuffer(int buffer);
		int alGetError();
		ByteBuffer allocDirectBuffer(int capacity);
		void freeDirectBuffer(ByteBuffer buffer);
	}

	static final AlOps LWJGL_OPS = new AlOps() {
		@Override public int alGenBuffers() { return AL10.alGenBuffers(); }
		@Override public void alDeleteBuffers(int buffer) { AL10.alDeleteBuffers(buffer); }
		@Override public void alBufferData(int buffer, int format, ByteBuffer data, int sampleRate) {
			AL10.alBufferData(buffer, format, data, sampleRate);
		}
		@Override public int alGenSources() { return AL10.alGenSources(); }
		@Override public void alDeleteSources(int source) { AL10.alDeleteSources(source); }
		@Override public void alSourcei(int source, int param, int value) { AL10.alSourcei(source, param, value); }
		@Override public void alSourcef(int source, int param, float value) { AL10.alSourcef(source, param, value); }
		@Override public void alSource3f(int source, int param, float x, float y, float z) {
			AL10.alSource3f(source, param, x, y, z);
		}
		@Override public void alSourceQueueBuffers(int source, int buffer) { AL10.alSourceQueueBuffers(source, buffer); }
		@Override public int alSourceUnqueueBuffers(int source) { return AL10.alSourceUnqueueBuffers(source); }
		@Override public void alSourcePlay(int source) { AL10.alSourcePlay(source); }
		@Override public void alSourcePause(int source) { AL10.alSourcePause(source); }
		@Override public void alSourceStop(int source) { AL10.alSourceStop(source); }
		@Override public int alGetSourcei(int source, int param) { return AL10.alGetSourcei(source, param); }
		@Override public boolean alIsSource(int source) { return AL10.alIsSource(source); }
		@Override public boolean alIsBuffer(int buffer) { return AL10.alIsBuffer(buffer); }
		@Override public int alGetError() { return AL10.alGetError(); }
		@Override public ByteBuffer allocDirectBuffer(int capacity) { return MemoryUtil.memAlloc(capacity); }
		@Override public void freeDirectBuffer(ByteBuffer buffer) { MemoryUtil.memFree(buffer); }
	};

	private final AlOps ops;
	private final int bufferCount;
	private final int requestedChunkBytes;

	private int alSource;
	private int[] ringBuffers = new int[0];
	private final Deque<Integer> freeBuffers = new ArrayDeque<>();
	private final Deque<Integer> queuedChunkSizes = new ArrayDeque<>();
	private @Nullable ByteBuffer stagingBuffer;
	private @Nullable ByteBuffer pcmView;
	private int pcmLength;
	private int alFormat;
	private int sampleRate;
	private int frameSize;
	private int chunkBytes;
	private double bytesPerSecond;
	private int baseByteOffset;
	private int nextReadOffset;

	public OpenAlRingStream() {
		this(LWJGL_OPS, DEFAULT_BUFFER_COUNT, DEFAULT_CHUNK_BYTES);
	}

	OpenAlRingStream(AlOps ops, int bufferCount, int chunkBytes) {
		this.ops = ops;
		this.bufferCount = Math.max(2, bufferCount);
		this.requestedChunkBytes = Math.max(1024, chunkBytes);
	}

	/**
	 * Heap-backed OpenAL stand-in for unit tests without a native device (Phase 1.6.6 Wave B).
	 */
	public static OpenAlRingStream createOfflineForTest() {
		return new OpenAlRingStream(OFFLINE_OPS, DEFAULT_BUFFER_COUNT, Math.min(DEFAULT_CHUNK_BYTES, 4096));
	}

	private static final AlOps OFFLINE_OPS = new AlOps() {
		private int nextBuffer = 1;
		private int nextSource = 100;
		private final java.util.Set<Integer> buffers = new java.util.HashSet<>();
		private final java.util.Set<Integer> sources = new java.util.HashSet<>();
		private final java.util.ArrayDeque<Integer> queued = new java.util.ArrayDeque<>();
		private int sourceState = AL10.AL_INITIAL;

		@Override public int alGenBuffers() {
			int id = nextBuffer++;
			buffers.add(id);
			return id;
		}
		@Override public void alDeleteBuffers(int buffer) { buffers.remove(buffer); }
		@Override public void alBufferData(int buffer, int format, ByteBuffer data, int sampleRate) {}
		@Override public int alGenSources() {
			int id = nextSource++;
			sources.add(id);
			return id;
		}
		@Override public void alDeleteSources(int source) { sources.remove(source); }
		@Override public void alSourcei(int source, int param, int value) {
			if (param == AL10.AL_BUFFER && value == 0) {
				queued.clear();
			}
		}
		@Override public void alSourcef(int source, int param, float value) {}
		@Override public void alSource3f(int source, int param, float x, float y, float z) {}
		@Override public void alSourceQueueBuffers(int source, int buffer) { queued.addLast(buffer); }
		@Override public int alSourceUnqueueBuffers(int source) {
			Integer head = queued.pollFirst();
			return head != null ? head : 0;
		}
		@Override public void alSourcePlay(int source) { sourceState = AL10.AL_PLAYING; }
		@Override public void alSourcePause(int source) { sourceState = AL10.AL_PAUSED; }
		@Override public void alSourceStop(int source) { sourceState = AL10.AL_STOPPED; }
		@Override public int alGetSourcei(int source, int param) {
			if (param == AL10.AL_BUFFERS_PROCESSED) return 0;
			if (param == AL10.AL_BUFFERS_QUEUED) return queued.size();
			if (param == AL10.AL_SOURCE_STATE) return sourceState;
			if (param == AL11.AL_BYTE_OFFSET) return 0;
			return 0;
		}
		@Override public boolean alIsSource(int source) { return sources.contains(source); }
		@Override public boolean alIsBuffer(int buffer) { return buffers.contains(buffer); }
		@Override public int alGetError() { return AL10.AL_NO_ERROR; }
		@Override public ByteBuffer allocDirectBuffer(int capacity) { return ByteBuffer.allocate(capacity); }
		@Override public void freeDirectBuffer(ByteBuffer buffer) {}
	};

	public boolean isActive() {
		return alSource != 0;
	}

	public int sourceId() {
		return alSource;
	}

	public double bytesPerSecond() {
		return bytesPerSecond;
	}

	public int chunkBytes() {
		return chunkBytes;
	}

	public int ringBufferCount() {
		return ringBuffers.length;
	}

	public int queuedBufferCount() {
		return queuedChunkSizes.size();
	}

	public void open(byte[] pcmBytes, AudioFormat pcmFmt, float initialGain, float initialPitch)
		throws LineUnavailableException {
		close();
		if (pcmBytes == null || pcmBytes.length == 0) {
			throw new LineUnavailableException("PCM audio is empty");
		}
		int channels = pcmFmt.getChannels();
		int bits = pcmFmt.getSampleSizeInBits();
		if (channels == 2 && bits == 16) alFormat = AL10.AL_FORMAT_STEREO16;
		else if (channels == 2) alFormat = AL10.AL_FORMAT_STEREO8;
		else if (bits == 16) alFormat = AL10.AL_FORMAT_MONO16;
		else alFormat = AL10.AL_FORMAT_MONO8;

		sampleRate = Math.max(1, (int) pcmFmt.getSampleRate());
		frameSize = Math.max(1, pcmFmt.getFrameSize());
		bytesPerSecond = Math.max(1.0, pcmFmt.getFrameRate() * frameSize);
		chunkBytes = Math.max(frameSize, (requestedChunkBytes / frameSize) * frameSize);
		pcmLength = (pcmBytes.length / frameSize) * frameSize;
		if (pcmLength <= 0) {
			throw new LineUnavailableException("PCM audio shorter than one frame");
		}
		pcmView = ByteBuffer.wrap(pcmBytes, 0, pcmLength).asReadOnlyBuffer();
		stagingBuffer = ops.allocDirectBuffer(chunkBytes);

		int[] generated = new int[bufferCount];
		int createdBuffers = 0;
		int src = 0;
		try {
			ops.alGetError();
			for (int i = 0; i < bufferCount; i++) {
				int buf = ops.alGenBuffers();
				int err = ops.alGetError();
				if (err != AL10.AL_NO_ERROR || buf == 0) {
					if (buf != 0) ops.alDeleteBuffers(buf);
					throw new LineUnavailableException("alGenBuffers failed, error=0x" + Integer.toHexString(err));
				}
				generated[createdBuffers++] = buf;
			}
			src = ops.alGenSources();
			int err = ops.alGetError();
			if (err != AL10.AL_NO_ERROR || src == 0) {
				throw new LineUnavailableException("alGenSources failed, error=0x" + Integer.toHexString(err));
			}
			ops.alSourcef(src, AL10.AL_GAIN, initialGain);
			ops.alSourcef(src, AL10.AL_PITCH, initialPitch);
			ops.alSourcei(src, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
			ops.alSource3f(src, AL10.AL_POSITION, 0.0f, 0.0f, 0.0f);
			ops.alSource3f(src, AL10.AL_VELOCITY, 0.0f, 0.0f, 0.0f);
			err = ops.alGetError();
			if (err != AL10.AL_NO_ERROR) {
				throw new LineUnavailableException("OpenAL source setup failed, error=0x" + Integer.toHexString(err));
			}

			alSource = src;
			ringBuffers = generated;
			freeBuffers.clear();
			queuedChunkSizes.clear();
			for (int buf : ringBuffers) {
				freeBuffers.addLast(buf);
			}
			baseByteOffset = 0;
			nextReadOffset = 0;
			refillFreeBuffers();
		} catch (LineUnavailableException e) {
			cleanupPartialOpen(src, generated, createdBuffers);
			throw e;
		} catch (Throwable e) {
			cleanupPartialOpen(src, generated, createdBuffers);
			throw new LineUnavailableException("OpenAL ring stream init failed: " + e.getMessage());
		}
	}

	private void cleanupPartialOpen(int src, int[] generated, int createdBuffers) {
		if (src != 0) {
			try {
				ops.alSourceStop(src);
				ops.alSourcei(src, AL10.AL_BUFFER, 0);
				ops.alDeleteSources(src);
			} catch (Throwable ignored) {
			}
		}
		for (int i = 0; i < createdBuffers; i++) {
			try {
				ops.alDeleteBuffers(generated[i]);
			} catch (Throwable ignored) {
			}
		}
		if (stagingBuffer != null) {
			ops.freeDirectBuffer(stagingBuffer);
			stagingBuffer = null;
		}
		alSource = 0;
		ringBuffers = new int[0];
		freeBuffers.clear();
		queuedChunkSizes.clear();
		pcmView = null;
		pcmLength = 0;
		bytesPerSecond = 0.0;
	}

	public void play(boolean restartFromStart) {
		if (!isActive()) return;
		if (restartFromStart) {
			seek(0.0, false);
		} else {
			poll(false);
			if (queuedChunkSizes.isEmpty() && nextReadOffset >= pcmLength) {
				seek(0.0, false);
			}
		}
		ops.alSourcePlay(alSource);
	}

	public void pause() {
		if (!isActive()) return;
		poll(false);
		ops.alSourcePause(alSource);
	}

	public void stop() {
		if (!isActive()) return;
		seek(0.0, false);
	}

	public void seek(double seconds, boolean resumePlaying) {
		if (!isActive()) return;
		ops.alSourceStop(alSource);
		unqueueAllBuffers();
		int targetByte = alignToFrame((long) Math.round(Math.max(0.0, seconds) * bytesPerSecond));
		baseByteOffset = targetByte;
		nextReadOffset = targetByte;
		refillFreeBuffers();
		if (resumePlaying && !queuedChunkSizes.isEmpty()) {
			ops.alSourcePlay(alSource);
		}
	}

	/**
	 * Unqueues processed OpenAL buffers, refills them from PCM, and recovers from buffer underruns
	 * while {@code playing} is true.
	 */
	public void poll(boolean playing) {
		if (!isActive()) return;
		int processed = ops.alGetSourcei(alSource, AL10.AL_BUFFERS_PROCESSED);
		while (processed > 0) {
			int buf = ops.alSourceUnqueueBuffers(alSource);
			if (buf != 0) {
				freeBuffers.addLast(buf);
			}
			Integer chunkLen = queuedChunkSizes.pollFirst();
			if (chunkLen != null) {
				baseByteOffset = Math.min(pcmLength, baseByteOffset + chunkLen);
			}
			processed--;
		}
		refillFreeBuffers();
		if (playing && !queuedChunkSizes.isEmpty()) {
			int state = ops.alGetSourcei(alSource, AL10.AL_SOURCE_STATE);
			if (state == AL10.AL_STOPPED || state == AL10.AL_INITIAL) {
				ops.alSourcePlay(alSource);
			}
		}
	}

	public double positionSeconds(double fallback) {
		if (!isActive() || bytesPerSecond <= 0.0) return fallback;
		poll(false);
		int queuedOffset = Math.max(0, ops.alGetSourcei(alSource, AL11.AL_BYTE_OFFSET));
		long totalBytes = Math.min(pcmLength, (long) baseByteOffset + queuedOffset);
		return totalBytes / bytesPerSecond;
	}

	public boolean hasReachedEnd(boolean playing) {
		if (!isActive() || !playing) return false;
		poll(true);
		if (nextReadOffset < pcmLength) {
			return false;
		}
		int state = ops.alGetSourcei(alSource, AL10.AL_SOURCE_STATE);
		return state == AL10.AL_STOPPED || queuedChunkSizes.isEmpty();
	}

	public boolean isPlayingOpenAl() {
		if (!isActive()) return false;
		return ops.alGetSourcei(alSource, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
	}

	public void setGain(float gain) {
		if (!isActive()) return;
		ops.alSourcef(alSource, AL10.AL_GAIN, gain);
	}

	public void setPitch(float pitch) {
		if (!isActive()) return;
		ops.alSourcef(alSource, AL10.AL_PITCH, pitch);
	}

	public boolean isValid() {
		if (!isActive()) return false;
		ops.alGetError();
		boolean sourceValid = ops.alIsSource(alSource);
		if (ops.alGetError() != AL10.AL_NO_ERROR || !sourceValid) {
			return false;
		}
		for (int buf : ringBuffers) {
			boolean bufValid = ops.alIsBuffer(buf);
			if (ops.alGetError() != AL10.AL_NO_ERROR || !bufValid) {
				return false;
			}
		}
		return true;
	}

	public void close() {
		if (alSource != 0) {
			try {
				ops.alSourceStop(alSource);
				unqueueAllBuffers();
				ops.alSourcei(alSource, AL10.AL_BUFFER, 0);
				ops.alDeleteSources(alSource);
			} catch (Throwable ignored) {
			}
			alSource = 0;
		}
		for (int buf : ringBuffers) {
			if (buf != 0) {
				try {
					ops.alDeleteBuffers(buf);
				} catch (Throwable ignored) {
				}
			}
		}
		ringBuffers = new int[0];
		freeBuffers.clear();
		queuedChunkSizes.clear();
		if (stagingBuffer != null) {
			ops.freeDirectBuffer(stagingBuffer);
			stagingBuffer = null;
		}
		pcmView = null;
		pcmLength = 0;
		bytesPerSecond = 0.0;
		baseByteOffset = 0;
		nextReadOffset = 0;
	}

	private void refillFreeBuffers() {
		ByteBuffer source = pcmView;
		ByteBuffer staging = stagingBuffer;
		if (source == null || staging == null) return;
		while (!freeBuffers.isEmpty() && nextReadOffset < pcmLength) {
			int remaining = pcmLength - nextReadOffset;
			int toCopy = Math.min(chunkBytes, remaining);
			toCopy = (toCopy / frameSize) * frameSize;
			if (toCopy <= 0) {
				nextReadOffset = pcmLength;
				break;
			}
			int buf = freeBuffers.pollFirst();
			staging.clear();
			staging.put(source.slice(nextReadOffset, toCopy));
			staging.flip();
			ops.alBufferData(buf, alFormat, staging, sampleRate);
			ops.alSourceQueueBuffers(alSource, buf);
			queuedChunkSizes.addLast(toCopy);
			nextReadOffset += toCopy;
		}
	}

	private void unqueueAllBuffers() {
		int queued = ops.alGetSourcei(alSource, AL10.AL_BUFFERS_QUEUED);
		while (queued > 0) {
			int buf = ops.alSourceUnqueueBuffers(alSource);
			if (buf != 0 && !freeBuffers.contains(buf)) {
				freeBuffers.addLast(buf);
			}
			queued--;
		}
		queuedChunkSizes.clear();
		freeBuffers.clear();
		for (int buf : ringBuffers) {
			freeBuffers.addLast(buf);
		}
	}

	private int alignToFrame(long rawByteOffset) {
		long clamped = Math.max(0L, Math.min(pcmLength, rawByteOffset));
		return (int) ((clamped / frameSize) * frameSize);
	}
}
