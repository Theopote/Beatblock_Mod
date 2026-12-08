package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.editing.AudioClipEditConstraints;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.CreatedClipRef;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.ModifiedClipBounds;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.PasteResult;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard.PastedEventRef;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 从时间线剪贴板粘贴事件 / 完整 Clip，支持撤销/重做。 */
public final class PasteTimelineEventsCommand implements AppliedCommand {

	private final TimelineInteractionClipboard.PasteRequest request;
	private PasteResult snapshot = PasteResult.empty();
	private boolean applied;

	public PasteTimelineEventsCommand(TimelineInteractionClipboard.PasteRequest request) {
		this.request = request;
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
		if (!snapshot.isEmpty()) {
			// BB-179: revalidate targets before reporting redo success.
			if (!canReapply(snapshot)) {
				return;
			}
			reapply(snapshot);
			applied = true;
			return;
		}
		snapshot = TimelineInteractionClipboard.pasteUndoable(request);
		applied = !snapshot.isEmpty();
	}

	@Override
	public void undo() {
		if (!applied || snapshot.isEmpty()) {
			return;
		}
		removeApplied(snapshot);
		applied = false;
	}

	private boolean canReapply(PasteResult result) {
		Timeline timeline = request.timeline();
		if (timeline == null) return false;
		for (CreatedClipRef created : result.createdClips()) {
			Track track = timeline.getTrack(created.trackId());
			if (track == null) return false;
			if (TimelineInteractiveTrackSlots.isTrackLocked(
				timeline, request.trackListState(), created.trackId())) {
				return false;
			}
			// BB-184: refuse identity conflict instead of mutating an existing clip.
			if (track.getClip(created.clipId()) != null) {
				return false;
			}
			if (AudioClipEditConstraints.isAudioTrack(track)
				&& AudioClipEditConstraints.wouldOverlap(
					track, null, created.startTimeSeconds(), created.endTimeSeconds())) {
				return false;
			}
		}
		for (ModifiedClipBounds modified : result.modifiedClips()) {
			Track track = timeline.getTrack(modified.trackId());
			if (track == null) return false;
			if (TimelineInteractiveTrackSlots.isTrackLocked(
				timeline, request.trackListState(), modified.trackId())) {
				return false;
			}
			Clip clip = track.getClip(modified.clipId());
			if (clip == null) return false;
			if (AudioClipEditConstraints.isAudioTrack(track)
				&& AudioClipEditConstraints.wouldOverlap(
					track, modified.clipId(), modified.newStartSeconds(), modified.newEndSeconds())) {
				return false;
			}
		}
		for (PastedEventRef pasted : result.pastedEvents()) {
			Track track = timeline.getTrack(pasted.trackId());
			if (track == null) return false;
			if (TimelineInteractiveTrackSlots.isTrackLocked(
				timeline, request.trackListState(), pasted.trackId())) {
				return false;
			}
			boolean createdHere = false;
			for (CreatedClipRef created : result.createdClips()) {
				if (created.clipId().equals(pasted.clipId())) {
					createdHere = true;
					break;
				}
			}
			if (!createdHere) {
				Clip clip = track.getClip(pasted.clipId());
				if (clip == null) {
					return false;
				}
				if (clip.getEvent(pasted.event().getId()) != null) {
					return false;
				}
			}
		}
		return true;
	}

