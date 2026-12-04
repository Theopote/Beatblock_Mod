package com.beatblock.audio.playback;

import org.junit.jupiter.api.Test;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAlRingStreamTest {

	private static final AudioFormat STEREO_48K_16 = new AudioFormat(48_000f, 16, 2, true, false);

	private static final class FakeAlOps implements OpenAlRingStream.AlOps {
		int nextBufferId = 1;
		int nextSourceId = 100;
		final Set<Integer> liveBuffers = new HashSet<>();
		final Set<Integer> liveSources = new HashSet<>();
		final Map<Integer, byte[]> bufferData = new HashMap<>();
		final Deque<Integer> queued = new ArrayDeque<>();
		int processedCount = 0;
		int sourceState = AL10.AL_INITIAL;
		int byteOffset = 0;
		float gain = 1.0f;
		float pitch = 1.0f;
		int maxSingleDirectAlloc = 0;
		int totalDirectAllocs = 0;
		int totalDirectFrees = 0;
		final List<byte[]> uploadedChunks = new ArrayList<>();

		void simulateConsumeBuffers(int count) {
			processedCount = Math.min(queued.size(), processedCount + count);
			if (processedCount == queued.size()) {
				sourceState = AL10.AL_STOPPED;
			}
		}

		@Override public int alGenBuffers() {
			int id = nextBufferId++;
			liveBuffers.add(id);
			return id;
		}
		@Override public void alDeleteBuffers(int buffer) {
			liveBuffers.remove(buffer);
			bufferData.remove(buffer);
		}
		@Override public void alBufferData(int buffer, int format, ByteBuffer data, int sampleRate) {
			byte[] copy = new byte[data.remaining()];
			data.duplicate().get(copy);
			bufferData.put(buffer, copy);
			uploadedChunks.add(copy);
		}
		@Override public int alGenSources() {
			int id = nextSourceId++;
			liveSources.add(id);
			return id;
		}
		@Override public void alDeleteSources(int source) {
			liveSources.remove(source);
		}
		@Override public void alSourcei(int source, int param, int value) {
			if (param == AL10.AL_BUFFER && value == 0) {
				queued.clear();
				processedCount = 0;
			}
		}
		@Override public void alSourcef(int source, int param, float value) {
			if (param == AL10.AL_GAIN) gain = value;
			if (param == AL10.AL_PITCH) pitch = value;
		}
		@Override public void alSource3f(int source, int param, float x, float y, float z) {}
		@Override public void alSourceQueueBuffers(int source, int buffer) { queued.addLast(buffer); }
		@Override public int alSourceUnqueueBuffers(int source) {
			Integer head = queued.pollFirst();
			if (processedCount > 0) processedCount--;
			return head != null ? head : 0;
		}
		@Override public void alSourcePlay(int source) { sourceState = AL10.AL_PLAYING; }
		@Override public void alSourcePause(int source) { sourceState = AL10.AL_PAUSED; }
		@Override public void alSourceStop(int source) {
			sourceState = AL10.AL_STOPPED;
			byteOffset = 0;
			processedCount = queued.size();
		}
		@Override public int alGetSourcei(int source, int param) {
			if (param == AL10.AL_BUFFERS_PROCESSED) return processedCount;
			if (param == AL10.AL_BUFFERS_QUEUED) return queued.size();
			if (param == AL10.AL_SOURCE_STATE) return sourceState;
			if (param == AL11.AL_BYTE_OFFSET) return byteOffset;
			return 0;
		}
		@Override public boolean alIsSource(int source) { return liveSources.contains(source); }
		@Override public boolean alIsBuffer(int buffer) { return liveBuffers.contains(buffer); }
		@Override public int alGetError() { return AL10.AL_NO_ERROR; }
		@Override public ByteBuffer allocDirectBuffer(int capacity) {
			totalDirectAllocs++;
			maxSingleDirectAlloc = Math.max(maxSingleDirectAlloc, capacity);
			return ByteBuffer.allocate(capacity);
		}
		@Override public void freeDirectBuffer(ByteBuffer buffer) {
			totalDirectFrees++;
		}
	}

	@Test
	void boundsDirectMemoryAndStreamsAllChunksInOrder() throws Exception {
		FakeAlOps ops = new FakeAlOps();
		// 10 chunks of 4096 bytes = 40,960 bytes total (well above 4 * 4096 ring capacity)
		int chunk = 4096;
		byte[] pcm = new byte[chunk * 10];
		for (int i = 0; i < 10; i++) {
			pcm[i * chunk] = (byte) (i + 1);
		}

		OpenAlRingStream stream = new OpenAlRingStream(ops, 4, chunk);
		stream.open(pcm, STEREO_48K_16, 1.0f, 1.5f);

		assertTrue(stream.isActive());
		assertTrue(stream.isValid());
		assertEquals(4, stream.ringBufferCount());
		assertEquals(4, stream.queuedBufferCount());
		assertEquals(1, ops.totalDirectAllocs);
		assertEquals(chunk, ops.maxSingleDirectAlloc, "staging buffer must be bounded to one chunk");
		assertEquals(1.5f, ops.pitch, 1e-6f);

		stream.play(false);
		assertTrue(stream.isPlayingOpenAl());

		// Consume 2 buffers -> poll refills 2 more chunks (#5 and #6)
		ops.simulateConsumeBuffers(2);
		ops.byteOffset = 1024;
		stream.poll(true);

		assertEquals(6, ops.uploadedChunks.size());
		assertEquals((byte) 5, ops.uploadedChunks.get(4)[0]);
		assertEquals((byte) 6, ops.uploadedChunks.get(5)[0]);
		double expectedSec = (2 * chunk + 1024) / stream.bytesPerSecond();
		assertEquals(expectedSec, stream.positionSeconds(0.0), 1e-6);

		// Drain remaining chunks until EOF
		for (int step = 0; step < 4; step++) {
			ops.simulateConsumeBuffers(4);
			stream.poll(true);
		}
		ops.simulateConsumeBuffers(ops.queued.size());
		assertTrue(stream.hasReachedEnd(true));

		stream.close();
		assertFalse(stream.isActive());
		assertTrue(ops.liveSources.isEmpty());
		assertTrue(ops.liveBuffers.isEmpty());
		assertEquals(ops.totalDirectAllocs, ops.totalDirectFrees, "staging buffer must be freed on close");
	}

	@Test
	void seekRequeuesFromFrameAlignedTargetOffset() throws Exception {
		FakeAlOps ops = new FakeAlOps();
		int chunk = 4096;
		// 1 second of 48kHz stereo 16-bit = 192,000 bytes
		byte[] pcm = new byte[192_000];
		int halfSecondOffset = 96_000;
		pcm[halfSecondOffset] = 0x5A;

		OpenAlRingStream stream = new OpenAlRingStream(ops, 4, chunk);
		stream.open(pcm, STEREO_48K_16, 0.8f, 1.0f);
		ops.uploadedChunks.clear();

		stream.seek(0.5, true);

		assertTrue(stream.isPlayingOpenAl());
		assertEquals(4, stream.queuedBufferCount());
		assertEquals(0x5A, ops.uploadedChunks.getFirst()[0], "first refilled chunk must start at 0.5s");
		assertEquals(0.5, stream.positionSeconds(0.0), 1e-6);

		stream.close();
		assertEquals(1, ops.totalDirectFrees);
	}
}
