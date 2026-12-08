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
 * <p>
 * Refuses (no history commit) when the clip is missing or {@code before.equals(after)}.
 */
public final class UpdateClipPropertiesCommand implements MergeableCommand, AppliedCommand {

	private final Timeline timeline;
	private final String trackId;
	private final String clipId;
	private final AnimationEventSnapshot before;
	private final AnimationEventSnapshot after;
	private final Map<String, Map<String, Object>> parametersBefore;
	private final long mergeAnchorMs;
	private boolean applied;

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
	public boolean wasApplied() {
		return applied;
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
		if (timeline != cmd.timeline
			|| !trackId.equals(cmd.trackId)
			|| !clipId.equals(cmd.clipId)) {
			return false;
		}
		// BB-168: only merge same-field continuous tweaks — refuse when metadata key sets differ.
		return before.timelineMetadata().keySet().equals(cmd.before.timelineMetadata().keySet())
			&& after.timelineMetadata().keySet().equals(cmd.after.timelineMetadata().keySet())
			&& metadataCompatible(before, after, cmd.before, cmd.after);
	}

	/**
	 * Same timing/event-time keys may merge; refuse when one edit only touches metadata keys
	 * the other does not change (label then source-start style mixes).
	 */
	private static boolean metadataCompatible(
		AnimationEventSnapshot aBefore,
		AnimationEventSnapshot aAfter,
		AnimationEventSnapshot bBefore,
		AnimationEventSnapshot bAfter
	) {
		boolean aTouchesMeta = !aBefore.timelineMetadata().equals(aAfter.timelineMetadata());
		boolean bTouchesMeta = !bBefore.timelineMetadata().equals(bAfter.timelineMetadata());
		if (aTouchesMeta != bTouchesMeta) {
			return false;
		}
		if (!aTouchesMeta) {
			return true;
		}
		return changedMetadataKeys(aBefore, aAfter).equals(changedMetadataKeys(bBefore, bAfter));
	}

	private static java.util.Set<String> changedMetadataKeys(
		AnimationEventSnapshot from,
		AnimationEventSnapshot to
	) {
		java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
		keys.addAll(from.timelineMetadata().keySet());
		keys.addAll(to.timelineMetadata().keySet());
		java.util.LinkedHashSet<String> changed = new java.util.LinkedHashSet<>();
		for (String key : keys) {
			String a = from.timelineMetadata().get(key);
			String b = to.timelineMetadata().get(key);
			if (!java.util.Objects.equals(a, b)) {
				changed.add(key);
			}
		}
		return changed;
	}

	@Override
	public @NonNull Command mergeWith(@NonNull Command other) {
		UpdateClipPropertiesCommand cmd = (UpdateClipPropertiesCommand) other;
		return new UpdateClipPropertiesCommand(
			timeline, trackId, clipId, before, cmd.after, parametersBefore, mergeAnchorMs);
	}

	@Override
	public void execute() {
		applied = false;
		if (before.equals(after)) {
			return;
		}
		if (apply(after, true)) {
			applied = true;
		}
	}

	@Override
	public void undo() {
		if (!applied) return;
		apply(before, false);
		applied = false;
	}

	private boolean apply(@Nullable AnimationEventSnapshot snapshot, boolean promoteOnEdit) {
		if (timeline == null || snapshot == null) return false;
		Track track = timeline.getTrack(trackId);
		if (track == null) return false;
		Clip clip = track.getClip(clipId);
		if (clip == null) return false;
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
		return true;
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
