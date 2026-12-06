package com.beatblock.timeline.rendering;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.project.ProjectSessionState;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** 高分辨率特征补全与 beatmap 分析完成后的自动回填。 */
public final class TimelineDenseFeatureApplier {

	private static final Logger LOGGER = LoggerFactory.getLogger(TimelineDenseFeatureApplier.class);
	private static final long DENSE_FAILURE_COOLDOWN_MS = 30_000L;
	private static final long PENDING_DENSE_PAYLOAD_TTL_MS = 120_000L;

	private final ExecutorService denseFeatureExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "beatblock-dense-feature");
		t.setDaemon(true);
		return t;
	});
	private volatile boolean denseFeatureExecutorShutdown;
	private final ConcurrentMap<String, DenseApplyPayload> pendingDenseApplies = new ConcurrentHashMap<>();
	/** In-flight analysis generation tokens; old tasks must not clear newer entries. */
	private final ConcurrentMap<String, Long> denseAnalysisInFlight = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, Long> denseAnalysisFailureUntilMs = new ConcurrentHashMap<>();
	private final AtomicLong analysisGeneration = new AtomicLong();
	private String lastAutoAppliedBeatmapSignature;

	private record DenseApplyPayload(
		AudioAsset asset,
		AudioFeatureTimeline feature,
		String projectId,
		String assetId,
		long generation,
		long createdAtMs
	) {}

	public void resetAutoApplySignature() {
		lastAutoAppliedBeatmapSignature = null;
	}

	/** Drop pending / in-flight work that belongs to another project session. */
	public void clearPendingForProjectSwitch() {
		pendingDenseApplies.clear();
		denseAnalysisInFlight.clear();
		denseAnalysisFailureUntilMs.clear();
		analysisGeneration.incrementAndGet();
		lastAutoAppliedBeatmapSignature = null;
	}

	public void applyPendingUpdates(BeatBlockContext context, Timeline timeline) {
		if (pendingDenseApplies.isEmpty()) return;
		pruneStalePendingDenseApplies();
		if (timeline == null || pendingDenseApplies.isEmpty()) return;
		String assetId = currentAudioAssetId(timeline);
		if (assetId == null) return;
		String projectId = ProjectSessionState.get().projectId();
		String key = analysisKey(projectId, assetId);
		DenseApplyPayload payload = pendingDenseApplies.remove(key);
		if (payload != null) {
			applyDenseFeatureData(context, timeline, payload);
		}
	}

	public void tryAutoApplyAnalyzedBeatmap(TimelineAudioDropHost host, Timeline timeline) {
		if (host == null || timeline == null || host.context().audioAnalysisEngine() == null) return;
		String timelineAudioKey = TimelineAudioFeatureFillSupport.getTimelineAudioPathKey(timeline);
		if (timelineAudioKey == null) return;

		Object awaitingRaw = timeline.getMetadata("awaitingAnalyzedBeatmap");
		String awaitingKey = awaitingRaw != null
			? TimelineAudioFeatureFillSupport.normalizeAudioPath(awaitingRaw.toString()) : null;
		if (!Objects.equals(awaitingKey, timelineAudioKey)) return;

		Object assetIdMeta = timeline.getMetadata("audioAssetId");
		String assetId = assetIdMeta != null ? String.valueOf(assetIdMeta) : null;
		AudioAsset matched = TimelineAudioFeatureFillSupport.findAssetByIdOrKey(assetId, timelineAudioKey);
		if (matched == null || matched.getBeatmap() == null) return;

			String signature = TimelineAudioFeatureFillSupport.buildBeatmapApplySignature(timelineAudioKey, matched.getBeatmap());
			if (Objects.equals(signature, lastAutoAppliedBeatmapSignature)) return;

			double prevDuration = timeline.getDurationSeconds();
			Map<String, TimelineAudioFeatureFillSupport.SavedFeatureTrack> savedFeatureEvents =
				TimelineAudioFeatureFillSupport.saveFeatureEvents(timeline);
			Objects.requireNonNull(host.context().audioAnalysisEngine()).fillTimelineFromBeatmap(
				timeline, matched.getBeatmap(), matched.getFeatureTimeline());
			List<double[]> windows = TimelineAudioFeatureFillSupport.remapFeatureEventsForAudioClips(
				timeline, matched.getId(), timelineAudioKey);
			TimelineAudioFeatureFillSupport.restoreFeatureEvents(
				timeline,
				TimelineAudioFeatureFillSupport.filterSavedOutsideWindows(savedFeatureEvents, windows));
			timeline.setDurationSeconds(prevDuration);
		requestEnrichment(host.context(), timeline, matched);
		host.bindStemAudioIfDemucs(matched.getBeatmap());
		timeline.setMetadata("awaitingAnalyzedBeatmap", null);
		lastAutoAppliedBeatmapSignature = signature;
		host.syncClockDuration();
		LOGGER.info("BeatBlock Timeline: auto-applied analyzed beatmap path={}", matched.getPath());
	}

	public void requestEnrichment(BeatBlockContext context, Timeline timeline, AudioAsset asset) {
		if (timeline == null || asset == null || context == null || context.audioAnalysisEngine() == null) return;
		if (denseFeatureExecutorShutdown) return;

		String assetId = asset.getId();
		if (assetId == null || assetId.isBlank()) return;
		String projectId = ProjectSessionState.get().projectId();
		String key = analysisKey(projectId, assetId);
		long now = System.currentTimeMillis();
		Long failureUntil = denseAnalysisFailureUntilMs.get(key);
		if (failureUntil != null && failureUntil > now) return;

		AudioFeatureTimeline cachedFeature = asset.getFeatureTimeline();
		if (cachedFeature != null) {
			denseAnalysisFailureUntilMs.remove(key);
			long generation = analysisGeneration.incrementAndGet();
			applyDenseFeatureData(context, timeline, new DenseApplyPayload(
				asset, cachedFeature, projectId, assetId, generation, now));
			return;
		}

			Path audioPath = asset.getPath();
			if (audioPath == null) return;
			// Reserve in-flight slot first; only bump generation after we own the slot.
			if (denseAnalysisInFlight.putIfAbsent(key, Long.MIN_VALUE) != null) return;
			long generation = analysisGeneration.incrementAndGet();
			denseAnalysisInFlight.put(key, generation);
			try {
				denseFeatureExecutor.submit(() -> {
					try {
						AudioFeatureTimeline analyzed = context.audioAnalysisEngine().analyze(audioPath);
						if (analyzed == null) {
							denseAnalysisFailureUntilMs.put(key, System.currentTimeMillis() + DENSE_FAILURE_COOLDOWN_MS);
							LOGGER.warn(
								"BeatBlock Timeline: dense feature enrichment returned null path={} (cooldown={}ms)",
								audioPath, DENSE_FAILURE_COOLDOWN_MS);
							return;
						}
						commitAnalyzedIfCurrent(asset, analyzed, projectId, assetId, generation);
					} catch (Exception e) {
						denseAnalysisFailureUntilMs.put(key, System.currentTimeMillis() + DENSE_FAILURE_COOLDOWN_MS);
						LOGGER.warn("BeatBlock Timeline: dense feature enrichment failed path={} reason={}", audioPath, e.toString());
					} finally {
						denseAnalysisInFlight.remove(key, generation);
					}
				});
			} catch (RuntimeException submitFailed) {
				denseAnalysisInFlight.remove(key, generation);
				throw submitFailed;
			}
		}

	/**
	 * Persist analyzed features onto the asset and enqueue timeline apply only when the
	 * task generation / project / asset identity still match.
	 *
	 * @return true when the asset was updated
	 */
	boolean commitAnalyzedIfCurrent(
		@Nullable AudioAsset asset,
		@Nullable AudioFeatureTimeline analyzed,
		@Nullable String projectId,
		@Nullable String assetId,
		long generation
	) {
		if (asset == null || analyzed == null || assetId == null || assetId.isBlank()) return false;
		if (generation != analysisGeneration.get()) return false;
		if (!Objects.equals(ProjectSessionState.get().projectId(), projectId != null ? projectId : "")) {
			return false;
		}
		if (!Objects.equals(asset.getId(), assetId)) return false;
		String key = analysisKey(projectId, assetId);
		asset.setFeatureTimeline(analyzed);
		denseAnalysisFailureUntilMs.remove(key);
		pendingDenseApplies.put(key, new DenseApplyPayload(
			asset, analyzed, projectId != null ? projectId : "", assetId, generation, System.currentTimeMillis()));
		return true;
	}

	public void invalidateAsset(@Nullable String assetId) {
		if (assetId == null || assetId.isBlank()) return;
		String suffix = "|" + assetId;
		pendingDenseApplies.entrySet().removeIf(e -> e.getKey().endsWith(suffix));
		denseAnalysisInFlight.entrySet().removeIf(e -> e.getKey().endsWith(suffix));
		denseAnalysisFailureUntilMs.entrySet().removeIf(e -> e.getKey().endsWith(suffix));
		analysisGeneration.incrementAndGet();
	}

	/** Package test hook: enqueue a finished analysis payload without filesystem work. */
	void enqueuePendingForTests(
		@Nullable AudioAsset asset,
		@Nullable AudioFeatureTimeline feature,
		@Nullable String projectId,
		long generation
	) {
		if (asset == null || feature == null || asset.getId() == null) return;
		String id = asset.getId();
		String pid = projectId != null ? projectId : "";
		pendingDenseApplies.put(
			analysisKey(pid, id),
			new DenseApplyPayload(asset, feature, pid, id, generation, System.currentTimeMillis())
		);
	}

	long currentAnalysisGenerationForTests() {
		return analysisGeneration.get();
	}

	public void shutdown() {
		if (denseFeatureExecutorShutdown) {
			LOGGER.debug("BeatBlock Timeline: dense feature executor already shut down");
			return;
		}
		int pendingCount = pendingDenseApplies.size();
		int inflightCount = denseAnalysisInFlight.size();
		int cooldownCount = denseAnalysisFailureUntilMs.size();
		denseFeatureExecutorShutdown = true;
		pendingDenseApplies.clear();
		denseAnalysisInFlight.clear();
		denseAnalysisFailureUntilMs.clear();
		denseFeatureExecutor.shutdownNow();
		LOGGER.info(
			"BeatBlock Timeline: dense feature executor shutdown (pending={}, inflight={}, cooldown={})",
			pendingCount,
			inflightCount,
			cooldownCount
		);
	}

	private void pruneStalePendingDenseApplies() {
		long now = System.currentTimeMillis();
		pendingDenseApplies.entrySet().removeIf(e -> now - e.getValue().createdAtMs() > PENDING_DENSE_PAYLOAD_TTL_MS);
	}

	private void applyDenseFeatureData(BeatBlockContext context, Timeline timeline, DenseApplyPayload payload) {
		if (timeline == null || payload == null || context.audioAnalysisEngine() == null) return;
		if (payload.generation() != analysisGeneration.get()) return;
		String projectId = ProjectSessionState.get().projectId();
		if (!Objects.equals(projectId, payload.projectId())) return;
		String currentAssetId = currentAudioAssetId(timeline);
		if (!Objects.equals(currentAssetId, payload.assetId())) return;
		if (AudioAssetManager.getInstance().findById(payload.assetId()) == null) return;

		AudioAsset asset = payload.asset();
		AudioFeatureTimeline feature = payload.feature();
		if (asset == null || feature == null) return;

		String timelineAudioKey = TimelineAudioFeatureFillSupport.getTimelineAudioPathKey(timeline);
		AudioAsset bound = TimelineAudioFeatureFillSupport.findAssetByIdOrKey(currentAssetId, timelineAudioKey);
		if (bound == null || !Objects.equals(bound.getId(), asset.getId())) return;

			String expectedAudioKey = TimelineAudioFeatureFillSupport.buildAudioAssetKey(asset);
			String remapKey = expectedAudioKey != null ? expectedAudioKey : timelineAudioKey;
			double prevDuration = timeline.getDurationSeconds();
			Map<String, TimelineAudioFeatureFillSupport.SavedFeatureTrack> savedFeatureEvents =
				TimelineAudioFeatureFillSupport.saveFeatureEvents(timeline);
			context.audioAnalysisEngine().fillTimelineFromFeature(timeline, feature, asset.getSampleRate());
			List<double[]> windows = TimelineAudioFeatureFillSupport.remapFeatureEventsForAudioClips(
				timeline, asset.getId(), remapKey);
			TimelineAudioFeatureFillSupport.restoreFeatureEvents(
				timeline,
				TimelineAudioFeatureFillSupport.filterSavedOutsideWindows(savedFeatureEvents, windows));
			timeline.setDurationSeconds(prevDuration);
		if (asset.getBeatmap() != null) {
			timeline.setMetadata("bpm", asset.getBeatmap().meta.bpm());
			timeline.setMetadata("beatCount", asset.getBeatmap().beats.size());
		}
		if (context.timelineEditor() != null) {
			context.timelineEditor().syncClockDuration();
		}
	}

	private static @Nullable String currentAudioAssetId(@Nullable Timeline timeline) {
		if (timeline == null) return null;
		Object raw = timeline.getMetadata("audioAssetId");
		if (raw == null) return null;
		String id = String.valueOf(raw);
		return id.isBlank() ? null : id;
	}

	private static String analysisKey(@Nullable String projectId, String assetId) {
		return (projectId != null ? projectId : "") + "|" + assetId;
	}
}
