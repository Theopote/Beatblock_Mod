package com.beatblock.timeline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.timeline.playback.GlobalEventPayloadCodec;
import com.beatblock.client.ClientThreadGuard;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 时间线根对象：名称、时长、轨道列表、元数据。单一时序数据源，替代原 TimelineModel。
 * <p>
 * 线程模型：结构编辑限于客户端 game/render 线程；共享轨道、标记与事件缓存使用快照发布，
 * 跨对象复合命令仍须串行执行。详见 {@code docs/playback-compiler.md}。
 * {@link ConcurrentHashMap} 仅用于 metadata，以支持异步分析回调写入 BPM 等标量键（非整树线程安全）。
 */
public class Timeline {

	public static final String TRACK_ID_AUDIO = "audio";
	public static final String TRACK_ID_ANIMATION_BLOCK = "animation_block";
	public static final String TRACK_ID_ANIMATION_AUTO = "animation_auto";
	public static final String TRACK_ID_ANIMATION_BLOCK_FEATURE_PREFIX = "animation_block_feature_";
	public static final String TRACK_ID_CAMERA = "camera";
	public static final String TRACK_ID_GLOBAL = "global";
	public static final String TRACK_ID_BUILD_REVERSE = "build_reverse";

	private volatile String name = "";
	private volatile double durationSeconds = 0;
	private final List<Track> tracks = new CopyOnWriteArrayList<>();
	private final Map<String, Object> metadata = new ConcurrentHashMap<>();
	private final List<TimelineMarker> markers = new CopyOnWriteArrayList<>();
	/**
	 * 统一舞台事件缓存（block / auto / build / feature 轨合并，按时间升序）。
	 * 播放器应优先使用 {@link #getStageEvents()}，避免维护多套扫描循环。
	 */
	private final Object animationCacheLock = new Object();
	private volatile AnimationEventCache animationEventCache = AnimationEventCache.empty();
	private volatile boolean animationCachesDirty = true;
	/** 每次舞台事件缓存重建递增，供播放游标在编辑后回退重扫。 */
	private final AtomicInteger stageEventsGeneration = new AtomicInteger();
	/**
	 * 文档修订号：任何影响 {@link com.beatblock.timeline.playback.TimelineCompiler} 输出的变更均递增。
	 * 用于 Export Preflight 冻结快照 freshness（比 {@link #stageEventsGeneration} 更广）。
	 */
	private final AtomicLong documentGeneration = new AtomicLong(0);

	private static void requireClientThread() {
		ClientThreadGuard.assertClientThread();
	}

	public @NonNull String getName() { return name; }
	public void setName(@Nullable String name) {
		requireClientThread();
		this.name = name != null ? name : "";
		markDocumentContentChanged();
	}
	public double getDurationSeconds() { return durationSeconds; }
	public void setDurationSeconds(double durationSeconds) {
		requireClientThread();
		com.beatblock.timeline.util.TimeUtils.requireFinite(durationSeconds, "durationSeconds");
		this.durationSeconds = Math.max(0, durationSeconds);
		markDocumentContentChanged();
	}
	public @NonNull List<Track> getTracks() { return List.copyOf(tracks); }
		public void addTrack(@Nullable Track track) {
			requireClientThread();
			if (track != null) {
				tracks.add(track);
				markAnimationEventsDirty(track.getId());
				markDocumentContentChanged();
			}
		}

		/** EE.1: insert at document list index (stable track order). */
		public void insertTrackAt(int index, @Nullable Track track) {
			requireClientThread();
			if (track == null) return;
			int at = Math.max(0, Math.min(index, tracks.size()));
			tracks.add(at, track);
			markAnimationEventsDirty(track.getId());
			markDocumentContentChanged();
		}

		/**
		 * EE.1 / EE-119: reorder-only — the track id set must match the current document exactly.
		 * Use {@link #addTrack}, {@link #removeTrack}, and {@link #insertTrackAt} to add or remove tracks.
		 *
		 * @return false when validation fails and the list is left unchanged
		 */
		public boolean replaceTrackList(@NonNull List<Track> orderedTracks) {
			requireClientThread();
			if (!isSameTrackIdSet(tracks, orderedTracks)) {
				return false;
			}
			java.util.HashSet<String> seen = new java.util.HashSet<>();
			for (Track track : orderedTracks) {
				if (track == null) {
					return false;
				}
				String id = track.getId();
				if (id == null || id.isBlank() || !seen.add(id)) {
					return false;
				}
			}
			tracks.clear();
			tracks.addAll(orderedTracks);
			markAnimationEventsDirty();
			markDocumentContentChanged();
			return true;
		}

