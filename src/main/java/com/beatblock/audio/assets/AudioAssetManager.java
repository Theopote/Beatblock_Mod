package com.beatblock.audio.assets;

import com.beatblock.BeatBlock;
import com.beatblock.audio.AnalysisSummary;
import com.beatblock.audio.AudioAnalysisService;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.analysis.AudioAnalysisEngine;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatmapFeatureTimelineAdapter;
import com.beatblock.audio.beatmap.BeatEvent;
import com.beatblock.audio.beatmap.Beatmap;
import com.beatblock.audio.beatmap.BeatmapMeta;
import com.beatblock.audio.beatmap.FrequencyBand;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * 音频资产管理器：维护「音频解析」面板的数据源，并编排
 * {@link AudioAssetPathNormalizer}、{@link AudioAssetQueueCoordinator}、{@link AudioAssetStepMapper}
 * 与外部 {@link AudioAnalysisService}。
 */
public final class AudioAssetManager {

	private static final Logger LOGGER = LoggerFactory.getLogger(AudioAssetManager.class);
	private static final AudioAssetManager INSTANCE = new AudioAssetManager();

	public static AudioAssetManager getInstance() {
		return INSTANCE;
	}

	private final List<AudioAsset> assets = new CopyOnWriteArrayList<>();
	private final Map<String, Future<?>> analysisTasks = new ConcurrentHashMap<>();
	/** In-memory path-key → asset-id aliases registered at bind time (no FS probes on lookup). */
	private final Map<String, String> pathKeyToAssetId = new ConcurrentHashMap<>();
	private final AudioAssetQueueCoordinator queueCoordinator = new AudioAssetQueueCoordinator();
	private @Nullable AudioAsset currentDragAsset;
	private @Nullable ConversionRequestHandler conversionRequestHandler;
	private Supplier<BeatBlockContext> contextSource = BeatBlock::getContext;

	private AudioAssetManager() {}

	public void bindContext(Supplier<BeatBlockContext> source) {
		this.contextSource = source != null ? source : BeatBlock::getContext;
	}

	static void resetContextBindingForTests() {
		INSTANCE.bindContext(BeatBlock::getContext);
	}

	private BeatBlockContext ctx() {
		return contextSource.get();
	}

	private @Nullable AudioAnalysisService externalAnalyzer() {
		return ctx().externalAudioAnalyzer();
	}

	public List<AudioAsset> getAssets() {
		return Collections.unmodifiableList(assets);
	}

	public @Nullable AudioAsset getCurrentDragAsset() {
		return currentDragAsset;
	}

	public void setCurrentDragAsset(@Nullable AudioAsset asset) {
		this.currentDragAsset = asset;
	}

	public @Nullable AudioAsset findById(@Nullable String id) {
		if (id == null || id.isBlank()) return null;
		for (AudioAsset asset : assets) {
			if (id.equals(asset.getId())) return asset;
		}
		return null;
	}

	/**
	 * Memory-only lookup by a path key registered at import/bind time.
	 * Does not touch the filesystem.
	 */
	public @Nullable AudioAsset findByPathKey(@Nullable String pathKey) {
		if (pathKey == null || pathKey.isBlank()) return null;
		String id = pathKeyToAssetId.get(pathKey);
		return id != null ? findById(id) : null;
	}

	/** Register an additional in-memory path alias for an existing asset (bind-time only). */
	public void registerPathAlias(@Nullable AudioAsset asset, @Nullable String pathKey) {
		if (asset == null || pathKey == null || pathKey.isBlank()) return;
		pathKeyToAssetId.put(pathKey, asset.getId());
	}

	private void registerAssetPathKeys(AudioAsset asset, @Nullable Path lexicalPath, @Nullable Path realPath) {
		if (asset == null) return;
		if (lexicalPath != null) {
			String lexicalKey = pathKeyOf(lexicalPath);
			if (lexicalKey != null) pathKeyToAssetId.put(lexicalKey, asset.getId());
		}
		if (realPath != null) {
			String realKey = pathKeyOf(realPath);
			if (realKey != null) pathKeyToAssetId.put(realKey, asset.getId());
		}
	}

	private void unregisterAssetPathKeys(String assetId) {
		pathKeyToAssetId.entrySet().removeIf(e -> assetId.equals(e.getValue()));
	}

	static @Nullable String pathKeyOf(@Nullable Path path) {
		if (path == null) return null;
		try {
			return path.toAbsolutePath().normalize().toString();
		} catch (RuntimeException ex) {
			return null;
		}
	}

	public void setConversionRequestHandler(@Nullable ConversionRequestHandler conversionRequestHandler) {
		this.conversionRequestHandler = conversionRequestHandler;
	}

