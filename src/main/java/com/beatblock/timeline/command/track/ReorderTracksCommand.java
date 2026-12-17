package com.beatblock.timeline.command.track;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.Command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ReorderTracksCommand implements Command {

	private final Timeline timeline;
	private final List<String> newOrder;
	private List<Track> before;

	public ReorderTracksCommand(Timeline timeline, List<String> newOrder) {
		this.timeline = timeline;
		this.newOrder = List.copyOf(newOrder);
	}

	@Override
	public void execute() {
		if (timeline == null) return;
		before = new ArrayList<>(timeline.getTracks());
		Map<String, Track> byId = new HashMap<>();
		for (Track t : before) {
			byId.put(t.getId(), t);
		}
		Set<String> moved = new HashSet<>();
		List<Track> next = new ArrayList<>(before.size());
		for (String id : newOrder) {
			if (id == null || id.isBlank()) continue;
			Track t = byId.get(id);
			if (t != null) {
				next.add(t);
				moved.add(id);
			}
		}
		for (Track t : before) {
			if (!moved.contains(t.getId())) {
				next.add(t);
			}
		}
		timeline.replaceTrackList(next);
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || before == null) return;
		timeline.replaceTrackList(before);
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
		before = null;
	}
}