		private static boolean isSameTrackIdSet(List<Track> current, List<Track> next) {
			if (current.size() != next.size()) {
				return false;
			}
			java.util.HashSet<String> ids = new java.util.HashSet<>();
			for (Track t : current) {
				if (t == null || t.getId() == null || t.getId().isBlank()) {
					return false;
				}
				ids.add(t.getId());
			}
			if (ids.size() != current.size()) {
				return false;
			}
			for (Track t : next) {
				if (t == null || t.getId() == null || t.getId().isBlank()) {
					return false;
				}
				if (!ids.contains(t.getId())) {
					return false;
				}
			}
			return true;
		}

		public boolean removeTrack(@Nullable String trackId) {
			requireClientThread();
			boolean removed = tracks.removeIf(t -> trackId != null && trackId.equals(t.getId()));
			if (removed) {
				markAnimationEventsDirty(trackId);
				markDocumentContentChanged();
			}
			return removed;
		}
	public @Nullable Track getTrack(@Nullable String trackId) {
		for (Track t : tracks) if (trackId != null && trackId.equals(t.getId())) return t;
		return null;
	}
	public @Nullable Track getTrackByType(@NonNull TrackType type) {
		for (Track t : tracks) if (t.getType() == type) return t;
		return null;
	}
	public @NonNull Map<String, Object> getMetadata() { return Collections.unmodifiableMap(metadata); }
	public void setMetadata(@Nullable String key, @Nullable Object value) {
		if (key == null) return;
		Object previous = metadata.get(key);
		if (value == null) {
			if (!metadata.containsKey(key)) return;
			metadata.remove(key);
		} else if (metadata.containsKey(key) && java.util.Objects.equals(previous, value)) {
			return;
		} else {
			metadata.put(key, value);
		}
		if (isRuntimeOrUiMetadataKey(key)) return; // runtime/UI keys must not invalidate compile
		bumpDocumentGeneration();
	}
	/** Runtime/UI metadata never bumps documentGeneration (BB-120). */
	static boolean isRuntimeOrUiMetadataKey(@Nullable String key) {
		if (key == null || key.isBlank()) return false;
		return "activeAudioClipId".equals(key)
			|| "awaitingAnalyzedBeatmap".equals(key)
			|| key.startsWith("clipLabel_");
	}
	public @Nullable Object getMetadata(@Nullable String key) {
		return key != null ? metadata.get(key) : null;
	}
	public @NonNull List<TimelineMarker> getMarkers() { return List.copyOf(markers); }
	/** BPM（由音频分析填入 metadata["bpm"]），未设置时返回 0。 */
	public double getBpm() {
		Object v = metadata.get("bpm");
		if (v instanceof Number) return ((Number) v).doubleValue();
		return 0;
	}

	public boolean addMarker(@Nullable TimelineMarker marker) {
		requireClientThread();
		if (marker == null) return false;
		MarkerSectionPolicy.Collision collision = MarkerSectionPolicy.resolveForWrite(this, marker);
		if (collision.action() == MarkerSectionPolicy.CollisionAction.REJECT) {
			return false;
		}
		TimelineMarker existing = collision.existing();
		if (collision.action() == MarkerSectionPolicy.CollisionAction.REPLACE_EXISTING
			&& existing != null) {
			removeMarker(existing.getId());
		}
		markers.add(marker);
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		markDocumentContentChanged();
		return true;
	}

	public void clearMarkers() {
		requireClientThread();
		markers.clear();
		markDocumentContentChanged();
	}

	public void setMarkers(@Nullable List<TimelineMarker> newMarkers) {
		requireClientThread();
		markers.clear();
		if (newMarkers != null) {
			for (TimelineMarker marker : newMarkers) {
				addMarker(marker);
			}
		}
	}

