package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 音频拖放/beatmap 回填时的特征轨偏移与路径 key 工具。 */
public final class TimelineAudioFeatureFillSupport {

	public record SavedFeatureTrack(String label, List<FeatureEvent> events) {
		public SavedFeatureTrack {
			events = events != null ? List.copyOf(events) : List.of();
		}

		@Override
		public List<FeatureEvent> events() {
			return List.copyOf(events);
		}
	}

	private TimelineAudioFeatureFillSupport() {}

	public static String buildAudioAssetKey(com.beatblock.audio.assets.AudioAsset asset) {
		if (asset == null || asset.getPath() == null) return null;
		return normalizeAudioPath(asset.getPath().toAbsolutePath().normalize().toString());
	}

	public static String getTimelineAudioPathKey(Timeline timeline) {
		if (timeline == null) return null;
		Object audioPath = timeline.getMetadata("audioPath");
		if (audioPath == null) return null;
		return normalizeAudioPath(audioPath.toString());
	}

	/**
	 * Case-preserving path key for timeline/asset association.
	 * Uses {@link AudioPathPolicy#parseLocalPath} for file: URI / local paths.
	 * Does not probe the filesystem and must not fold case.
	 */
	public static String normalizeAudioPath(String rawPath) {
		if (rawPath == null || rawPath.isBlank()) return null;
		String trimmed = rawPath.trim();
		try {
			return AudioPathPolicy.parseLocalPath(trimmed).toAbsolutePath().normalize().toString();
		} catch (AudioPathPolicy.PolicyException | RuntimeException ex) {
			try {
				return Path.of(trimmed).toAbsolutePath().normalize().toString();
			} catch (RuntimeException ignored) {
				return trimmed;
			}
		}
	}

