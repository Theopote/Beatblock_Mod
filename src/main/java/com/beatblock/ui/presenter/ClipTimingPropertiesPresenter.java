package com.beatblock.ui.presenter;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.ClipTimingPropertiesEditor;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.payload.StageEventPayload;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TrackDefinition;
import com.beatblock.timeline.rendering.TrackRegistry;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesPresenter.AudioClipFormSnapshot;
import com.beatblock.ui.presenter.EventPropertiesPresenter.BuildLayerClipSummary;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ClipTimingFormSnapshot;
import com.beatblock.ui.util.UiNumberFormatter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Specialized presenter for clip selection resolution, audio/clip timing forms,
 * build-layer clip summaries, and track lock state.
 */
final class ClipTimingPropertiesPresenter {

	private final EventPropertiesCommitter committer;

	ClipTimingPropertiesPresenter(EventPropertiesCommitter committer) {
		this.committer = committer;
	}

	EventPropertiesRef resolvePropertiesRef(Timeline timeline, SelectionState selectionState) {
		EventPropertiesRef fromEvent = resolveSelectedEventRefFromEvents(timeline, selectionState);
		if (fromEvent != null) {
			return fromEvent;
		}
		return resolveSelectedClipRef(timeline, selectionState);
	}

	AudioClipFormSnapshot buildAudioClipFormSnapshot(EventPropertiesRef ref, Timeline timeline) {
		if (ref == null || ref.clip() == null) {
			return new AudioClipFormSnapshot("", "", "", "");
		}
		String clipId = ref.clip().getId();
		String label = metadataString(timeline, "clipLabel_" + clipId);
		String path = metadataString(timeline, "clipAudioPath_" + clipId);
		return new AudioClipFormSnapshot(
			label,
			path,
			UiNumberFormatter.format(ref.clip().getStartTimeSeconds()),
			UiNumberFormatter.format(ref.clip().getEndTimeSeconds())
		);
	}

	ClipTimingFormSnapshot buildClipTimingFormSnapshot(EventPropertiesRef ref) {
		if (ref == null || ref.clip() == null) {
			return new ClipTimingFormSnapshot("", "");
		}
		return new ClipTimingFormSnapshot(
			UiNumberFormatter.format(ref.clip().getStartTimeSeconds()),
			UiNumberFormatter.format(ref.clip().getEndTimeSeconds())
		);
	}

	BuildLayerClipSummary buildBuildLayerClipSummary(
		EventPropertiesRef ref,
		@Nullable BuildLayerManager layerManager
	) {
		if (ref == null || ref.track() == null || ref.clip() == null) {
			return new BuildLayerClipSummary("", null, 0);
		}
		String trackLabel = ref.track().getName().isBlank() ? ref.track().getId() : ref.track().getName();
		String layerName = null;
		String layerId = findBoundLayerId(ref.clip());
		if (layerId != null && layerManager != null) {
			BuildLayer layer = layerManager.get(layerId);
			if (layer != null) {
				layerName = layer.getName();
			}
		}
		return new BuildLayerClipSummary(trackLabel, layerName, ref.clip().getEvents().size());
	}

	ApplyResult applyAudioClipProperties(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		@Nullable String label
	) {
		Map<String, String> metadata = new HashMap<>();
		if (label != null && ref != null && ref.clip() != null) {
			metadata.put("clipLabel_" + ref.clip().getId(), label.trim());
		}
		return applyClipTiming(ref, timeline, commandManager, newStart, newEnd, metadata);
	}