	public boolean requestConvertToMp3(AudioAsset asset) {
		if (asset == null || asset.getPath() == null) return false;
		if (conversionRequestHandler == null) {
			LOGGER.info("BeatBlock AudioAssetManager: 转换请求已记录（尚未接入转换器） file={}", asset.getPath());
			return false;
		}
		conversionRequestHandler.requestConversion(asset, "mp3");
		return true;
	}

	public @Nullable AudioAsset addFromPath(@Nullable String pathStr) {
		if (pathStr == null || pathStr.isEmpty()) return null;
		Path normalized = AudioAssetPathNormalizer.normalizeAudioPath(pathStr);
		if (normalized == null) {
			LOGGER.warn("BeatBlock AudioAssetManager: 无法解析路径: {}", pathStr);
			return null;
		}
		if (!AudioAssetPathNormalizer.isSupportedAudioFile(normalized)) {
			LOGGER.warn("BeatBlock AudioAssetManager: 不支持的音频格式: {}", normalized);
			return null;
		}
		Path path;
		try {
			path = AudioPathPolicy.resolveImport(normalized.toString());
		} catch (Exception ex) {
			LOGGER.warn("BeatBlock AudioAssetManager: 路径策略拒绝: {} reason={}", pathStr, ex.toString());
			return null;
		}
		return registerNewAsset(normalized, path);
	}

	/**
	 * Register an asset that must resolve under the owning project directory
	 * ({@link AudioPathPolicy#resolveEmbedded}). Does not grant explicit-import privileges.
	 */
	public @Nullable AudioAsset addFromEmbeddedPath(@Nullable String pathStr, @Nullable Path projectRoot) {
		if (pathStr == null || pathStr.isEmpty() || projectRoot == null) return null;
		Path path;
		try {
			path = AudioPathPolicy.resolveEmbedded(pathStr, projectRoot);
		} catch (Exception ex) {
			LOGGER.warn("BeatBlock AudioAssetManager: 工程内嵌路径拒绝: {} root={} reason={}",
				pathStr, projectRoot, ex.toString());
			return null;
		}
		if (!AudioAssetPathNormalizer.isSupportedAudioFile(path)) {
			LOGGER.warn("BeatBlock AudioAssetManager: 不支持的音频格式: {}", path);
			return null;
		}
			// Embedded assets must identity-match on the resolved real path only (BB-052).
			return registerNewAssetFromResolvedPath(path);
		}

		/** Register by verified absolute path; never reuse via unscoped relative lexical keys. */
		private AudioAsset registerNewAssetFromResolvedPath(Path realPath) {
			AudioAsset existing = findByPathKey(pathKeyOf(realPath));
			if (existing != null) return existing;
			AudioAsset asset = new AudioAsset(realPath);
			assets.add(asset);
			registerAssetPathKeys(asset, null, realPath);
			return asset;
		}

		private AudioAsset registerNewAsset(@Nullable Path lexicalPath, Path realPath) {
			AudioAsset existing = findByPathKey(pathKeyOf(realPath));
			if (existing != null) return existing;
			if (lexicalPath != null) {
				existing = findByPathKey(pathKeyOf(lexicalPath));
				if (existing != null) {
					registerAssetPathKeys(existing, lexicalPath, realPath);
					return existing;
				}
			}
			AudioAsset asset = new AudioAsset(realPath);
			assets.add(asset);
			registerAssetPathKeys(asset, lexicalPath, realPath);
			return asset;
		}

	public boolean isSupportedAudioPath(String rawPath) {
		return AudioAssetPathNormalizer.isSupportedAudioFile(AudioAssetPathNormalizer.normalizeAudioPath(rawPath));
	}

	public String getSupportedAudioExtensionsLabel() {
		return AudioAssetPathNormalizer.supportedExtensionsLabel();
	}

	public void remove(String id) {
		if (id == null) return;
		AudioAnalysisService service = externalAnalyzer();
		if (service != null) {
			service.cancelAnalysis(id);
		}
		analysisTasks.remove(id);
		unregisterAssetPathKeys(id);
		assets.removeIf(a -> id.equals(a.getId()));
		try {
			BeatBlockContext context = ctx();
			var editor = context != null ? context.timelineEditor() : null;
			if (editor != null) {
				editor.invalidateDenseAnalysisForAsset(id);
			}
		} catch (RuntimeException ignored) {
			// Tests / early bootstrap may lack a live context.
		}
	}

	/** 结构化重分析结果，避免 UI 依赖本地化文案子串判断成败。 */
	public record ReanalyzeResult(boolean ok, String message) {
		public ReanalyzeResult {
			message = message != null ? message : "";
		}
	}

