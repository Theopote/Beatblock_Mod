package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 片段拖动 / 缩放时受影响的时间线状态快照（片段时间、联动事件、特征轨、音频素材起点）。
 * <p>
 * Audio {@code sourceStart} is stored as absolute values so execute / undo / merge never
 * re-apply deltas on an already-mutated timeline.
 */
public record ClipDragStateSnapshot(
	Map<String, ClipBounds> clipsByKey,
	Map<String, Double> eventTimesById,
	Map<String, List<FeatureEvent>> featureTracksByKey,
	double timelineDurationSeconds,
	Map<String, Double> sourceStartByClipId
) {

	public record ClipBounds(String trackId, String clipId, double startSeconds, double endSeconds) {}

	public ClipDragStateSnapshot {
		clipsByKey = clipsByKey != null ? Map.copyOf(clipsByKey) : Map.of();
		eventTimesById = eventTimesById != null ? Map.copyOf(eventTimesById) : Map.of();
		featureTracksByKey = featureTracksByKey != null ? copyFeatureTracks(featureTracksByKey) : Map.of();
		sourceStartByClipId = sourceStartByClipId != null ? Map.copyOf(sourceStartByClipId) : Map.of();
	}

	/** Backward-compatible constructor used by older call sites / tests. */
	public ClipDragStateSnapshot(
		Map<String, ClipBounds> clipsByKey,
		Map<String, Double> eventTimesById,
		Map<String, List<FeatureEvent>> featureTracksByKey,
		double timelineDurationSeconds
	) {
		this(clipsByKey, eventTimesById, featureTracksByKey, timelineDurationSeconds, Map.of());
	}

	@Override
	public Map<String, List<FeatureEvent>> featureTracksByKey() {
		return copyFeatureTracks(featureTracksByKey);
	}

	public static @NonNull ClipDragStateSnapshot capture(
		@Nullable Timeline timeline,
		@Nullable String primaryTrackId,
		@Nullable String primaryClipId,
		@Nullable Map<String, Double> eventTimesById,
		@Nullable Map<String, List<double[]>> featureSnapshot
	) {
		Map<String, ClipBounds> clips = new LinkedHashMap<>();
		Map<String, Double> sourceStarts = new HashMap<>();
		Track primaryTrack = (timeline != null && primaryTrackId != null)
			? timeline.getTrack(primaryTrackId)
			: null;
		if (primaryTrack != null && primaryTrackId != null && primaryClipId != null) {
			Clip primaryClip = primaryTrack.getClip(primaryClipId);
			if (primaryClip != null) {
				clips.put(clipKey(primaryTrackId, primaryClipId), new ClipBounds(
					primaryTrackId,
					primaryClipId,
					primaryClip.getStartTimeSeconds(),
					primaryClip.getEndTimeSeconds()
				));
				if (Timeline.TRACK_ID_AUDIO.equals(primaryTrackId)) {
					sourceStarts.put(
						primaryClipId,
						TimelineAudioBindingSupport.getSourceStartSeconds(timeline, primaryClipId)
					);
				}
			}
		}
		Map<String, List<FeatureEvent>> features = new HashMap<>();
		if (featureSnapshot != null) {
			for (Map.Entry<String, List<double[]>> entry : featureSnapshot.entrySet()) {
				List<FeatureEvent> events = new ArrayList<>();
				if (entry.getValue() != null) {
					for (double[] pair : entry.getValue()) {
						events.add(new FeatureEvent(pair[0], (float) pair[1]));
					}
				}
				features.put(entry.getKey(), List.copyOf(events));
			}
		}
		double duration = timeline != null ? timeline.getDurationSeconds() : 0.0;
		return new ClipDragStateSnapshot(
			clips,
			eventTimesById != null ? new HashMap<>(eventTimesById) : Map.of(),
			features,
			duration,
			sourceStarts
		);
	}

	public @NonNull ClipDragStateSnapshot captureCurrent(@Nullable Timeline timeline) {
		if (timeline == null) return this;
		Map<String, ClipBounds> clips = new LinkedHashMap<>();
		Map<String, Double> sourceStarts = new HashMap<>();
		for (ClipBounds bounds : clipsByKey.values()) {
			Track track = timeline.getTrack(bounds.trackId());
			Clip clip = track != null ? track.getClip(bounds.clipId()) : null;
			if (clip == null) continue;
			double newStart = clip.getStartTimeSeconds();
			double newEnd = clip.getEndTimeSeconds();
			if (Timeline.TRACK_ID_AUDIO.equals(bounds.trackId())) {
				double previousSource = sourceStartByClipId.getOrDefault(
					bounds.clipId(),
					TimelineAudioBindingSupport.getSourceStartSeconds(timeline, bounds.clipId())
				);
				double assetDuration = TimelineAudioBindingSupport.resolveAssetDurationSeconds(
					timeline, bounds.clipId());
				double[] clamped = TimelineAudioBindingSupport.clampAudioClipTiming(
					bounds.startSeconds(),
					bounds.endSeconds(),
					newStart,
					newEnd,
					previousSource,
					assetDuration
				);
				newStart = clamped[0];
				newEnd = clamped[1];
				clip.setStartTimeSeconds(newStart);
				clip.setEndTimeSeconds(newEnd);
				sourceStarts.put(bounds.clipId(), clamped[2]);
			}
			clips.put(clipKey(bounds.trackId(), bounds.clipId()), new ClipBounds(
				bounds.trackId(),
				bounds.clipId(),
				newStart,
				newEnd
			));
		}
		Map<String, Double> eventTimes = new HashMap<>();
		for (String eventId : eventTimesById.keySet()) {
			TimelineEvent event = findEvent(timeline, eventId);
			if (event != null) {
				eventTimes.put(eventId, event.getTimeSeconds());
			}
		}
		Map<String, List<FeatureEvent>> features = new HashMap<>();
		for (String featureKey : featureTracksByKey.keySet()) {
			FeatureTrack track = timeline.getFeatureTracks().get(featureKey);
			if (track == null) continue;
			List<FeatureEvent> events = new ArrayList<>();
			for (FeatureEvent event : track.getEvents()) {
				events.add(new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
			features.put(featureKey, List.copyOf(events));
		}
		return new ClipDragStateSnapshot(
			clips, eventTimes, features, timeline.getDurationSeconds(), sourceStarts);
	}

	public void applyTo(@Nullable Timeline timeline) {
		if (timeline == null) return;
		for (ClipBounds bounds : clipsByKey.values()) {
			Track track = timeline.getTrack(bounds.trackId());
			if (track == null) continue;
			Clip clip = track.getClip(bounds.clipId());
			if (clip == null) continue;
			clip.setStartTimeSeconds(bounds.startSeconds());
			clip.setEndTimeSeconds(bounds.endSeconds());
		}
		for (Map.Entry<String, Double> entry : sourceStartByClipId.entrySet()) {
			TimelineAudioBindingSupport.setSourceStartSeconds(
				timeline, entry.getKey(), entry.getValue() != null ? entry.getValue() : 0.0);
		}
		for (Map.Entry<String, Double> entry : eventTimesById.entrySet()) {
			TimelineEvent event = findEvent(timeline, entry.getKey());
			if (event != null) {
				event.setTimeSeconds(entry.getValue());
			}
		}
		for (Map.Entry<String, List<FeatureEvent>> entry : featureTracksByKey.entrySet()) {
			FeatureTrack track = timeline.getFeatureTracks().get(entry.getKey());
			if (track == null) continue;
			track.clear();
			for (FeatureEvent event : entry.getValue()) {
				track.addEvent(new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
		}
		if (timelineDurationSeconds > 0.0) {
			timeline.setDurationSeconds(timelineDurationSeconds);
		}
		markAnimationTracksDirty(timeline);
	}

	public static @NonNull String clipKey(@NonNull String trackId, @NonNull String clipId) {
		return trackId + "|" + clipId;
	}

	private static @Nullable TimelineEvent findEvent(Timeline timeline, String eventId) {
		for (Track track : timeline.getTracks()) {
			for (Clip clip : track.getClips()) {
				TimelineEvent event = clip.getEvent(eventId);
				if (event != null) return event;
			}
		}
		return null;
	}

	private static Map<String, List<FeatureEvent>> copyFeatureTracks(Map<String, List<FeatureEvent>> source) {
		Map<String, List<FeatureEvent>> copy = new HashMap<>();
		for (Map.Entry<String, List<FeatureEvent>> entry : source.entrySet()) {
			List<FeatureEvent> events = new ArrayList<>();
			for (FeatureEvent event : entry.getValue()) {
				events.add(new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
			copy.put(entry.getKey(), List.copyOf(events));
		}
		return Map.copyOf(copy);
	}

	private static void markAnimationTracksDirty(Timeline timeline) {
		for (Track track : timeline.getTracks()) {
			if (Timeline.isAnimationEventsTrackId(track.getId())) {
				timeline.markAnimationEventsDirty(track.getId());
			}
		}
	}
}