	public static double computeNextClipStartOffset(Timeline timeline) {
		if (timeline == null) return 0.0;
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) return 0.0;
		double maxEnd = 0.0;
		for (var c : audioTrack.getClips()) {
			if (c != null) maxEnd = Math.max(maxEnd, c.getEndTimeSeconds());
		}
		return maxEnd;
	}

	public static Map<String, SavedFeatureTrack> saveFeatureEvents(Timeline timeline) {
		if (timeline == null) return Map.of();
		Map<String, FeatureTrack> tracks = timeline.getFeatureTracks();
		if (tracks == null || tracks.isEmpty()) return Map.of();
		Map<String, SavedFeatureTrack> result = new HashMap<>();
		for (Map.Entry<String, FeatureTrack> e : tracks.entrySet()) {
			result.put(e.getKey(), new SavedFeatureTrack(e.getValue().getLabel(), new ArrayList<>(e.getValue().getEvents())));
		}
		return result;
	}

	public static void shiftFeatureEventsByOffset(Timeline timeline, double offset) {
		if (offset <= 0 || timeline == null) return;
		Map<String, FeatureTrack> tracks = timeline.getFeatureTracks();
		if (tracks == null || tracks.isEmpty()) return;
		for (FeatureTrack ft : tracks.values()) {
			List<FeatureEvent> evts = new ArrayList<>(ft.getEvents());
			ft.clear();
			for (FeatureEvent e : evts) {
				ft.addEvent(new FeatureEvent(e.getTimeSeconds() + offset, e.getEnergy()));
			}
		}
	}

	/**
	 * Maps just-filled source-relative feature events into timeline time for bound audio clips.
	 * <p>
	 * Contract: {@code t_timeline = clipStart + t_source - sourceStart}, keeping only events in
	 * {@code [sourceStart, sourceStart + clipDuration)}. Multiple clips of one asset contribute
	 * independently. Replaces the previous whole-timeline {@code audioClipOffset_} shift when
	 * matching clips exist; otherwise falls back to legacy offset shift.
	 *
	 * @return timeline windows covered by matching clips (for filtering prior fill generations)
	 */
	public static List<double[]> remapFeatureEventsForAudioClips(
		@Nullable Timeline timeline,
		@Nullable String assetId,
		@Nullable String audioKey
	) {
		return remapFeatureEventsForAudioClips(timeline, assetId, audioKey, true);
	}

	/**
	 * @param allowLegacyOffset when {@code false} (strict asset projection, BB-198), an empty
	 *                          matching set clears pending source-relative events instead of
	 *                          applying the Legacy {@code audioClipOffset_} shift.
	 */
	public static List<double[]> remapFeatureEventsForAudioClips(
		@Nullable Timeline timeline,
		@Nullable String assetId,
		@Nullable String audioKey,
		boolean allowLegacyOffset
	) {
		if (timeline == null) return List.of();
		Map<String, FeatureTrack> tracks = timeline.getFeatureTracks();
		if (tracks == null || tracks.isEmpty()) return List.of();

		List<Clip> matching = matchingAudioClips(timeline, assetId, audioKey);
		if (matching.isEmpty()) {
			if (allowLegacyOffset) {
				double legacy = readClipOffset(timeline, audioKey);
				shiftFeatureEventsByOffset(timeline, legacy);
			} else {
				for (FeatureTrack ft : tracks.values()) {
					ft.clear();
				}
			}
			return List.of();
		}

		Map<String, SavedFeatureTrack> sourceRelative = saveFeatureEvents(timeline);
		for (FeatureTrack ft : tracks.values()) {
			ft.clear();
		}

		List<double[]> windows = new ArrayList<>(matching.size());
		for (Clip clip : matching) {
			if (clip == null) continue;
			double sourceStart = TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId());
			double sourceEnd = sourceStart + Math.max(0.0, clip.getDurationSeconds());
			windows.add(new double[] { clip.getStartTimeSeconds(), clip.getEndTimeSeconds() });
			for (Map.Entry<String, SavedFeatureTrack> entry : sourceRelative.entrySet()) {
				String key = entry.getKey();
				SavedFeatureTrack saved = entry.getValue();
				for (FeatureEvent event : saved.events()) {
					double sourceTime = event.getTimeSeconds();
					if (sourceTime < sourceStart || sourceTime >= sourceEnd) continue;
					double timelineTime = TimelineAudioBindingSupport.sourceToTimelineSeconds(
						clip, sourceTime, sourceStart);
					timeline.addFeatureEvent(
						key,
						saved.label(),
						new FeatureEvent(timelineTime, event.getEnergy())
					);
				}
			}
		}
		return List.copyOf(windows);
	}

	/**
	 * Keeps saved feature events whose times fall outside the given half-open timeline windows.
	 * Used so re-analyze replaces prior fill inside clip windows without duplicating.
	 */
	public static Map<String, SavedFeatureTrack> filterSavedOutsideWindows(
		@Nullable Map<String, SavedFeatureTrack> saved,
		@Nullable List<double[]> timelineWindows
	) {
		if (saved == null || saved.isEmpty()) return Map.of();
		if (timelineWindows == null || timelineWindows.isEmpty()) return saved;
		Map<String, SavedFeatureTrack> out = new HashMap<>();
		for (Map.Entry<String, SavedFeatureTrack> entry : saved.entrySet()) {
			List<FeatureEvent> kept = new ArrayList<>();
			for (FeatureEvent event : entry.getValue().events()) {
				double t = event.getTimeSeconds();
				boolean inside = false;
				for (double[] window : timelineWindows) {
					if (window == null || window.length < 2) continue;
					if (t >= window[0] && t < window[1]) {
						inside = true;
						break;
					}
				}
				if (!inside) {
					kept.add(event);
				}
			}
			if (!kept.isEmpty()) {
				out.put(entry.getKey(), new SavedFeatureTrack(entry.getValue().label(), kept));
			}
		}
		return out;
	}

	public static List<Clip> matchingAudioClips(
		@Nullable Timeline timeline,
		@Nullable String assetId,
		@Nullable String audioKey
	) {
		if (timeline == null) return List.of();
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null || audioTrack.getClips().isEmpty()) return List.of();

		String normalizedKey = audioKey != null && !audioKey.isBlank()
			? normalizeAudioPath(audioKey)
			: null;
		boolean hasAssetFilter = (assetId != null && !assetId.isBlank()) || normalizedKey != null;

		List<Clip> matching = new ArrayList<>();
		for (Clip clip : audioTrack.getClips()) {
			if (clip == null) continue;
			if (!hasAssetFilter) {
				matching.add(clip);
				continue;
			}
			if (clipMatchesAsset(timeline, clip.getId(), assetId, normalizedKey)) {
				matching.add(clip);
			}
		}
		// Do not fall back to every audio-track clip on main binding match (BB-116).
		return matching;
	}

	private static boolean clipMatchesAsset(
		Timeline timeline,
		String clipId,
		@Nullable String assetId,
		@Nullable String normalizedKey
	) {
		Object clipAssetId = timeline.getMetadata("clipAudioAssetId_" + clipId);
		if (assetId != null && !assetId.isBlank()
			&& clipAssetId != null
			&& Objects.equals(String.valueOf(clipAssetId), assetId)) {
			return true;
		}
		Object clipKey = timeline.getMetadata("clipAudioKey_" + clipId);
		if (normalizedKey != null && clipKey != null
			&& Objects.equals(normalizeAudioPath(String.valueOf(clipKey)), normalizedKey)) {
			return true;
		}
		Object clipPath = timeline.getMetadata("clipAudioPath_" + clipId);
		return normalizedKey != null && clipPath != null
			&& Objects.equals(normalizeAudioPath(String.valueOf(clipPath)), normalizedKey);
	}

	public static void restoreFeatureEvents(Timeline timeline, Map<String, SavedFeatureTrack> saved) {
		if (timeline == null || saved == null || saved.isEmpty()) return;
		for (Map.Entry<String, SavedFeatureTrack> e : saved.entrySet()) {
			for (FeatureEvent fe : e.getValue().events()) {
				timeline.addFeatureEvent(e.getKey(), e.getValue().label(), fe);
			}
		}
	}

	public static double readClipOffset(Timeline timeline, String audioKey) {
		if (timeline == null || audioKey == null) return 0.0;
		Object raw = timeline.getMetadata("audioClipOffset_" + audioKey);
		if (raw instanceof Number n) return n.doubleValue();
		return 0.0;
	}

	/**
	 * Memory-only asset lookup. Uses bind-time path aliases and exact path keys.
	 * Never calls {@code Files.isSameFile} / {@code toRealPath}.
	 */
	public static AudioAsset findAssetByAudioKey(String audioKey) {
		if (audioKey == null) return null;
		AudioAssetManager manager = AudioAssetManager.getInstance();
		AudioAsset aliased = manager.findByPathKey(audioKey);
		if (aliased != null) return aliased;
		for (AudioAsset asset : manager.getAssets()) {
			String key = buildAudioAssetKey(asset);
			if (java.util.Objects.equals(key, audioKey)) {
				return asset;
			}
		}
		return null;
	}

	/**
	 * Memory-only consistent resolve (render/tick safe).
	 * Rejects bindings where ID and path refer to different live assets.
	 */
	public static AudioAsset findAssetByIdOrKey(@Nullable String assetId, @Nullable String audioKey) {
		return TimelineAudioBindingSupport.resolveBoundAsset(assetId, audioKey);
	}

	public static String buildBeatmapApplySignature(String audioKey, com.beatblock.audio.beatmap.Beatmap beatmap) {
		if (beatmap == null) return audioKey + "|none";
		String beatmapPath = beatmap.beatmapFilePath != null ? beatmap.beatmapFilePath.toString() : "";
		String generatedAt = (beatmap.meta != null && beatmap.meta.generatedAt() != null)
			? beatmap.meta.generatedAt() : "";
		return audioKey + "|" + beatmapPath + "|" + generatedAt;
	}
}