	public String clearCacheAndReanalyze(AudioAsset asset) {
		AudioAnalysisService analyzer = externalAnalyzer();
		AudioAnalysisMode mode = analyzer != null && analyzer.isUseDemucs()
			? AudioAnalysisMode.DEMUCS
			: AudioAnalysisMode.BASIC;
		return clearCacheAndReanalyzeResult(asset, mode).message();
	}

	public String clearCacheAndReanalyze(AudioAsset asset, AudioAnalysisMode mode) {
		return clearCacheAndReanalyzeResult(asset, mode).message();
	}

	public ReanalyzeResult clearCacheAndReanalyzeResult(AudioAsset asset, AudioAnalysisMode mode) {
		if (asset == null) return new ReanalyzeResult(false, BBTexts.get("beatblock.audio.invalid_asset"));
		Path assetPath = asset.getPath();
		if (assetPath == null) return new ReanalyzeResult(false, BBTexts.get("beatblock.audio.invalid_asset"));
		AudioAnalysisService service = externalAnalyzer();
		if (service == null) return new ReanalyzeResult(false, BBTexts.get("beatblock.audio.analyzer_uninitialized"));

		String assetId = asset.getId();
		service.cancelAnalysis(assetId);
		analysisTasks.remove(assetId);
		if (asset.getStatus() == AudioAssetStatus.QUEUED || asset.getStatus() == AudioAssetStatus.ANALYZING) {
			asset.setStatus(AudioAssetStatus.PENDING);
			asset.setQueueTicket(-1L);
			asset.setAnalysisPhase(AudioAnalysisPhase.PENDING);
			asset.setProcessingStatusText(null);
		}

		AudioAnalysisMode resolvedMode = mode != null ? mode : AudioAnalysisMode.BASIC;
		int removed = service.clearAllAnalysisCacheForAudio(assetPath);
		startAnalysis(asset, resolvedMode);
		return new ReanalyzeResult(true, BBTexts.get("beatblock.audio.cache_cleared_reanalyze", removed, resolvedMode.label()));
	}

	public int getQueuePosition(String assetId) {
		return queueCoordinator.getQueuePosition(assets, assetId);
	}

	public void moveQueueUp(String assetId) {
		queueCoordinator.moveQueueUp(assets, assetId);
	}

	public void moveQueueDown(String assetId) {
		queueCoordinator.moveQueueDown(assets, assetId);
	}

	public boolean canMoveQueueUp(String assetId) {
		return queueCoordinator.canMoveQueueUp(assets, assetId);
	}

	public boolean canMoveQueueDown(String assetId) {
		return queueCoordinator.canMoveQueueDown(assets, assetId);
	}

	public void moveQueueBefore(String movingAssetId, String targetAssetId) {
		queueCoordinator.moveQueueBefore(assets, movingAssetId, targetAssetId);
	}

	public int getQueuedCount() {
		return queueCoordinator.getQueuedCount(assets);
	}

	public void startAnalysis(AudioAsset asset) {
		AudioAnalysisService analyzer = externalAnalyzer();
		AudioAnalysisMode mode = analyzer != null && analyzer.isUseDemucs()
			? AudioAnalysisMode.DEMUCS
			: AudioAnalysisMode.BASIC;
		startAnalysis(asset, mode);
	}

	public void startAnalysis(AudioAsset asset, AudioAnalysisMode requestedMode) {
		if (asset == null) return;
		Path path = asset.getPath();
		if (path == null) return;
		if (asset.getStatus() == AudioAssetStatus.QUEUED || analysisTasks.containsKey(asset.getId())) {
			return;
		}
		asset.setStatus(AudioAssetStatus.QUEUED);
		asset.setAnalysisPhase(AudioAnalysisPhase.QUEUED);
		asset.setQueueTicket(queueCoordinator.allocateTicket());
		asset.setAnalysisProgressPercent(0);
		asset.setProcessingStatusText(BBTexts.get("beatblock.audio.queued"));
		asset.setBeatmap(null);
		asset.setFeatureTimeline(null);
		asset.getFinishedSteps().clear();
		asset.setErrorMessage(null);
		asset.setInfoMessage(null);
		asset.setRequestedAnalysisMode(requestedMode != null ? requestedMode : AudioAnalysisMode.BASIC);
		asset.setResolvedAnalysisMode(null);
		asset.setCacheSource("");

		AudioAnalysisService service = externalAnalyzer();
		if (service == null) {
			asset.setStatus(AudioAssetStatus.FAILED);
			asset.setAnalysisPhase(AudioAnalysisPhase.FAILED);
			asset.setQueueTicket(-1L);
			asset.setErrorMessage(BBTexts.get("beatblock.audio.analyzer_uninitialized"));
			return;
		}

		Future<?> task = service.analyze(
			asset.getId(),
			path,
			(step, pct) -> AudioAssetStepMapper.applyStepProgress(asset, step, pct),
			beatmap -> onAnalysisSucceeded(asset, beatmap),
			err -> onAnalysisFailed(asset, path, err),
			summary -> applySummary(asset, summary),
			() -> {
				asset.setStatus(AudioAssetStatus.ANALYZING);
				asset.setAnalysisPhase(AudioAnalysisPhase.ENVIRONMENT);
				asset.setQueueTicket(-1L);
				asset.setProcessingStatusText(BBTexts.get("beatblock.audio.analyzing"));
			},
			asset.getRequestedAnalysisMode() == AudioAnalysisMode.DEMUCS
		);
		analysisTasks.put(asset.getId(), task);
	}

