package com.beatblock.audio;

import com.beatblock.audio.ffmpeg.FfmpegService;
import com.beatblock.client.export.ClientThreadExecutor;
import org.jspecify.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Bounded background PCM preparation and small prepared-audio cache.
 *
 * <p>Decoding and all filesystem reads happen on workers. Successful completions are
 * dispatched through {@link ClientThreadExecutor}; stale completions are rejected by
 * the caller's generation token before any player state is changed.</p>
 */
public final class AudioPreparationService implements AutoCloseable {

	private static final int MAX_PCM_BYTES = 256 * 1024 * 1024;
	static final int DEFAULT_CACHE_MAX_ENTRIES = 8;
	static final long DEFAULT_CACHE_MAX_BYTES = 128L * 1024 * 1024;
	private static final int WORKER_COUNT = 2;
	private static final int MAX_QUEUED_REQUESTS = 64;
	private static final int[][] FFMPEG_CANDIDATES = {
		{48_000, 2}, {44_100, 2}, {48_000, 1}, {44_100, 1}, {32_000, 1}, {22_050, 1}
	};

	@FunctionalInterface
	public interface Decoder {
		PreparedAudio decode(Path path) throws Exception;
	}

	private static final class Holder {
		private static final AudioPreparationService INSTANCE = new AudioPreparationService(
			makeWorkers(),
			ClientThreadExecutor::run,
			AudioPreparationService::decodeFile,
			true,
			DEFAULT_CACHE_MAX_ENTRIES,
			DEFAULT_CACHE_MAX_BYTES
		);
	}

	private final Executor workerExecutor;
	private final Executor callbackExecutor;
	private final Decoder decoder;
	private final boolean cacheEnabled;
	private final int maxCacheEntries;
	private final long maxCacheBytes;
	private final Map<String, PreparedAudio> cache = new LinkedHashMap<>(16, 0.75f, true);
	private final Set<String> preloadsInFlight = ConcurrentHashMap.newKeySet();
	private final LinkedHashSet<String> completedPreloads = new LinkedHashSet<>();
	private long cacheBytes;

	private AudioPreparationService(
		Executor workerExecutor,
		Executor callbackExecutor,
		Decoder decoder,
		boolean cacheEnabled,
		int maxCacheEntries,
		long maxCacheBytes
	) {
		this.workerExecutor = Objects.requireNonNull(workerExecutor);
		this.callbackExecutor = Objects.requireNonNull(callbackExecutor);
		this.decoder = Objects.requireNonNull(decoder);
		this.cacheEnabled = cacheEnabled;
		this.maxCacheEntries = Math.max(1, maxCacheEntries);
		this.maxCacheBytes = Math.max(1L, maxCacheBytes);
	}

	public static AudioPreparationService shared() {
		return Holder.INSTANCE;
	}

	/** Test seam: callers control worker execution and callback dispatch. */
	AudioPreparationService(Executor workerExecutor, Executor callbackExecutor, Decoder decoder) {
		this(workerExecutor, callbackExecutor, decoder, false, DEFAULT_CACHE_MAX_ENTRIES, DEFAULT_CACHE_MAX_BYTES);
	}

	/** Test seam with configurable LRU entry and byte budgets. */
	AudioPreparationService(
		Executor workerExecutor,
		Executor callbackExecutor,
		Decoder decoder,
		boolean cacheEnabled,
		int maxCacheEntries,
		long maxCacheBytes,
		boolean ignoredTestOverload
	) {
		this(workerExecutor, callbackExecutor, decoder, cacheEnabled, maxCacheEntries, maxCacheBytes);
	}

	/** Explicitly clears cached decoded PCM entries (e.g. when switching projects or unloading audio). */
	public void clearCache() {
		synchronized (cache) {
			cache.clear();
			completedPreloads.clear();
			cacheBytes = 0L;
		}
	}

	/** Current total bytes retained by the LRU {@link PreparedAudio} cache. */
	public long cachedBytes() {
		synchronized (cache) {
			return cacheBytes;
		}
	}

	/** Current number of {@link PreparedAudio} entries retained in the LRU cache. */
	public int cachedEntryCount() {
		synchronized (cache) {
			return cache.size();
		}
	}

