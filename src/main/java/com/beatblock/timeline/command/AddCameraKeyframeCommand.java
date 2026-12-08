package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Undoable insert of a {@link EventType#CAMERA_KEYFRAME} onto an existing camera clip.
 * <p>
 * First apply freezes the created event identity; Redo restores that snapshot and does not
 * allocate a new ID (BB-188).
 */
public final class AddCameraKeyframeCommand implements AppliedCommand {

	private final Timeline timeline;
	private final String clipId;
	private final double timeSeconds;
	private final Map<String, Object> parameters;
	private @Nullable TimelineEvent frozenEvent;
	private double previousDurationSeconds;
	private double durationAfterSeconds;
	private boolean applied;

	public AddCameraKeyframeCommand(
		Timeline timeline,
		String clipId,
		double timeSeconds,
		Map<String, Object> parameters
	) {
		this.timeline = Objects.requireNonNull(timeline, "timeline");
		this.clipId = Objects.requireNonNull(clipId, "clipId");
		this.timeSeconds = timeSeconds;
		this.parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters"));
	}

	public @Nullable String createdEventId() {
		return applied && frozenEvent != null ? frozenEvent.getId() : null;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		if (applied) {
			return;
		}
		if (frozenEvent != null) {
			if (!canReapply()) {
				return;
			}
			restoreFrozenEvent();
			timeline.setDurationSeconds(durationAfterSeconds);
			applied = true;
			return;
		}

		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) {
			return;
		}
		Clip clip = track.getClip(clipId);
		if (clip == null) {
			return;
		}
		previousDurationSeconds = timeline.getDurationSeconds();
		TimelineEvent event = TimelineOperations.addEvent(
			clip, timeSeconds, EventType.CAMERA_KEYFRAME, parameters);
		if (event == null) {
			return;
		}
		frozenEvent = copyEvent(event);
		durationAfterSeconds = Math.max(previousDurationSeconds, clip.getEndTimeSeconds());
		timeline.setDurationSeconds(durationAfterSeconds);
		timeline.markAnimationEventsDirty(Timeline.TRACK_ID_CAMERA);
		applied = true;
	}

	@Override
	public void undo() {
		if (!applied || frozenEvent == null) {
			return;
		}
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track != null) {
			Clip clip = track.getClip(clipId);
			if (clip != null) {
				TimelineOperations.removeEvent(clip, frozenEvent.getId());
			}
			timeline.markAnimationEventsDirty(Timeline.TRACK_ID_CAMERA);
		}
		timeline.setDurationSeconds(previousDurationSeconds);
		applied = false;
	}

	private boolean canReapply() {
		if (frozenEvent == null) {
			return false;
		}
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) {
			return false;
		}
		Clip clip = track.getClip(clipId);
		if (clip == null) {
			return false;
		}
		TimelineEvent existing = clip.getEvent(frozenEvent.getId());
		return existing == null;
	}

	private void restoreFrozenEvent() {
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null || frozenEvent == null) {
			return;
		}
		Clip clip = track.getClip(clipId);
		if (clip == null) {
			return;
		}
		clip.addEvent(copyEvent(frozenEvent));
		timeline.markAnimationEventsDirty(Timeline.TRACK_ID_CAMERA);
	}

	private static TimelineEvent copyEvent(TimelineEvent source) {
		Map<String, Object> params = new HashMap<>(source.getParameters());
		return new TimelineEvent(source.getId(), source.getTimeSeconds(), source.getType(), params);
	}
}
