package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import com.beatblock.timeline.generation.TimelineEventOwnership;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 片段拖动 / 缩放：execute 应用 after 快照，undo 恢复 before 快照。
 * <p>
 * Forward apply promotes {@code GENERATED} events on affected clips to {@code USER_EDITED}.
 * Undo restores pre-drag parameters / ownership (BB-167).
 * Audio source-start is carried as absolute state inside the snapshots (no delta re-apply).
 * No-op when {@code before.equals(after)}; {@link #wasApplied()} stays false so history is not committed.
 */
public final class ApplyClipDragCommand implements MergeableCommand, AppliedCommand {

	private final Timeline timeline;
	private final ClipDragStateSnapshot before;
	private final ClipDragStateSnapshot after;
	private final long mergeAnchorMs;
	private Map<String, Map<String, Object>> parametersBefore = Map.of();
	private boolean parametersCaptured;
	private boolean applied;

	public ApplyClipDragCommand(
		@NonNull Timeline timeline,
		@NonNull ClipDragStateSnapshot before,
		@NonNull ClipDragStateSnapshot after
	) {
		this(timeline, before, after, System.currentTimeMillis());
	}

	ApplyClipDragCommand(
		@NonNull Timeline timeline,
		@NonNull ClipDragStateSnapshot before,
		@NonNull ClipDragStateSnapshot after,
		long mergeAnchorMs
	) {
		this(timeline, before, after, Map.of(), false, mergeAnchorMs);
	}

	private ApplyClipDragCommand(
		@NonNull Timeline timeline,
		@NonNull ClipDragStateSnapshot before,
		@NonNull ClipDragStateSnapshot after,
		@NonNull Map<String, Map<String, Object>> parametersBefore,
		boolean parametersCaptured,
		long mergeAnchorMs
	) {
		this.timeline = timeline;
		this.before = before;
		this.after = after;
		this.parametersBefore = Map.copyOf(parametersBefore);
		this.parametersCaptured = parametersCaptured;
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
		if (!(other instanceof ApplyClipDragCommand cmd)) return false;
		if (!CommandMergePolicy.withinMergeWindow(mergeAnchorMs, mergeWindowMs())) return false;
		if (!CommandMergePolicy.withinMergeWindow(cmd.mergeAnchorMs, cmd.mergeWindowMs())) return false;
		return timeline == cmd.timeline && after.equals(cmd.before);
	}

	@Override
	public @NonNull Command mergeWith(@NonNull Command other) {
		ApplyClipDragCommand cmd = (ApplyClipDragCommand) other;
		return new ApplyClipDragCommand(
			timeline, before, cmd.after, parametersBefore, parametersCaptured, mergeAnchorMs);
	}

	@Override
	public void execute() {
		applied = false;
		if (timeline == null || after == null || before.equals(after)) {
			return;
		}
		if (!parametersCaptured) {
			parametersBefore = captureAffectedParameters();
			parametersCaptured = true;
		}
		after.applyTo(timeline);
		promoteAffectedEvents();
		applied = true;
	}

	@Override
	public void undo() {
		if (!applied) return;
		if (before != null) before.applyTo(timeline);
		for (Map.Entry<String, Map<String, Object>> entry : parametersBefore.entrySet()) {
			TimelineEvent event = findEvent(entry.getKey());
			if (event != null) {
				event.setParameters(new HashMap<>(entry.getValue()));
			}
		}
		applied = false;
	}

	private Map<String, Map<String, Object>> captureAffectedParameters() {
		Map<String, Map<String, Object>> captured = new LinkedHashMap<>();
		for (String eventId : affectedEventIds()) {
			TimelineEvent event = findEvent(eventId);
			if (event != null) {
				captured.put(eventId, Map.copyOf(event.getParameters()));
			}
		}
		return Map.copyOf(captured);
	}

	private void promoteAffectedEvents() {
		if (timeline == null || after == null) return;
		for (ClipDragStateSnapshot.ClipBounds bounds : after.clipsByKey().values()) {
			Track track = timeline.getTrack(bounds.trackId());
			if (track == null) continue;
			Clip clip = track.getClip(bounds.clipId());
			if (clip == null) continue;
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null) continue;
				event.setParameters(TimelineEventOwnership.promoteOnUserEdit(event.getParameters()));
			}
			if (Timeline.isAnimationEventsTrackId(bounds.trackId())) {
				timeline.markAnimationEventsDirty(bounds.trackId());
			}
		}
		for (String eventId : after.eventTimesById().keySet()) {
			TimelineEvent event = findEvent(eventId);
			if (event == null) continue;
			event.setParameters(TimelineEventOwnership.promoteOnUserEdit(event.getParameters()));
		}
	}

	private Set<String> affectedEventIds() {
		LinkedHashSet<String> ids = new LinkedHashSet<>();
		ids.addAll(before.eventTimesById().keySet());
		ids.addAll(after.eventTimesById().keySet());
		for (ClipDragStateSnapshot.ClipBounds bounds : after.clipsByKey().values()) {
			Track track = timeline.getTrack(bounds.trackId());
			Clip clip = track != null ? track.getClip(bounds.clipId()) : null;
			if (clip == null) continue;
			for (TimelineEvent event : clip.getEvents()) {
				if (event != null) ids.add(event.getId());
			}
		}
		return ids;
	}

	private @Nullable TimelineEvent findEvent(@Nullable String eventId) {
		if (timeline == null || eventId == null) return null;
		for (Track track : timeline.getTracks()) {
			for (Clip clip : track.getClips()) {
				TimelineEvent event = clip.getEvent(eventId);
				if (event != null) return event;
			}
		}
		return null;
	}
}