	ApplyResult applyClipTiming(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		@Nullable Map<String, String> metadataUpdates
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.clip() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_clip"));
		}
		double oldStart = ref.clip().getStartTimeSeconds();
		double oldEnd = ref.clip().getEndTimeSeconds();
		Map<String, String> metadata = metadataUpdates != null
			? new HashMap<>(metadataUpdates)
			: new HashMap<>();
		String clipId = ref.clip().getId();
		double applyStart = newStart;
		double applyEnd = newEnd;
		boolean audioTrack = ref.track() != null
			&& Timeline.TRACK_ID_AUDIO.equals(ref.track().getId());
		// Reject inverted ranges before asset clamp so properties validation stays strict.
		if (audioTrack && clipId != null && !clipId.isBlank() && newEnd > newStart) {
			double previousSource = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.getSourceStartSeconds(timeline, clipId);
			double assetDuration = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.resolveAssetDurationSeconds(timeline, clipId);
			double[] clamped = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.clampAudioClipTiming(
					oldStart, oldEnd, newStart, newEnd, previousSource, assetDuration);
			applyStart = clamped[0];
			applyEnd = clamped[1];
			// BB-174: properties must refuse the same audio overlaps as Paste / Move.
			if (!com.beatblock.timeline.editing.AudioClipEditConstraints.isProposedBoundsLegal(
				ref.track(), clipId, applyStart, applyEnd)) {
				return new ApplyResult.Err(BBTexts.get("beatblock.message.audio_clip_overlap"));
			}
			double nextSource = clamped[2];
			String key = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.CLIP_AUDIO_SOURCE_START_PREFIX + clipId;
			if (nextSource > 0.0 && Double.isFinite(nextSource)) {
				metadata.put(key, Double.toString(nextSource));
			} else if (Math.abs(nextSource - previousSource) > 1e-12
				|| Math.abs(applyStart - oldStart) > 1e-12) {
				metadata.put(key, "");
			}
		}
		boolean cameraTrack = ref.track() != null
			&& com.beatblock.timeline.editing.CameraClipEditPolicy.isCameraTrack(ref.track());
		if (cameraTrack && clipId != null && !clipId.isBlank()
			&& !com.beatblock.timeline.editing.CameraClipEditPolicy.isProposedBoundsLegal(
				ref.track(), clipId, applyStart, applyEnd)) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.camera_clip_overlap"));
		}
		Map<String, Double> existingTimes = new HashMap<>();
		for (TimelineEvent ev : ref.clip().getEvents()) {
			existingTimes.put(ev.getId(), ev.getTimeSeconds());
		}
		var result = ClipTimingPropertiesEditor.buildSnapshot(
			oldStart,
			applyStart,
			applyEnd,
			existingTimes,
			metadata,
			timeline
		);
		if (result instanceof ClipTimingPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((ClipTimingPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.captureClipOnly(ref.clip(), timeline, ref.clip().getId());
		before = withPreservedMetadataKeys(before, timeline, metadata);
		return committer.commitClipEdit(ref, timeline, commandManager, before, after);
	}

	boolean isTrackLocked(Timeline timeline, TimelineEditor editor, String trackId) {
		if (editor == null || trackId == null || trackId.isBlank()) {
			return false;
		}
		int rowIndex = logicalRowForTrackId(timeline, trackId);
		return rowIndex >= 0 && editor.getTrackListState().isLocked(rowIndex);
	}

	private static AnimationEventSnapshot withPreservedMetadataKeys(
		AnimationEventSnapshot before,
		@Nullable Timeline timeline,
		@Nullable Map<String, String> keysToPreserve
	) {
		if (before == null || keysToPreserve == null || keysToPreserve.isEmpty()) {
			return before;
		}
		Map<String, String> merged = new HashMap<>(before.timelineMetadata());
		for (String key : keysToPreserve.keySet()) {
			if (key == null || key.isBlank()) {
				continue;
			}
			Object current = timeline != null ? timeline.getMetadata(key) : null;
			merged.put(key, current != null ? String.valueOf(current) : "");
		}
		return new AnimationEventSnapshot(
			before.timeSeconds(),
			before.parameters(),
			before.clipStartSeconds(),
			before.clipEndSeconds(),
			before.clipEventTimesById(),
			merged,
			before.timelineDurationSeconds()
		);
	}

	private static EventPropertiesRef resolveSelectedClipRef(Timeline timeline, SelectionState selectionState) {
		if (timeline == null || selectionState == null || selectionState.getSelectedClips().isEmpty()) {
			return null;
		}
		List<String> clipIds = new ArrayList<>(selectionState.getSelectedClips());
		clipIds.sort(String::compareTo);
		for (String clipId : clipIds) {
			if (clipId == null || clipId.isBlank()) continue;
			for (Track track : timeline.getTracks()) {
				Clip clip = track.getClip(clipId);
				if (clip == null) continue;
				if (Timeline.TRACK_ID_CAMERA.equals(track.getId())) {
					TimelineEvent segmentHead = CameraTrackFactory.findSegmentHeadEvent(clip);
					if (segmentHead != null) {
						return new EventPropertiesRef(track, clip, segmentHead);
					}
				}
				return new EventPropertiesRef(track, clip, null);
			}
		}
		return null;
	}

	private static EventPropertiesRef resolveSelectedEventRefFromEvents(
		Timeline timeline,
		SelectionState selectionState
	) {
		if (timeline == null || selectionState == null || selectionState.getSelectedEvents().isEmpty()) {
			return null;
		}
		List<String> selectedIds = new ArrayList<>(selectionState.getSelectedEvents());
		selectedIds.sort(String::compareTo);
		for (String eventId : selectedIds) {
			for (Track track : timeline.getTracks()) {
				for (Clip clip : track.getClips()) {
					TimelineEvent event = clip.getEvent(eventId);
					if (event != null) {
						return new EventPropertiesRef(track, clip, event);
					}
				}
			}
		}
		return null;
	}

	private static @Nullable String findBoundLayerId(Clip clip) {
		if (clip == null) return null;
		for (TimelineEvent event : clip.getEvents()) {
			StageEventPayload payload = StageEventPayloadCodec.decode(event.getParameters());
			if (payload instanceof StageEventPayload.Build build
				&& build.layerId() != null
				&& !build.layerId().isBlank()) {
				return build.layerId();
			}
			Object raw = event.getParameters().get("layerId");
			if (raw != null && !raw.toString().isBlank()) {
				return raw.toString();
			}
		}
		return null;
	}

	private static String metadataString(Timeline timeline, String key) {
		if (timeline == null || key == null) return "";
		Object raw = timeline.getMetadata(key);
		return raw != null ? raw.toString() : "";
	}

	private static int logicalRowForTrackId(Timeline timeline, String trackId) {
		if (trackId == null || trackId.isBlank()) return -1;
		switch (trackId) {
			case Timeline.TRACK_ID_AUDIO -> { return TimelineTrackMeta.ROW_AUDIO_GROUP; }
			case Timeline.TRACK_ID_ANIMATION_BLOCK -> { return TimelineTrackMeta.ROW_ANIM_BLOCK; }
			case Timeline.TRACK_ID_ANIMATION_AUTO -> { return TimelineTrackMeta.ROW_ANIM_AUTO; }
			case Timeline.TRACK_ID_CAMERA -> { return TimelineTrackMeta.ROW_CAMERA; }
			case Timeline.TRACK_ID_GLOBAL -> { return TimelineTrackMeta.ROW_GLOBAL_EVENT; }
			default -> {}
		}
		if (timeline != null && Timeline.isBlockAnimationFeatureTrackId(trackId)) {
			List<TrackDefinition> defs = TrackRegistry.buildBlockAnimationControlTracks(timeline);
			for (int i = 0; i < defs.size() && i < TimelineTrackMeta.MAX_ANIMATION_SUB_ROWS; i++) {
				if (trackId.equals(defs.get(i).getKey())) {
					return TimelineTrackMeta.ROW_ANIM_FEATURES_START + i;
				}
			}
		}
		return -1;
	}
}