	/**
	 * Snapshot restore: replace the marker list verbatim without {@link MarkerSectionPolicy}
	 * collision handling (BB-331). Returns {@code false} if any entry is null/invalid.
	 */
	public boolean restoreMarkersExact(@Nullable List<TimelineMarker> exactMarkers) {
		requireClientThread();
		List<TimelineMarker> next = new ArrayList<>();
		if (exactMarkers != null) {
			for (TimelineMarker marker : exactMarkers) {
				if (marker == null || marker.getId() == null || marker.getId().isBlank()) {
					return false;
				}
				next.add(new TimelineMarker(
					marker.getId(),
					marker.getTimeSeconds(),
					marker.getName(),
					marker.getType(),
					marker.getOrigin(),
					marker.getEditState()
				));
			}
		}
		markers.clear();
		markers.addAll(next);
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		markDocumentContentChanged();
		return true;
	}

	public int findMarkerIndexById(String markerId) {
		if (markerId == null || markerId.isBlank()) return -1;
		for (int i = 0; i < markers.size(); i++) {
			TimelineMarker marker = markers.get(i);
			if (markerId.equals(marker.getId())) return i;
		}
		return -1;
	}

	public boolean removeMarker(int index) {
		requireClientThread();
		if (index < 0 || index >= markers.size()) return false;
		markers.remove(index);
		markDocumentContentChanged();
		return true;
	}

	public boolean removeMarker(String markerId) {
		int index = findMarkerIndexById(markerId);
		return removeMarker(index);
	}

	public boolean updateMarker(int index, double timeSeconds, String name) {
		requireClientThread();
		if (index < 0 || index >= markers.size()) return false;
		TimelineMarker prev = markers.get(index);
		markers.set(index, prev.withFields(timeSeconds, name, prev.getType(), true));
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		markDocumentContentChanged();
		return true;
	}

	public boolean updateMarker(int index, double timeSeconds, String name, MarkerType type) {
		requireClientThread();
		if (index < 0 || index >= markers.size()) return false;
		TimelineMarker prev = markers.get(index);
		markers.set(index, prev.withFields(timeSeconds, name, type, true));
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		markDocumentContentChanged();
		return true;
	}

	public boolean updateMarker(String markerId, double timeSeconds, String name) {
		int index = findMarkerIndexById(markerId);
		if (index < 0) return false;
		TimelineMarker prev = markers.get(index);
		markers.set(index, prev.withFields(timeSeconds, name, prev.getType(), true));
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		return true;
	}

	public boolean updateMarker(String markerId, double timeSeconds, String name, MarkerType type) {
		int index = findMarkerIndexById(markerId);
		if (index < 0) return false;
		TimelineMarker prev = markers.get(index);
		markers.set(index, prev.withFields(timeSeconds, name, type, true));
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		return true;
	}

	/** 拖动预览：只改时间，不提升 {@link MarkerEditState}。 */
	public boolean updateMarkerTimeLive(String markerId, double timeSeconds) {
		requireClientThread();
		int index = findMarkerIndexById(markerId);
		if (index < 0) return false;
		TimelineMarker prev = markers.get(index);
		markers.set(index, prev.withTimeSeconds(timeSeconds, false));
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		return true;
	}