	public @Nullable PreparedAudio prepareBlocking(@Nullable String rawPath, @Nullable Path containmentRoot)
		throws IOException {
		Path resolved = containmentRoot != null
			? AudioPathPolicy.resolveEmbedded(rawPath, containmentRoot)
			: AudioPathPolicy.resolveImport(rawPath);
		try {
			return prepareResolved(resolved);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IOException("音频准备被中断", ex);
		} catch (Exception ex) {
			if (ex instanceof IOException io) throw io;
			throw new IOException("音频准备失败: " + ex.getMessage(), ex);
		}
	}

	/** Start a cache-only preload. It never changes playback state. */
	public void preload(@Nullable String rawPath, @Nullable Path containmentRoot) {
		if (rawPath == null || rawPath.isBlank()) return;
		String preloadKey = String.valueOf(containmentRoot) + "\u0000" + rawPath;
		if (!preloadsInFlight.add(preloadKey)) return;
		synchronized (cache) {
			if (completedPreloads.contains(preloadKey)) {
				preloadsInFlight.remove(preloadKey);
				return;
			}
		}
		if (!executeWorker(() -> {
			try {
				if (prepareBlocking(rawPath, containmentRoot) != null) {
					synchronized (cache) {
						completedPreloads.add(preloadKey);
						while (completedPreloads.size() > MAX_QUEUED_REQUESTS) {
							completedPreloads.iterator().remove();
						}
					}
				}
			} catch (Throwable ignored) {
				// Preload is best effort; a later real request reports the failure.
			} finally {
				preloadsInFlight.remove(preloadKey);
			}
		})) {
			preloadsInFlight.remove(preloadKey);
		}
	}

	/**
	 * Prepare an ordered batch on one worker. A failure discards the whole batch so
	 * callers can install all-or-nothing state on the client thread.
	 */
	public void submitBatch(@Nullable Path containmentRoot, List<String> rawPaths,
		Consumer<List<PreparedAudio>> onSuccess, Consumer<Throwable> onFailure) {
		List<String> paths = List.copyOf(Objects.requireNonNull(rawPaths, "rawPaths"));
		if (!executeWorker(() -> {
			List<PreparedAudio> prepared = new ArrayList<>(paths.size());
			Throwable failure = null;
			for (String path : paths) {
				try {
					PreparedAudio audio = prepareBlocking(path, containmentRoot);
					if (audio == null) throw new IOException("音频准备未返回结果");
					prepared.add(audio);
				} catch (Throwable error) {
					failure = error;
					break;
				}
			}
			final List<PreparedAudio> result = List.copyOf(prepared);
			final Throwable error = failure;
			callbackExecutor.execute(() -> {
				if (error != null) onFailure.accept(error);
				else onSuccess.accept(result);
			});
		})) {
			callbackExecutor.execute(() -> onFailure.accept(
				new RejectedExecutionException("音频准备队列已满")));
		}
	}

	/** Start preparation and dispatch exactly one terminal callback. */
	public void submit(@Nullable String rawPath, @Nullable Path containmentRoot,
		Consumer<PreparedAudio> onSuccess, Consumer<Throwable> onFailure) {
		if (!executeWorker(() -> {
			PreparedAudio prepared = null;
			Throwable failure = null;
			try {
				prepared = prepareBlocking(rawPath, containmentRoot);
			} catch (Throwable error) {
				failure = error;
			}
			final PreparedAudio result = prepared;
			final Throwable error = failure;
			callbackExecutor.execute(() -> {
				if (error != null) {
					onFailure.accept(error);
				} else if (result != null) {
					onSuccess.accept(result);
				} else {
					onFailure.accept(new IOException("音频准备未返回结果"));
				}
			});
		})) {
			callbackExecutor.execute(() -> onFailure.accept(
				new RejectedExecutionException("音频准备队列已满")));
		}
	}

	private boolean executeWorker(Runnable task) {
		try {
			workerExecutor.execute(task);
			return true;
		} catch (RejectedExecutionException ex) {
			return false;
		}
	}

	private PreparedAudio prepareResolved(Path resolved) throws Exception {
		String key = cacheKey(resolved);
		synchronized (cache) {
			if (cacheEnabled) {
				PreparedAudio cached = cache.get(key);
				if (cached != null) return cached;
			}
		}
		PreparedAudio decoded = decoder.decode(resolved);
		if (decoded == null || decoded.sizeBytes() == 0) {
			throw new IOException("音频解码结果为空");
		}
		PreparedAudio normalized = decoded.withResolvedPath(resolved, key);
		if (cacheEnabled) {
			synchronized (cache) {
				PreparedAudio raced = cache.get(key);
				if (raced != null) return raced;
				if (normalized.sizeBytes() > maxCacheBytes || normalized.sizeBytes() > MAX_PCM_BYTES) {
					return normalized;
				}
				cache.put(key, normalized);
				cacheBytes += normalized.sizeBytes();
				while (cache.size() > maxCacheEntries || cacheBytes > maxCacheBytes) {
					Map.Entry<String, PreparedAudio> eldest = cache.entrySet().iterator().next();
					cache.remove(eldest.getKey());
					cacheBytes -= eldest.getValue().sizeBytes();
				}
			}
		}
		return normalized;
	}

