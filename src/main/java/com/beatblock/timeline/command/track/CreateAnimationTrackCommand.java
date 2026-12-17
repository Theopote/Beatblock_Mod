package com.beatblock.timeline.command.track;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.Command;
import org.jspecify.annotations.Nullable;

/** EE.1: undoable create of a dynamic ANIMATION track. */
public final class CreateAnimationTrackCommand implements Command, AppliedCommand {

	private final Timeline timeline;
	private @Nullable String createdTrackId;
	private @Nullable String createdTrackName;
	private boolean present;
	private boolean lastExecuteApplied;

	public CreateAnimationTrackCommand(Timeline timeline) {
		this(timeline, null);
	}

	public CreateAnimationTrackCommand(Timeline timeline, @Nullable String requestedName) {
		this.timeline = timeline;
		this.createdTrackName = requestedName;
	}

	@Override
	public void execute() {
		lastExecuteApplied = false;
		if (timeline == null || !DynamicAnimationTrackSupport.canCreateMore(timeline)) {
			return;
		}
		if (createdTrackId == null) {
			createdTrackId = DynamicAnimationTrackSupport.nextTrackId();
		}
		Track existing = timeline.getTrack(createdTrackId);
		if (existing != null) {
			if (present && DynamicAnimationTrackSupport.isDynamicAnimationTrack(existing)) {
				return;
			}
			return;
		}
		if (present) {
			present = false;
		}
		String name = createdTrackName != null && !createdTrackName.isBlank()
			? createdTrackName.trim()
			: DynamicAnimationTrackSupport.nextDefaultTrackName(timeline);
		createdTrackName = name;
		Track track = new Track(createdTrackId, name, TrackType.ANIMATION);
		DynamicAnimationTrackSupport.insertTrack(timeline, track);
		present = true;
		lastExecuteApplied = true;
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || createdTrackId == null || !present) {
			return;
		}
		timeline.removeTrack(createdTrackId);
		present = false;
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
		lastExecuteApplied = false;
	}

	@Override
	public boolean wasApplied() {
		return lastExecuteApplied;
	}

	public @Nullable String getCreatedTrackId() {
		return createdTrackId;
	}
}