	/** 按 id 整对象替换（Command undo/redo 用）；保留 id 排序。SECTION 同时间冲突按 {@link MarkerSectionPolicy}。 */
	public boolean replaceMarker(@Nullable TimelineMarker marker) {
		requireClientThread();
		if (marker == null) return false;
		int index = findMarkerIndexById(marker.getId());
		if (index < 0) return false;
		MarkerSectionPolicy.Collision collision = MarkerSectionPolicy.resolveForWrite(this, marker);
		if (collision.action() == MarkerSectionPolicy.CollisionAction.REJECT) {
			return false;
		}
		TimelineMarker existing = collision.existing();
		if (collision.action() == MarkerSectionPolicy.CollisionAction.REPLACE_EXISTING
			&& existing != null) {
			removeMarker(existing.getId());
			index = findMarkerIndexById(marker.getId());
			if (index < 0) return false;
		}
		markers.set(index, marker);
		markers.sort(Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		markDocumentContentChanged();
		return true;
	}

	// ----- 便捷 API（兼容原 TimelineModel 读写） -----

	public @Nullable WaveformData getWaveform() {
		AudioTrackData ad = getAudioTrackData();
		return ad != null ? ad.getWaveform() : null;
	}
	public void setWaveform(@Nullable WaveformData waveform) {
		requireClientThread();
		AudioTrackData ad = getAudioTrackData();
		if (ad != null) ad.setWaveform(waveform);
	}

	// ── 特征轨道 API（kick / snare / hihat 等开放键） ─────────────────

	/**
	 * 向命名特征轨道追加事件（首次写入时自动创建轨道）。
	 *
	 * @param key   轨道键，如 "kick"、"snare"、"hihat"
	 * @param event 特征事件
	 */
	public void addFeatureEvent(String key, FeatureEvent event) {
		requireClientThread();
		AudioTrackData ad = getAudioTrackData();
		if (ad != null) ad.addFeatureEvent(key, event);
	}

	/**
	 * 向命名特征轨道追加事件，并指定显示名称（首次创建时生效）。
	 */
	public void addFeatureEvent(String key, String label, FeatureEvent event) {
		requireClientThread();
		AudioTrackData ad = getAudioTrackData();
		if (ad != null) ad.addFeatureEvent(key, label, event);
	}

	/** 获取指定 key 的特征轨道事件列表，不存在返回空列表。 */
	public List<FeatureEvent> getFeatureEvents(String key) {
		AudioTrackData ad = getAudioTrackData();
		if (ad == null) return List.of();
		FeatureTrack ft = ad.getFeatureTrack(key);
		return ft != null ? ft.getEvents() : List.of();
	}

	/** 获取所有命名特征轨道（保持插入顺序）。 */
	public java.util.Map<String, FeatureTrack> getFeatureTracks() {
		AudioTrackData ad = getAudioTrackData();
		if (ad == null) return Map.of();
		return ad.getFeatureTracks();
	}

	/** 是否包含任何命名特征轨道数据。 */
	public boolean hasFeatureTracks() {
		AudioTrackData ad = getAudioTrackData();
		return ad != null && ad.hasFeatureTracks();
	}

	/** 清空所有命名特征轨道（不清除遗留频段）。 */
	public void clearFeatureTracks() {
		requireClientThread();
		AudioTrackData ad = getAudioTrackData();
		if (ad != null) ad.clearFeatureTracks();
	}

	// ── 茎波形委托（Demucs 模式）──────────────────────────────────────────

	public void setStemWaveform(@Nullable String stemKey, @Nullable WaveformData data) {
		requireClientThread();
		AudioTrackData ad = getAudioTrackData();
		if (ad != null) ad.setStemWaveform(stemKey, data);
	}

	/** Clear Demucs stem waveform previews (e.g. before re-importing a basic beatmap). */
	public void clearStemWaveforms() {
		requireClientThread();
		AudioTrackData ad = getAudioTrackData();
		if (ad != null) ad.clearStemWaveforms();
	}

	public @Nullable WaveformData getStemWaveform(@Nullable String stemKey) {
		AudioTrackData ad = getAudioTrackData();
		return ad != null ? ad.getStemWaveform(stemKey) : null;
	}

	public java.util.Set<String> getStemWaveformKeys() {
		AudioTrackData ad = getAudioTrackData();
		return ad != null ? ad.getStemWaveformKeys() : java.util.Set.of();
	}

	public boolean hasStemWaveforms() {
		AudioTrackData ad = getAudioTrackData();
		return ad != null && ad.hasStemWaveforms();
	}

	/**
	 * 全部舞台动画事件（含手动方块轨、特征子轨、自动映射轨、建造还原/图层轨），按时间升序。
	 * 播放调度的权威列表。
	 */
	public @NonNull List<TimelineAnimationEvent> getStageEvents() {
		rebuildAnimationEventCachesIfNeeded();
		return animationEventCache.stageEvents();
	}

	/**
	 * 舞台事件缓存世代：每次脏重建后递增。播放器可据此在时间轴被编辑后把游标回退到 0 重扫。
	 */
	public int getStageEventsGeneration() {
		rebuildAnimationEventCachesIfNeeded();
		return stageEventsGeneration.get();
	}

	/** 文档修订号：Export Preflight / 冻结快照 freshness 判据。 */
	public long getDocumentGeneration() {
		return documentGeneration.get();
	}

	/** 任何影响 compile 输出的变更后递增（UI 提交与直接 API 均可调用）。 */
	public void bumpDocumentGeneration() {
		documentGeneration.incrementAndGet();
	}

	private void markDocumentContentChanged() {
		bumpDocumentGeneration();
	}

	/** 手动方块动画 + 特征子轨事件（UI / 兼容 API）。 */
	public List<TimelineAnimationEvent> getBlockAnimationEvents() {
		rebuildAnimationEventCachesIfNeeded();
		return animationEventCache.blockAnimation();
	}
	public void addBlockAnimationEvent(TimelineAnimationEvent e) { addAnimationEvent(TRACK_ID_ANIMATION_BLOCK, e); }
	public void clearBlockAnimationEvents() { clearClips(TRACK_ID_ANIMATION_BLOCK); }

	/** 自动映射轨事件（UI / 兼容 API）。 */
	public List<TimelineAnimationEvent> getAutoAnimationEvents() {
		rebuildAnimationEventCachesIfNeeded();
		return animationEventCache.autoAnimation();
	}
	public void addAutoAnimationEvent(TimelineAnimationEvent e) { addAnimationEvent(TRACK_ID_ANIMATION_AUTO, e); }
	public void clearAutoAnimationEvents() { clearClips(TRACK_ID_ANIMATION_AUTO); }

	/** 建造还原 / 建造图层轨事件（UI / 兼容 API）。 */
	public List<TimelineAnimationEvent> getBuildReverseEvents() {
		rebuildAnimationEventCachesIfNeeded();
		return animationEventCache.buildReverse();
	}
	public void clearBuildReverseEvents() { clearClips(TRACK_ID_BUILD_REVERSE); }

	public static String blockAnimationFeatureTrackId(String featureKey) {
		String safe = featureKey == null ? "unknown" : featureKey.trim();
		if (safe.isEmpty()) safe = "unknown";
		return TRACK_ID_ANIMATION_BLOCK_FEATURE_PREFIX + safe;
	}

	public static boolean isBlockAnimationFeatureTrackId(String trackId) {
		return trackId != null && trackId.startsWith(TRACK_ID_ANIMATION_BLOCK_FEATURE_PREFIX);
	}

	public static boolean isAnimationEventsTrackId(String trackId) {
		return TRACK_ID_ANIMATION_BLOCK.equals(trackId)
			|| TRACK_ID_ANIMATION_AUTO.equals(trackId)
			|| BuildLayerTrackSupport.isBuildLayerTrackId(trackId)
			|| isBlockAnimationFeatureTrackId(trackId)
			|| DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId);
	}