	static String cacheKey(Path path) throws IOException {
		BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
		return path + ":" + attributes.size() + ":" + attributes.lastModifiedTime().toMillis();
	}

	private static ExecutorService makeWorkers() {
		ThreadFactory factory = runnable -> {
			Thread thread = new Thread(runnable, "BeatBlock-AudioPrepare");
			thread.setDaemon(true);
			return thread;
		};
		return new ThreadPoolExecutor(WORKER_COUNT, WORKER_COUNT, 0L, TimeUnit.MILLISECONDS,
			new ArrayBlockingQueue<>(MAX_QUEUED_REQUESTS), factory, new ThreadPoolExecutor.AbortPolicy());
	}

	private static PreparedAudio decodeFile(Path input) throws Exception {
		try {
			return decodeJavaSound(input);
		} catch (UnsupportedAudioFileException ex) {
			return decodeWithFfmpeg(input, ex);
		}
	}

	private static PreparedAudio decodeJavaSound(Path input)
		throws UnsupportedAudioFileException, IOException, LineUnavailableException {
		try (AudioInputStream source = AudioSystem.getAudioInputStream(input.toFile())) {
			AudioFormat sourceFormat = source.getFormat();
			AudioFormat pcmFormat = new AudioFormat(
				AudioFormat.Encoding.PCM_SIGNED,
				sourceFormat.getSampleRate(),
				16,
				sourceFormat.getChannels(),
				sourceFormat.getChannels() * 2,
				sourceFormat.getSampleRate(),
				false
			);
			try (AudioInputStream pcm = AudioSystem.getAudioInputStream(pcmFormat, source)) {
				byte[] bytes = readAllBytes(pcm);
				double duration = bytes.length / (double) Math.max(1, pcmFormat.getFrameSize())
					/ pcmFormat.getSampleRate();
				return new PreparedAudio(input, bytes, pcmFormat, duration, null);
			}
		}
	}

	private static PreparedAudio decodeWithFfmpeg(Path input, Exception originalFailure)
		throws IOException, InterruptedException {
		if (!FfmpegService.isAvailable()) {
			throw new IOException("格式不受支持，且找不到 ffmpeg 进行解码兜底", originalFailure);
		}
		Exception lastFailure = originalFailure;
		for (int[] candidate : FFMPEG_CANDIDATES) {
			int sampleRate = candidate[0];
			int channels = candidate[1];
			try {
				byte[] bytes = FfmpegService.decodeToPcm(input, sampleRate, channels, MAX_PCM_BYTES);
				AudioFormat format = new AudioFormat(
					AudioFormat.Encoding.PCM_SIGNED, sampleRate, 16, channels,
					channels * 2, sampleRate, false);
				double duration = bytes.length / (double) (channels * 2) / sampleRate;
				return new PreparedAudio(input, bytes, format, duration, null);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw ex;
			} catch (Exception ex) {
				lastFailure = ex;
			}
		}
		throw new IOException("ffmpeg 解码失败（所有格式均被拒绝）: " + lastFailure.getMessage(), lastFailure);
	}

	static byte[] readAllBytes(AudioInputStream stream) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream(1 << 20);
		byte[] buffer = new byte[8192];
		int read;
		while ((read = stream.read(buffer)) != -1) {
			if (Thread.currentThread().isInterrupted()) {
				throw new InterruptedIOException("音频解码被中断");
			}
			output.write(buffer, 0, read);
			if (output.size() > MAX_PCM_BYTES) {
				throw new IOException("音频过长，解码后内存占用过大");
			}
		}
		return output.toByteArray();
	}

	@Override
	public void close() {
		if (workerExecutor instanceof ExecutorService service) {
			service.shutdownNow();
		}
		synchronized (cache) {
			cache.clear();
			completedPreloads.clear();
			cacheBytes = 0;
		}
	}
}
