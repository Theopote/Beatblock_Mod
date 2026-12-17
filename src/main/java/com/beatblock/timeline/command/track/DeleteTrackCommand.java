package com.beatblock.timeline.command.track;

import com.beatblock.timeline.CoreTimelineTracks;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackSnapshots;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.Command;
import org.jspecify.annotations.Nullable;

/** EE.1: undoable delete with full track snapshot restore. */
public final class DeleteTrackCommand implements Command, AppliedCommand {

	private final Timeline timeline;
	private final String trackId;
	private TrackSnapshots.@Nullable TrackSnapshot removed;
	private boolean absent;
	private boolean lastExecuteApplied;

	public DeleteTrackCommand(Timeline timeline, String trackId) {
		this.timeline = timeline;
		this.trackId = trackId;
	}

	@Override
	public void execute() {
		lastExecuteApplied = false;
		if (timeline == null || trackId == null || trackId.isBlank()) return;
		if (CoreTimelineTracks.isProtectedFromDeletion(trackId)) return;

		Track track = timeline.getTrack(trackId);
		if (track == null) {
			return;
		}
		if (absent) {
			return;
		}

		if (removed == null) {
			removed = TrackSnapshots.copyOf(track, TrackSnapshots.indexOfTrack(timeline, trackId));
		}
		timeline.removeTrack(trackId);
		absent = true;
		lastExecuteApplied = true;
		timeline.markAnimationEventsDirty(trackId);
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || removed == null || !absent) return;
		removed.restoreInto(timeline);
		absent = false;
		timeline.markAnimationEventsDirty(removed.trackId());
		timeline.bumpDocumentGeneration();
		lastExecuteApplied = false;
	}

	@Override
	public boolean wasApplied() {
		return lastExecuteApplied;
	}
}