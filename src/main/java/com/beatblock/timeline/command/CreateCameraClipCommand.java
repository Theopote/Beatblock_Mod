package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Undoable camera-track write: runs a factory/writer once, freezes the created clip, then
 * undoes/redoes from that snapshot without re-running the generator (BB-189).
 * <p>
 * Used by Creator Camera Shot inserts and Timeline context-menu segment creation.
 */
public final class CreateCameraClipCommand implements AppliedCommand {

	private final Timeline timeline;
	private final Consumer<Timeline> write;
	private @Nullable String createdClipId;
	private @Nullable Clip frozenClip;
	private Map<String, Object> frozenMetadataByPrefix = Map.of();
	private double previousDurationSeconds;
	private double durationAfterSeconds;
	private boolean applied;
	private boolean generatorRan;

	public CreateCameraClipCommand(Timeline timeline, Consumer<Timeline> write) {
		this.timeline = Objects.requireNonNull(timeline, "timeline");
		this.write = Objects.requireNonNull(write, "write");
	}

	public @Nullable String createdClipId() {
		return applied ? createdClipId : null;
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
		if (frozenClip != null && createdClipId != null) {
			if (!canReapply()) {
				return;
			}
			restoreFrozenClip();
			timeline.setDurationSeconds(durationAfterSeconds);
			applied = true;
			return;
		}

		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) {
			return;
		}
		previousDurationSeconds = timeline.getDurationSeconds();
		Set<String> before = clipIds(track);
		write.accept(timeline);
		generatorRan = true;
		Track afterTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (afterTrack == null) {
			return;
		}
		Clip created = null;
		for (Clip clip : afterTrack.getClips()) {
			if (clip != null && clip.getId() != null && !before.contains(clip.getId())) {
				created = clip;
				break;
			}
		}
		if (created == null) {
			return;
		}
		if (!com.beatblock.timeline.editing.CameraClipEditPolicy.isProposedBoundsLegal(
			afterTrack, created.getId(), created.getStartTimeSeconds(), created.getEndTimeSeconds())) {
			afterTrack.removeClip(created.getId());
			timeline.setDurationSeconds(previousDurationSeconds);
			return;
		}
		createdClipId = created.getId();
		frozenClip = copyClip(created);
		frozenMetadataByPrefix = TimelineInteractionClipboard.captureClipMetadataByPrefix(
			timeline, createdClipId);
		durationAfterSeconds = timeline.getDurationSeconds();
		timeline.markAnimationEventsDirty(Timeline.TRACK_ID_CAMERA);
		applied = true;
	}

	@Override
	public void undo() {
		if (!applied || createdClipId == null) {
			return;
		}
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track != null) {
			track.removeClip(createdClipId);
			timeline.markAnimationEventsDirty(Timeline.TRACK_ID_CAMERA);
		}
		TimelineInteractionClipboard.clearClipMetadataByPrefix(
			timeline, createdClipId, frozenMetadataByPrefix);
		timeline.setDurationSeconds(previousDurationSeconds);
		applied = false;
	}

	/** Visible for tests: first apply ran the writer; redo must not. */
	boolean generatorRanOnLastApply() {
		return generatorRan && applied;
	}

	private boolean canReapply() {
		if (createdClipId == null || frozenClip == null) {
			return false;
		}
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null) {
			return false;
		}
		if (track.getClip(createdClipId) != null) {
			return false;
		}
		return com.beatblock.timeline.editing.CameraClipEditPolicy.isProposedBoundsLegal(
			track, createdClipId, frozenClip.getStartTimeSeconds(), frozenClip.getEndTimeSeconds());
	}

	private void restoreFrozenClip() {
		Track track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		if (track == null || frozenClip == null || createdClipId == null) {
			return;
		}
		track.addClip(copyClip(frozenClip));
		TimelineInteractionClipboard.applyClipMetadataByPrefix(
			timeline, createdClipId, frozenMetadataByPrefix);
		timeline.markAnimationEventsDirty(Timeline.TRACK_ID_CAMERA);
		generatorRan = false;
	}

	private static Set<String> clipIds(Track track) {
		Set<String> ids = new HashSet<>();
		for (Clip clip : track.getClips()) {
			if (clip != null && clip.getId() != null) {
				ids.add(clip.getId());
			}
		}
		return ids;
	}

	private static Clip copyClip(Clip source) {
		Clip copy = new Clip(source.getId(), source.getStartTimeSeconds(), source.getEndTimeSeconds());
		for (TimelineEvent event : source.getEvents()) {
			if (event == null) continue;
			Map<String, Object> params = new HashMap<>(event.getParameters());
			copy.addEvent(new TimelineEvent(event.getId(), event.getTimeSeconds(), event.getType(), params));
		}
		return copy;
	}
}