	public static String blockAnimationFeatureKeyFromTrackId(String trackId) {
		if (!isBlockAnimationFeatureTrackId(trackId)) return "";
		return trackId.substring(TRACK_ID_ANIMATION_BLOCK_FEATURE_PREFIX.length());
	}

	/**
	 * 指定轨上的动画事件（只读缓存视图）。缓存脏时与 {@link #getStageEvents()} 一并重建。
	 */
	public List<TimelineAnimationEvent> getAnimationEvents(String trackId) {
		if (trackId == null || trackId.isBlank()) {
			return List.of();
		}
		rebuildAnimationEventCachesIfNeeded();
		return animationEventCache.byTrackId().getOrDefault(trackId, List.of());
	}

	public void addAnimationEvent(String trackId, TimelineAnimationEvent e) {
		requireClientThread();
		addAnimationEventInternal(trackId, e);
	}

	public void clearAnimationTrack(String trackId) {
		clearClips(trackId);
	}

	/**
	 * 按 {@link TimelineEventOrigin} 聚合 block + auto 侧动画事件（单次缓存重建）。
	 * 不含建造还原轨（与历史语义一致）。
	 */
	public List<TimelineAnimationEvent> getAnimationEventsByOrigin(TimelineEventOrigin origin) {
		rebuildAnimationEventCachesIfNeeded();
		TimelineEventOrigin filter = origin != null ? origin : TimelineEventOrigin.MANUAL;
		List<TimelineAnimationEvent> result = new ArrayList<>();
		AnimationEventCache cache = animationEventCache;
		for (TimelineAnimationEvent event : cache.blockAnimation()) {
			if (event.getEventOrigin() == filter) result.add(event);
		}
		for (TimelineAnimationEvent event : cache.autoAnimation()) {
			if (event.getEventOrigin() == filter) result.add(event);
		}
		result.sort(Comparator.comparingDouble(TimelineAnimationEvent::getTimeSeconds));
		return Collections.unmodifiableList(result);
	}

