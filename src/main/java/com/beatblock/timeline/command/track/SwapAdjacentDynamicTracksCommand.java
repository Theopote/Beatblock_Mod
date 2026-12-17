package com.beatblock.timeline.command.track;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.Command;

import java.util.ArrayList;
import java.util.List;

/** EE.2.3: swap one dynamic animation track with its document neighbor among dynamic tracks. */
public final class SwapAdjacentDynamicTracksCommand implements Command, AppliedCommand {

	private final Timeline timeline;
	private final String trackId;
	private final boolean moveUp;
	private List<Track> before;
	private boolean swapped;
	private boolean lastExecuteApplied;

	public SwapAdjacentDynamicTracksCommand(Timeline timeline, String trackId, boolean moveUp) {
		this.timeline = timeline;
		this.trackId = trackId;
		this.moveUp = moveUp;
	}

	@Override
	public void execute() {
		lastExecuteApplied = false;
		if (timeline == null || trackId == null || trackId.isBlank()) {
			return;
		}
		List<Track> tracks = new ArrayList<>(timeline.getTracks());
		int index = indexOf(tracks, trackId);
		if (index < 0 || !DynamicAnimationTrackSupport.isDynamicAnimationTrack(tracks.get(index))) {
			return;
		}
		int swapWith = moveUp ? index - 1 : index + 1;
		if (swapWith < 0 || swapWith >= tracks.size()) {
			return;
		}
		if (!DynamicAnimationTrackSupport.isDynamicAnimationTrack(tracks.get(swapWith))) {
			return;
		}
		if (before == null) {
			before = new ArrayList<>(tracks);
		}
		Track a = tracks.get(index);
		Track b = tracks.get(swapWith);
		tracks.set(index, b);
		tracks.set(swapWith, a);
		if (!timeline.replaceTrackList(tracks)) {
			return;
		}
		swapped = true;
		lastExecuteApplied = true;
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || before == null || !swapped) {
			return;
		}
		if (!timeline.replaceTrackList(before)) {
			return;
		}
		swapped = false;
		lastExecuteApplied = false;
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public boolean wasApplied() {
		return lastExecuteApplied;
	}

	private static int indexOf(List<Track> tracks, String id) {
		for (int i = 0; i < tracks.size(); i++) {
			if (id.equals(tracks.get(i).getId())) {
				return i;
			}
		}
		return -1;
	}
}