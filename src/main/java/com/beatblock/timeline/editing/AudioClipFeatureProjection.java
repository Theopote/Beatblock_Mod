package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.timeline.rendering.TimelineAudioFeatureFillSupport;
import com.beatblock.timeline.rendering.TimelineAudioFeatureFillSupport.SavedFeatureTrack;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Treats named feature tracks as derived data from {@code AudioAsset} + Clip source range
 * (BB-181), not as free-floating time-range cargo.
 * <p>
 * Invert timeline features through matching clips to recover source-relative times, then
 * reproject onto every matching clip via {@link TimelineAudioFeatureFillSupport#remapFeatureEventsForAudioClips}.
 * Features outside all matching clip windows are preserved.
 */
public final class AudioClipFeatureProjection {

	private static final double SOURCE_DEDUP_EPS = 1e-6;

	private AudioClipFeatureProjection() {}

	/**
	 * Immutable seed captured at a stable clip layout (e.g. drag begin, pre-undo).
	 * Apply after clip bounds change so source-relative events remount onto current clips.
	 */
	public record ProjectionSeed(
		@Nullable String assetId,
		@Nullable String audioKey,
		Map<String, SavedFeatureTrack> sourceRelative,
		Map<String, SavedFeatureTrack> outside
	) {
		public ProjectionSeed {
			sourceRelative = sourceRelative != null ? Map.copyOf(sourceRelative) : Map.of();
			outside = outside != null ? Map.copyOf(outside) : Map.of();
		}
	}

	/** Asset identity for a bound audio clip (either id or path/key). */
	public record AssetRef(@Nullable String assetId, @Nullable String audioKey) {}

	/**
	 * Reprojects derived features for every audio clip matching {@code assetId}/{@code audioKey}.
	 *
	 * @return {@code true} when any matching clip existed and projection ran
	 */
	public static boolean reproject(
		@Nullable Timeline timeline,
		@Nullable String assetId,
		@Nullable String audioKey
	) {
		ProjectionSeed seed = captureSeed(timeline, assetId, audioKey);
		if (seed == null) {
			return false;
		}
		applySeed(timeline, seed);
		return true;
	}

	/**
	 * Captures source-relative + outside features for the asset using the current clip layout.
	 * Returns {@code null} when no matching audio clips exist.
	 */
	public static @Nullable ProjectionSeed captureSeed(
		@Nullable Timeline timeline,
		@Nullable String assetId,
		@Nullable String audioKey
	) {
		if (timeline == null) {
			return null;
		}
		List<Clip> matching = TimelineAudioFeatureFillSupport.matchingAudioClips(timeline, assetId, audioKey);
		if (matching.isEmpty()) {
			return null;
		}

		Map<String, SavedFeatureTrack> all = TimelineAudioFeatureFillSupport.saveFeatureEvents(timeline);
		Map<String, SavedFeatureTrack> sourceRelative = toSavedTracks(
			collectSourceRelative(timeline, matching),
			all);
		Map<String, SavedFeatureTrack> outside = TimelineAudioFeatureFillSupport.filterSavedOutsideWindows(
			all,
			windowsOf(matching));
		return new ProjectionSeed(assetId, audioKey, sourceRelative, outside);
	}

	/**
	 * Clears derived windows and remounts {@code seed} onto the current matching clips.
	 * <p>
	 * BB-198: when no matching clips remain, drops this asset's derived remount and restores only
	 * {@code outside} — never falls back to Legacy Offset fill.
	 */
	public static void applySeed(@Nullable Timeline timeline, @Nullable ProjectionSeed seed) {
		if (timeline == null || seed == null) {
			return;
		}
		List<Clip> matching = TimelineAudioFeatureFillSupport.matchingAudioClips(
			timeline, seed.assetId(), seed.audioKey());
		timeline.clearFeatureTracks();
		if (matching.isEmpty()) {
			TimelineAudioFeatureFillSupport.restoreFeatureEvents(timeline, seed.outside());
			return;
		}
		TimelineAudioFeatureFillSupport.restoreFeatureEvents(timeline, seed.sourceRelative());
		TimelineAudioFeatureFillSupport.remapFeatureEventsForAudioClips(
			timeline, seed.assetId(), seed.audioKey(), false);
		TimelineAudioFeatureFillSupport.restoreFeatureEvents(timeline, seed.outside());
	}

	/**
	 * BB-197: remounts multiple asset seeds in one clear/restore pass so sequential
	 * {@link #applySeed} calls cannot wipe each other's remounts.
	 */
	public static void applySeeds(@Nullable Timeline timeline, @Nullable List<ProjectionSeed> seeds) {
		if (timeline == null || seeds == null || seeds.isEmpty()) {
			return;
		}
		if (seeds.size() == 1) {
			applySeed(timeline, seeds.get(0));
			return;
		}

		Map<String, SavedFeatureTrack> outsideIntersection = null;
		for (ProjectionSeed seed : seeds) {
			if (seed == null) continue;
			if (outsideIntersection == null) {
				outsideIntersection = copySaved(seed.outside());
			} else {
				outsideIntersection = intersectSaved(outsideIntersection, seed.outside());
			}
		}
		if (outsideIntersection == null) {
			outsideIntersection = Map.of();
		}

		timeline.clearFeatureTracks();
		for (ProjectionSeed seed : seeds) {
			if (seed == null) continue;
			remountSourceRelative(timeline, seed);
		}
		TimelineAudioFeatureFillSupport.restoreFeatureEvents(timeline, outsideIntersection);
	}

	/** Reprojects every distinct audio asset currently bound on the audio track. */
	public static void reprojectAllBoundAssets(@Nullable Timeline timeline) {
		if (timeline == null) {
			return;
		}
		Track audio = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audio == null) {
			return;
		}
		Map<String, String> seen = new LinkedHashMap<>();
		List<ProjectionSeed> seeds = new ArrayList<>();
		for (Clip clip : audio.getClips()) {
			if (clip == null || clip.getId() == null) continue;
			AssetRef ref = assetRefOf(timeline, clip.getId());
			if (ref == null) continue;
			String dedupe = Objects.toString(ref.assetId(), "") + "|" + Objects.toString(ref.audioKey(), "");
			if (seen.put(dedupe, dedupe) != null) {
				continue;
			}
			ProjectionSeed seed = captureSeed(timeline, ref.assetId(), ref.audioKey());
			if (seed != null) {
				seeds.add(seed);
			}
		}
		applySeeds(timeline, seeds);
	}

	/** Asset identity for a bound audio clip (either id or path/key). */
	public static @Nullable AssetRef assetRefOf(@Nullable Timeline timeline, @Nullable String clipId) {
		if (timeline == null || clipId == null || clipId.isBlank()) {
			return null;
		}
		String assetId = stringMeta(timeline, "clipAudioAssetId_" + clipId);
		String key = stringMeta(timeline, "clipAudioKey_" + clipId);
		if (key == null || key.isBlank()) {
			key = stringMeta(timeline, "clipAudioPath_" + clipId);
		}
		if ((assetId == null || assetId.isBlank()) && (key == null || key.isBlank())) {
			return null;
		}
		return new AssetRef(assetId, key);
	}

	/** Reads asset identity from clipboard-style prefix→value metadata. */
	public static @Nullable AssetRef assetRefFromPrefixMetadata(@Nullable Map<String, Object> metadataByPrefix) {
		if (metadataByPrefix == null || metadataByPrefix.isEmpty()) {
			return null;
		}
		String assetId = stringValue(metadataByPrefix.get("clipAudioAssetId_"));
		String key = stringValue(metadataByPrefix.get("clipAudioKey_"));
		if (key == null || key.isBlank()) {
			key = stringValue(metadataByPrefix.get("clipAudioPath_"));
		}
		if ((assetId == null || assetId.isBlank()) && (key == null || key.isBlank())) {
			return null;
		}
		return new AssetRef(assetId, key);
	}

	private static void remountSourceRelative(Timeline timeline, ProjectionSeed seed) {
		List<Clip> matching = TimelineAudioFeatureFillSupport.matchingAudioClips(
			timeline, seed.assetId(), seed.audioKey());
		if (matching.isEmpty()) {
			return;
		}
		for (Clip clip : matching) {
			if (clip == null) continue;
			double sourceStart = TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId());
			double sourceEnd = sourceStart + Math.max(0.0, clip.getDurationSeconds());
			for (Map.Entry<String, SavedFeatureTrack> entry : seed.sourceRelative().entrySet()) {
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
	}

	private static Map<String, SavedFeatureTrack> toSavedTracks(
		Map<String, List<FeatureEvent>> sourceRelative,
		Map<String, SavedFeatureTrack> labels
	) {
		if (sourceRelative.isEmpty()) {
			return Map.of();
		}
		Map<String, SavedFeatureTrack> out = new HashMap<>();
		for (Map.Entry<String, List<FeatureEvent>> entry : sourceRelative.entrySet()) {
			String key = entry.getKey();
			SavedFeatureTrack labeled = labels.get(key);
			String label = labeled != null && labeled.label() != null && !labeled.label().isBlank()
				? labeled.label()
				: key;
			out.put(key, new SavedFeatureTrack(label, entry.getValue()));
		}
		return out;
	}

	private static Map<String, List<FeatureEvent>> collectSourceRelative(
		Timeline timeline,
		List<Clip> matching
	) {
		Map<String, List<FeatureEvent>> out = new HashMap<>();
		Map<String, FeatureTrack> tracks = timeline.getFeatureTracks();
		if (tracks == null || tracks.isEmpty()) {
			return out;
		}
		for (Map.Entry<String, FeatureTrack> entry : tracks.entrySet()) {
			String key = entry.getKey();
			List<FeatureEvent> collected = new ArrayList<>();
			for (FeatureEvent event : entry.getValue().getEvents()) {
				if (event == null) continue;
				double timelineTime = event.getTimeSeconds();
				for (Clip clip : matching) {
					if (clip == null || !clip.containsTime(timelineTime)) {
						continue;
					}
					double sourceStart = TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId());
					double sourceTime = TimelineAudioBindingSupport.timelineToSourceSeconds(
						clip, timelineTime, sourceStart);
					collected.add(new FeatureEvent(sourceTime, event.getEnergy()));
					break;
				}
			}
			if (!collected.isEmpty()) {
				out.put(key, dedupeSortedBySourceTime(collected));
			}
		}
		return out;
	}

	/** BB-199: sort then linear-scan dedupe instead of O(n²) contains checks. */
	private static List<FeatureEvent> dedupeSortedBySourceTime(List<FeatureEvent> events) {
		if (events.size() <= 1) {
			return events;
		}
		events.sort(Comparator.comparingDouble(FeatureEvent::getTimeSeconds));
		List<FeatureEvent> deduped = new ArrayList<>(events.size());
		for (FeatureEvent event : events) {
			if (deduped.isEmpty()
				|| Math.abs(deduped.get(deduped.size() - 1).getTimeSeconds() - event.getTimeSeconds())
				> SOURCE_DEDUP_EPS) {
				deduped.add(event);
			}
		}
		return deduped;
	}

	private static Map<String, SavedFeatureTrack> copySaved(Map<String, SavedFeatureTrack> src) {
		if (src == null || src.isEmpty()) {
			return new HashMap<>();
		}
		Map<String, SavedFeatureTrack> out = new HashMap<>();
		for (Map.Entry<String, SavedFeatureTrack> entry : src.entrySet()) {
			out.put(entry.getKey(), new SavedFeatureTrack(
				entry.getValue().label(),
				new ArrayList<>(entry.getValue().events())));
		}
		return out;
	}

	private static Map<String, SavedFeatureTrack> intersectSaved(
		Map<String, SavedFeatureTrack> left,
		Map<String, SavedFeatureTrack> right
	) {
		if (left == null || left.isEmpty() || right == null || right.isEmpty()) {
			return new HashMap<>();
		}
		Map<String, SavedFeatureTrack> out = new HashMap<>();
		for (Map.Entry<String, SavedFeatureTrack> entry : left.entrySet()) {
			SavedFeatureTrack other = right.get(entry.getKey());
			if (other == null) continue;
			List<FeatureEvent> kept = new ArrayList<>();
			for (FeatureEvent event : entry.getValue().events()) {
				if (containsApproxTime(other.events(), event.getTimeSeconds())) {
					kept.add(event);
				}
			}
			if (!kept.isEmpty()) {
				String label = entry.getValue().label() != null ? entry.getValue().label() : other.label();
				out.put(entry.getKey(), new SavedFeatureTrack(label, kept));
			}
		}
		return out;
	}

	private static boolean containsApproxTime(List<FeatureEvent> events, double timeSeconds) {
		for (FeatureEvent existing : events) {
			if (Math.abs(existing.getTimeSeconds() - timeSeconds) <= SOURCE_DEDUP_EPS) {
				return true;
			}
		}
		return false;
	}

	private static List<double[]> windowsOf(List<Clip> clips) {
		List<double[]> windows = new ArrayList<>(clips.size());
		for (Clip clip : clips) {
			if (clip == null) continue;
			windows.add(new double[] { clip.getStartTimeSeconds(), clip.getEndTimeSeconds() });
		}
		return windows;
	}

	private static @Nullable String stringMeta(Timeline timeline, String metaKey) {
		return stringValue(timeline.getMetadata(metaKey));
	}

	private static @Nullable String stringValue(@Nullable Object raw) {
		if (raw == null) return null;
		String value = String.valueOf(raw).trim();
		return value.isEmpty() ? null : value;
	}
}