	public void markAnimationEventsDirty(@Nullable String trackId) {
		synchronized (animationCacheLock) {
			animationCachesDirty = true;
		}
	}

	public void markAnimationEventsDirty() {
		synchronized (animationCacheLock) {
			animationCachesDirty = true;
		}
	}

	private static @Nullable AnimationStageBucket bucketForTrack(@Nullable Track track) {
		return AnimationTrackSemantics.bucketFor(track);
	}

	static boolean contributesToStageCompile(@Nullable Track track) {
		if (track == null || !track.isEnabled() || track.isMuted()) {
			return false;
		}
		return bucketForTrack(track) != null;
	}

	private record AnimationEventCache(
		List<TimelineAnimationEvent> stageEvents,
		List<TimelineAnimationEvent> blockAnimation,
		List<TimelineAnimationEvent> autoAnimation,
		List<TimelineAnimationEvent> buildReverse,
		Map<String, List<TimelineAnimationEvent>> byTrackId
	) {
		private static AnimationEventCache empty() {
			return new AnimationEventCache(List.of(), List.of(), List.of(), List.of(), Map.of());
		}
	}

	private void rebuildAnimationEventCachesIfNeeded() {
		if (!animationCachesDirty) return;
		synchronized (animationCacheLock) {
			if (!animationCachesDirty) return;

			List<TimelineAnimationEvent> stageEvents = new ArrayList<>();
			List<TimelineAnimationEvent> blockAnimation = new ArrayList<>();
			List<TimelineAnimationEvent> autoAnimation = new ArrayList<>();
			List<TimelineAnimationEvent> buildReverse = new ArrayList<>();
			Map<String, List<TimelineAnimationEvent>> byTrackId = new HashMap<>();
			List<TimelineAnimationEvent> trackBuffer = new ArrayList<>();
			for (Track track : tracks) {
				if (!contributesToStageCompile(track)) continue;
				AnimationStageBucket bucket = bucketForTrack(track);
				if (bucket == null) continue;
				rebuildAnimationCache(track.getId(), trackBuffer);
				byTrackId.put(track.getId(), List.copyOf(trackBuffer));
				if (trackBuffer.isEmpty()) continue;
				switch (bucket) {
					case BLOCK -> blockAnimation.addAll(trackBuffer);
					case AUTO -> autoAnimation.addAll(trackBuffer);
					case BUILD -> buildReverse.addAll(trackBuffer);
				}
				stageEvents.addAll(trackBuffer);
			}

			Comparator<TimelineAnimationEvent> byTime = Comparator.comparingDouble(TimelineAnimationEvent::getTimeSeconds);
			blockAnimation.sort(byTime);
			autoAnimation.sort(byTime);
			buildReverse.sort(byTime);
			stageEvents.sort(byTime);
			animationEventCache = new AnimationEventCache(
				List.copyOf(stageEvents),
				List.copyOf(blockAnimation),
				List.copyOf(autoAnimation),
				List.copyOf(buildReverse),
				Map.copyOf(byTrackId)
			);
			stageEventsGeneration.incrementAndGet();
			animationCachesDirty = false;
		}
	}

	public List<CameraKeyframe> getCameraKeyframes() {
		List<CameraKeyframe> out = new ArrayList<>();
		Track t = getTrack(TRACK_ID_CAMERA);
		if (t == null) return out;
		for (Clip c : t.getClips())
			for (TimelineEvent e : c.getEvents())
				if (e.getType() == EventType.CAMERA_KEYFRAME)
					out.add(new CameraKeyframe(e.getTimeSeconds()));
		out.sort(Comparator.comparingDouble(CameraKeyframe::getTimeSeconds));
		return out;
	}
	public void addCameraKeyframe(CameraKeyframe k) {
		requireClientThread();
		if (k == null) return;
		Track t = getTrack(TRACK_ID_CAMERA);
		if (t == null) return;
		Clip clip = TimelineOperations.addClip(t, k.getTimeSeconds(), k.getTimeSeconds() + 0.1);
		if (clip != null) {
			TimelineOperations.addEvent(
				clip,
				k.getTimeSeconds(),
				EventType.CAMERA_KEYFRAME,
				TimelineEventOriginSupport.manualOrigin(Map.of())
			);
		}
		markDocumentContentChanged();
	}
	public void clearCameraKeyframes() { clearClips(TRACK_ID_CAMERA); }
	public void clearAutoGeneratedCameraClips() { clearAutoGeneratedClips(TRACK_ID_CAMERA); }

