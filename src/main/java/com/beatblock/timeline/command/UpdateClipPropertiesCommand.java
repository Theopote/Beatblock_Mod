package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.generation.TimelineEventOwnership;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Clip-only property edit: timing, child event time shifts, and timeline metadata.
 * Does not require a {@link com.beatblock.timeline.TimelineEvent} on the clip
 * (Audio / empty Camera / BuildLayer clips).
 */
public final class UpdateClipPropertiesCommand implements MergeableCommand {

	private final Timeline timeline;
	private final String trackId;
	private final String clipId;
	private final AnimationEventSnapshot before;
	private final AnimationEventSnapshot after;
	private final Map<String, Map<String, Object>> parametersBefore;
	private final long mergeAnchorMs;

	public UpdateClipPropertiesCommand(
		@NonNull Timeline timeline,
		@NonNull String trackId,
		@NonNull String clipId,
		@NonNull AnimationEventSnapshot before,
		@NonNull AnimationEventSnapshot after
	) {
		this(
			timeline, trackId, clipId, before, after,
			captureEventParameters(timeline, trackId, clipId),
			System.currentTimeMillis()
		);
	}

	UpdateClipPropertiesCommand(
		@NonNull Timeline timeline,
		@NonNull String trackId,
		@NonNull String clipId,
		@NonNull AnimationEventSnapshot before,
		@NonNull AnimationEventSnapshot after,
		long mergeAnchorMs
	) {
		this(
			timeline, trackId, clipId, before, after,
			captureEventParameters(timeline, trackId, clipId),
			mergeAnchorMs
		);
	}

	private UpdateClipPropertiesCommand(
		@NonNull Timeline timeline,
		@NonNull String trackId,
		@NonNull String clipId,
		@NonNull AnimationEventSnapshot before,
		@NonNull AnimationEventSnapshot after,
		@NonNull Map<String, Map<String, Object>> parametersBefore,
		long mergeAnchorMs
	) {
		this.timeline = timeline;
		this.trackId = trackId;
		this.clipId = clipId;
		this.before = before;
		this.after = after;
		this.parametersBefore = parametersBefore;
		this.mergeAnchorMs = mergeAnchorMs;
	}

	@Override
	public long mergeWindowMs() {
		return CommandMergePolicy.DEFAULT_MERGE_WINDOW_MS;
	}

	@Override
	public boolean canMergeWith(Command other) {
		if (!(other instanceof UpdateClipPropertiesCommand cmd)) return false;
		if (!CommandMergePolicy.withinMergeWindow(mergeAnchorMs, mergeWindowMs())) return false;
		if (!CommandMergePolicy.withinMergeWindow(cmd.mergeAnchorMs, cmd.mergeWindowMs())) return false;
		return timeline == cmd.timeline
			&& trackId.equals(cmd.trackId)
			&& clipId.equals(cmd.clipId);
	}

	@Override
	public @NonNull Command mergeWith(@NonNull Command other) {
		UpdateClipPropertiesCommand cmd = (UpdateClipPropertiesCommand) other;
		return new UpdateClipPropertiesCommand(
			timeline, trackId, clipId, before, cmd.after, parametersBefore, mergeAnchorMs);
	}

	@Override
	public void execute() {
		apply(after, true);
	}

	@Override
	public void undo() {
		apply(before, false);
	}

	private void apply(@Nullable AnimationEventSnapshot snapshot, boolean promoteOnEdit) {
		if (timeline == null || snapshot == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		Clip clip = track.getClip(clipId);
		if (clip == null) return;
		snapshot.applyTo(null, clip, timeline);
		for (TimelineEvent event : clip.getEvents()) {
			if (event == null) continue;
			if (promoteOnEdit) {
				event.setParameters(TimelineEventOwnership.promoteOnUserEdit(event.getParameters()));
			} else {
				Map<String, Object> original = parametersBefore.get(event.getId());
				if (original != null) {
					event.setParameters(original);
				}
			}
		}
		if (Timeline.isAnimationEventsTrackId(trackId)
			|| Timeline.TRACK_ID_CAMERA.equals(trackId)
			|| Timeline.TRACK_ID_GLOBAL.equals(trackId)
			|| Timeline.TRACK_ID_AUDIO.equals(trackId)
			|| com.beatblock.timeline.layer.BuildLayerTrackSupport.isBuildLayerTrackId(trackId)) {
			timeline.markAnimationEventsDirty(trackId);
		}
	}

	private static Map<String, Map<String, Object>> captureEventParameters(
		Timeline timeline, String trackId, String clipId
	) {
		Track track = timeline.getTrack(trackId);
		Clip clip = track != null ? track.getClip(clipId) : null;
		if (clip == null) {
			return Map.of();
		}
		Map<String, Map<String, Object>> captured = new LinkedHashMap<>();
		for (TimelineEvent event : clip.getEvents()) {
			if (event != null) {
				captured.put(event.getId(), event.getParameters());
			}
		}
		return Map.copyOf(captured);
	}
}
