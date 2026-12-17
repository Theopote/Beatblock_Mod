package com.beatblock.timeline.command.track;

import com.beatblock.timeline.CoreTimelineTracks;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TrackSnapshots;
import com.beatblock.timeline.command.Command;
import org.jspecify.annotations.Nullable;

/** EE.1: undoable delete with full track snapshot restore. */
public final class DeleteTrackCommand implements Command {

	private final Timeline timeline;
	private final String trackId;
	private TrackSnapshots.@Nullable TrackSnapshot removed;

	public DeleteTrackCommand(Timeline timeline, String trackId) {
		this.timeline = timeline;
		this.trackId = trackId;
	}

	@Override
	public void execute() {
		if (timeline == null || trackId == null || trackId.isBlank()) return;
		if (CoreTimelineTracks.isProtectedFromDeletion(trackId)) return;
		var track = timeline.getTrack(trackId);
		if (track == null) return;
		removed = TrackSnapshots.copyOf(track, TrackSnapshots.indexOfTrack(timeline, trackId));
		timeline.removeTrack(trackId);
		timeline.markAnimationEventsDirty(trackId);
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || removed == null) return;
		int at = Math.max(0, removed.listIndex());
		timeline.insertTrackAt(at, removed.track());
		timeline.markAnimationEventsDirty(removed.track().getId());
		timeline.bumpDocumentGeneration();
		removed = null;
	}
}