	public List<GlobalEvent> getGlobalEvents() {
		List<GlobalEvent> out = new ArrayList<>();
		Track t = getTrack(TRACK_ID_GLOBAL);
		if (t == null) return out;
		for (Clip c : t.getClips())
			for (TimelineEvent e : c.getEvents()) {
				if (e.getType() != EventType.GLOBAL) continue;
				Map<String, Object> p = e.getParameters();
				String typeStr = (String) p.getOrDefault("type", "SPECIAL");
				String name = (String) p.getOrDefault("name", "");
				try {
					out.add(new GlobalEvent(e.getTimeSeconds(), GlobalEventType.valueOf(typeStr), name));
				} catch (IllegalArgumentException ex) {
					com.beatblock.BeatBlock.LOGGER.debug("Unknown global event type '{}', using SPECIAL", typeStr, ex);
					out.add(new GlobalEvent(e.getTimeSeconds(), GlobalEventType.SPECIAL, name));
				}
			}
		out.sort(Comparator.comparingDouble(GlobalEvent::getTimeSeconds));
		return out;
	}
	public void addGlobalEvent(GlobalEvent e) {
		addGlobalEvent(e, TimelineEventOrigin.MANUAL);
	}

	public void addGlobalEvent(GlobalEvent e, TimelineEventOrigin origin) {
		requireClientThread();
		if (e == null) return;
		Track t = getTrack(TRACK_ID_GLOBAL);
		if (t == null) return;
		Clip clip = TimelineOperations.addClip(t, e.getTimeSeconds(), e.getTimeSeconds() + 0.1);
		if (clip != null) {
			Map<String, Object> params = new HashMap<>();
			params.put("type", e.getType().name());
			params.put("name", e.getName());
			TimelineOperations.addEvent(
				clip,
				e.getTimeSeconds(),
				EventType.GLOBAL,
				TimelineEventOriginSupport.withOrigin(params, origin)
			);
		}
		markDocumentContentChanged();
	}

	public void addGlobalPayloadEvent(
		double timeSeconds,
		GlobalEventPayload payload,
		TimelineEventOrigin origin
	) {
		addGlobalPayloadEvent(timeSeconds, payload, TimelineGenerationMetadata.fromOrigin(origin));
	}

	public void addGlobalPayloadEvent(
		double timeSeconds,
		GlobalEventPayload payload,
		com.beatblock.timeline.generation.TimelineGenerationMetadata metadata
	) {
		requireClientThread();
		if (payload == null) return;
		Track t = getTrack(TRACK_ID_GLOBAL);
		if (t == null) return;
		Clip clip = TimelineOperations.addClip(t, timeSeconds, timeSeconds + 0.1);
		if (clip != null) {
			Map<String, Object> params = GlobalEventPayloadCodec.encode(payload);
			TimelineOperations.addEvent(
				clip,
				timeSeconds,
				EventType.GLOBAL,
				com.beatblock.timeline.generation.TimelineGenerationMetadataSupport.apply(params, metadata)
			);
		}
		markDocumentContentChanged();
	}
	public void clearGlobalEvents() { clearClips(TRACK_ID_GLOBAL); }
	public void clearAutoGeneratedGlobalEvents() { clearAutoGeneratedClips(TRACK_ID_GLOBAL); }

	public void sortAll() {
		requireClientThread();
		// 便捷 getter 已按时间排序返回；若需对 Clip 内 events 原地排序可扩展 Clip.sortEvents()
	}

	private @Nullable AudioTrackData getAudioTrackData() {
		Track t = getTrack(TRACK_ID_AUDIO);
		return t != null ? t.getAudioData() : null;
	}

