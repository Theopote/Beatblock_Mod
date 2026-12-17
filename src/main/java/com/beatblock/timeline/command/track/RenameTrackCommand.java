package com.beatblock.timeline.command.track;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.Command;
import org.jspecify.annotations.Nullable;

public final class RenameTrackCommand implements Command {

	private final Timeline timeline;
	private final String trackId;
	private final String newName;
	private @Nullable String previousName;

	public RenameTrackCommand(Timeline timeline, String trackId, String newName) {
		this.timeline = timeline;
		this.trackId = trackId;
		this.newName = newName != null ? newName.trim() : "";
	}

	@Override
	public void execute() {
		if (timeline == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		previousName = track.getName();
		track.setName(newName);
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || previousName == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		track.setName(previousName);
		timeline.bumpDocumentGeneration();
	}
}