	static boolean looksLikeUnsupportedAudioFormat(Path audioPath, String raw) {
		return AudioAssetStepMapper.looksLikeUnsupportedAudioFormat(audioPath, raw);
	}

	private void onAnalysisSucceeded(AudioAsset asset, Beatmap beatmap) {
		asset.setBeatmap(beatmap);
		asset.setAnalysisProgressPercent(100);
		asset.setProcessingStatusText(null);
		asset.setQueueTicket(-1L);
		BeatmapMeta meta = beatmap.meta;
		asset.setDurationSeconds(meta.durationMs() / 1000.0);
		asset.setSampleRate(meta.sampleRate());
		asset.setBpm((float) meta.bpm());
		asset.setBeatCount(beatmap.beats.size());
		asset.setSectionCount(beatmap.sections.size());

		int low = 0, mid = 0, high = 0;
		for (BeatEvent e : beatmap.beats) {
			if (e.band() == FrequencyBand.LOW) low++;
			else if (e.band() == FrequencyBand.MID) mid++;
			else if (e.band() == FrequencyBand.HIGH) high++;
		}
		asset.setLowCount(low);
		asset.setMidCount(mid);
		asset.setHighCount(high);
		asset.setResolvedAnalysisMode(meta.hasStemSeparation() ? AudioAnalysisMode.DEMUCS : AudioAnalysisMode.BASIC);
		if (asset.getCacheSource() == null || asset.getCacheSource().isBlank()) {
			asset.setCacheSource("unknown");
		}
		syncMusicAnalysisFromBeatmap(asset, beatmap);
		asset.setStatus(AudioAssetStatus.COMPLETED);
		asset.setAnalysisPhase(AudioAnalysisPhase.COMPLETED);
		analysisTasks.remove(asset.getId());
	}

	private void onAnalysisFailed(AudioAsset asset, Path path, String err) {
		LOGGER.warn("BeatBlock AudioAssetManager: 外部解析失败: {}", err);
		asset.setStatus(AudioAssetStatus.FAILED);
		asset.setAnalysisPhase(AudioAnalysisPhase.FAILED);
		asset.setAnalysisProgressPercent(0);
		asset.setProcessingStatusText(null);
		asset.setQueueTicket(-1L);
		asset.setErrorMessage(AudioAssetStepMapper.normalizeErrorMessage(path, err));
		analysisTasks.remove(asset.getId());
	}

	private static void applySummary(AudioAsset asset, AnalysisSummary summary) {
		if (summary.durationMs() > 0) asset.setDurationSeconds(summary.durationMs() / 1000.0);
		if (summary.bpm() > 0) asset.setBpm(summary.bpm());
		if (summary.beatCount() >= 0) asset.setBeatCount(summary.beatCount());
		if (summary.sectionCount() >= 0) asset.setSectionCount(summary.sectionCount());
		asset.setResolvedAnalysisMode(
			"demucs".equalsIgnoreCase(summary.separationMode()) ? AudioAnalysisMode.DEMUCS : AudioAnalysisMode.BASIC
		);
		asset.setCacheSource(summary.cacheSource());
	}

	private void syncMusicAnalysisFromBeatmap(AudioAsset asset, Beatmap beatmap) {
		AudioFeatureTimeline features = BeatmapFeatureTimelineAdapter.fromBeatmap(beatmap);
		if (features == null) return;
		asset.setFeatureTimeline(features);
		try {
			AudioAnalysisEngine engine = ctx().audioAnalysisEngine();
			if (engine != null) {
				engine.bindLastFeatureTimeline(features);
			}
		} catch (RuntimeException ex) {
			LOGGER.debug("BeatBlock AudioAssetManager: bind feature timeline skipped: {}", ex.toString());
		}
	}

	@FunctionalInterface
	public interface ConversionRequestHandler {
		void requestConversion(AudioAsset asset, String targetFormat);
	}
}
