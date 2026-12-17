package com.beatblock.timeline.command.track;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.Command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
		List<Track> next = new ArrayList<>(before.size());
		for (String id : newOrder) {
			Track t = byId.remove(id);
			if (t != null) next.add(t);
		}
		next.addAll(byId.values());
		timeline.replaceTrackList(next);
	}

	@Override
	public void undo() {
		if (timeline == null || before == null) return;
		timeline.replaceTrackList(before);
		before = null;
	}
}