	private void rebuildAnimationCache(String trackId, List<TimelineAnimationEvent> out) {
		out.clear();
		Track t = getTrack(trackId);
		if (t == null) return;
		for (Clip c : t.getClips())
			for (TimelineEvent e : c.getEvents()) {
				if (e.getType() != EventType.ANIMATION) continue;
				Map<String, Object> p = e.getParameters();
				AnimationEventParams parsed = AnimationEventParams.fromParameterMap(p);
				double dur = p.containsKey("durationSeconds")
					? parsed.durationSeconds()
					: Math.max(0.01, c.getEndTimeSeconds() - c.getStartTimeSeconds());
				String animId = parsed.animationType();
				if (animId.isEmpty()) {
					animId = "bounce";
				}
				out.add(new TimelineAnimationEvent(
					e.getId(),
					e.getTimeSeconds(),
					dur,
					animId,
					parsed.targetObject(),
					parsed.energy(),
					parsed.toParameterMap()
				));
			}
		out.sort(Comparator.comparingDouble(TimelineAnimationEvent::getTimeSeconds));
	}

	private void addAnimationEventInternal(String trackId, TimelineAnimationEvent e) {
		if (e == null) return;
		Track t = getTrack(trackId);
		if (t == null) return;
		Clip clip = TimelineOperations.addClip(t, e.getTimeSeconds(), e.getEndTimeSeconds());
		if (clip == null) return;
		Map<String, Object> params = AnimationEventParams.fromAnimationEvent(e).toParameterMap();
		TimelineEvent event = TimelineOperations.addEvent(clip, e.getTimeSeconds(), EventType.ANIMATION, params);
		if (event != null && !e.getEventId().isBlank()) {
			event.setId(e.getEventId());
		}
		markAnimationEventsDirty(trackId);
		markDocumentContentChanged();
	}

	private void clearClips(String trackId) {
		Track t = getTrack(trackId);
		if (t == null) return;
		List<String> ids = new ArrayList<>();
		for (Clip c : t.getClips()) ids.add(c.getId());
		for (String id : ids) t.removeClip(id);
		markAnimationEventsDirty(trackId);
		markDocumentContentChanged();
	}

	private void clearAutoGeneratedClips(String trackId) {
		applyContentReplacePolicy(trackId, com.beatblock.timeline.generation.ContentReplacePolicy.replaceGenerated());
	}

	public void applyContentReplacePolicy(String trackId, com.beatblock.timeline.generation.ContentReplacePolicy policy) {
		if (policy instanceof com.beatblock.timeline.generation.ContentReplacePolicy.Append) {
			return;
		}
		Track t = getTrack(trackId);
		if (t == null) return;
		boolean changed = false;
		List<String> ids = new ArrayList<>();
		for (Clip clip : t.getClips()) {
			if (TimelineClipOrigin.shouldRemove(clip, trackId, policy)) {
				ids.add(clip.getId());
				changed = true;
			} else if (TimelineClipOrigin.removeMatchingEvents(clip, trackId, policy)) {
				changed = true;
				if (clip.getEvents().isEmpty()) {
					ids.add(clip.getId());
				}
			}
		}
		for (String id : ids) t.removeClip(id);
		if (changed) {
			markAnimationEventsDirty(trackId);
			markDocumentContentChanged();
		}
	}

	public static @NonNull Timeline createDefault() {
		Timeline t = new Timeline();
		t.installDefaultTracks();
		return t;
	}

	/**
	 * Reset this instance to an empty default project (keeps object identity for {@code BeatBlockContext}).
	 * Clears tracks, markers, metadata, and duration; reinstalls default tracks.
	 */
	public void resetToEmptyProject() {
		requireClientThread();
		tracks.clear();
		markers.clear();
		metadata.clear();
		name = "";
		durationSeconds = 0;
		synchronized (animationCacheLock) {
			animationEventCache = AnimationEventCache.empty();
			animationCachesDirty = true;
			stageEventsGeneration.incrementAndGet();
		}
		documentGeneration.incrementAndGet();
		installDefaultTracks();
	}

	private void installDefaultTracks() {
		addTrack(new Track(TRACK_ID_AUDIO, "音频", TrackType.AUDIO));
		addTrack(new Track(TRACK_ID_ANIMATION_BLOCK, "方块动画", TrackType.ANIMATION));
		addTrack(new Track(TRACK_ID_ANIMATION_AUTO, "自动动画", TrackType.ANIMATION));
		BuildLayerTrackSupport.ensureDefaultTrack(this);
		addTrack(new Track(TRACK_ID_CAMERA, "摄像机", TrackType.CAMERA));
		addTrack(new Track(TRACK_ID_GLOBAL, "全局事件", TrackType.EVENT));
	}
}