	private void reapply(PasteResult result) {
		Timeline timeline = request.timeline();
		if (timeline == null) {
			return;
		}
		Set<String> dirtyTracks = new HashSet<>();
		Map<String, Clip> clipsById = new HashMap<>();
		if (request.selectionState() != null) {
			request.selectionState().clearEvents();
			request.selectionState().clearClips();
		}
		for (CreatedClipRef created : result.createdClips()) {
			Track track = timeline.getTrack(created.trackId());
			if (track == null) {
				continue;
			}
			Clip clip = track.getClip(created.clipId());
			if (clip == null) {
				clip = new Clip(created.clipId(), created.startTimeSeconds(), created.endTimeSeconds());
				track.addClip(clip);
			} else {
				clip.setStartTimeSeconds(created.startTimeSeconds());
				clip.setEndTimeSeconds(created.endTimeSeconds());
			}
			TimelineInteractionClipboard.applyClipMetadataByPrefix(
				timeline, created.clipId(), created.appliedMetadata());
			clipsById.put(created.clipId(), clip);
			dirtyTracks.add(track.getId());
			if (request.selectionState() != null) {
				request.selectionState().selectClip(created.clipId());
			}
		}
		for (ModifiedClipBounds modified : result.modifiedClips()) {
			Track track = timeline.getTrack(modified.trackId());
			if (track == null) continue;
			Clip clip = track.getClip(modified.clipId());
			if (clip == null) continue;
			clip.setStartTimeSeconds(modified.newStartSeconds());
			clip.setEndTimeSeconds(modified.newEndSeconds());
			dirtyTracks.add(track.getId());
		}
		for (PastedEventRef pasted : result.pastedEvents()) {
			Track track = timeline.getTrack(pasted.trackId());
			if (track == null) {
				continue;
			}
			Clip clip = clipsById.get(pasted.clipId());
			if (clip == null) {
				clip = track.getClip(pasted.clipId());
			}
			if (clip == null) {
				continue;
			}
			if (clip.getEvent(pasted.event().getId()) == null) {
				clip.addEvent(cloneEvent(pasted.event()));
			}
			dirtyTracks.add(track.getId());
			if (request.selectionState() != null) {
				request.selectionState().selectEvent(pasted.event().getId());
			}
		}
		for (String trackId : dirtyTracks) {
			timeline.markAnimationEventsDirty(trackId);
		}
		if (result.durationAfterSeconds() > 0.0
			|| result.durationBeforeSeconds() > 0.0) {
			timeline.setDurationSeconds(result.durationAfterSeconds());
		}
	}

	private void removeApplied(PasteResult result) {
		Timeline timeline = request.timeline();
		if (timeline == null) {
			return;
		}
		Set<String> dirtyTracks = new HashSet<>();
		for (int i = result.pastedEvents().size() - 1; i >= 0; i--) {
			PastedEventRef pasted = result.pastedEvents().get(i);
			Track track = timeline.getTrack(pasted.trackId());
			if (track == null) {
				continue;
			}
			Clip clip = track.getClip(pasted.clipId());
			if (TimelineOperations.removeEvent(clip, pasted.event().getId())) {
				dirtyTracks.add(track.getId());
			}
		}
		for (int i = result.createdClips().size() - 1; i >= 0; i--) {
			CreatedClipRef created = result.createdClips().get(i);
			Track track = timeline.getTrack(created.trackId());
			if (track == null) {
				continue;
			}
			TimelineInteractionClipboard.clearClipMetadataByPrefix(
				timeline, created.clipId(), created.appliedMetadata());
			if (track.getClip(created.clipId()) != null) {
				track.removeClip(created.clipId());
				dirtyTracks.add(track.getId());
			}
		}
		for (ModifiedClipBounds modified : result.modifiedClips()) {
			Track track = timeline.getTrack(modified.trackId());
			if (track == null) continue;
			Clip clip = track.getClip(modified.clipId());
			if (clip == null) continue;
			clip.setStartTimeSeconds(modified.originalStartSeconds());
			clip.setEndTimeSeconds(modified.originalEndSeconds());
			dirtyTracks.add(track.getId());
		}
		for (String trackId : dirtyTracks) {
			timeline.markAnimationEventsDirty(trackId);
		}
		timeline.setDurationSeconds(result.durationBeforeSeconds());
	}

	private static TimelineEvent cloneEvent(TimelineEvent source) {
		return new TimelineEvent(
			source.getId(),
			source.getTimeSeconds(),
			source.getType(),
			new java.util.HashMap<>(source.getParameters())
		);
	}
}
