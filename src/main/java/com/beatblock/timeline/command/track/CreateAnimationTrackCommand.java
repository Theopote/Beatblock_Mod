package com.beatblock.timeline.command.track;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.command.Command;
import org.jspecify.annotations.Nullable;

/** EE.1: undoable create of a dynamic ANIMATION track. */
public final class CreateAnimationTrackCommand implements Command {

	private final Timeline timeline;
	private @Nullable String createdTrackId;
	private @Nullable String createdTrackName;

	public CreateAnimationTrackCommand(Timeline timeline) {
		this(timeline, null);
	}

	public CreateAnimationTrackCommand(Timeline timeline, @Nullable String requestedName) {
		this.timeline = timeline;
		this.createdTrackName = requestedName;
	}

	@Override
	public void execute() {
		if (timeline == null || !DynamicAnimationTrackSupport.canCreateMore(timeline)) {
			return;
		}
		createdTrackId = DynamicAnimationTrackSupport.nextTrackId();
		String name = createdTrackName != null && !createdTrackName.isBlank()
			? createdTrackName.trim()
			: DynamicAnimationTrackSupport.nextDefaultTrackName(timeline);
		createdTrackName = name;
		Track track = new Track(createdTrackId, name, TrackType.ANIMATION);
		DynamicAnimationTrackSupport.insertTrack(timeline, track);
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || createdTrackId == null) return;
		timeline.removeTrack(createdTrackId);
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
		createdTrackId = null;
	}

	public @Nullable String getCreatedTrackId() {
		return createdTrackId;
	}
}