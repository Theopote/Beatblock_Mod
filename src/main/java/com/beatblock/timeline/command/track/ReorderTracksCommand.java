package com.beatblock.timeline.command.track;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.command.Command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ReorderTracksCommand implements Command, AppliedCommand {

	private final Timeline timeline;
	private final List<String> newOrder;
	private List<Track> before;
	private boolean reordered;
	private boolean lastExecuteApplied;

	public ReorderTracksCommand(Timeline timeline, List<String> newOrder) {
		this.timeline = timeline;
		this.newOrder = List.copyOf(newOrder);
	}

	@Override
	public void execute() {
		lastExecuteApplied = false;
		if (timeline == null || newOrder.isEmpty()) {
			return;
		}
		List<Track> current = timeline.getTracks();
		if (!isValidReorderRequest(current, newOrder)) {
			return;
		}
		if (before == null) {
			before = new ArrayList<>(current);
		}
		Map<String, Track> byId = new HashMap<>();
		for (Track t : current) {
			byId.put(t.getId(), t);
		}
		Set<String> moved = new HashSet<>();
		List<Track> next = new ArrayList<>(current.size());
		for (String id : newOrder) {
			Track t = byId.get(id);
			next.add(t);
			moved.add(id);
		}
		for (Track t : current) {
			if (!moved.contains(t.getId())) {
				next.add(t);
			}
		}
		if (tracksEqualOrder(current, next)) {
			return;
		}
		if (!timeline.replaceTrackList(next)) {
			return;
		}
		reordered = true;
		lastExecuteApplied = true;
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public void undo() {
		if (timeline == null || before == null || !reordered) {
			return;
		}
		if (!timeline.replaceTrackList(before)) {
			return;
		}
		reordered = false;
		lastExecuteApplied = false;
		timeline.markAnimationEventsDirty();
		timeline.bumpDocumentGeneration();
	}

	@Override
	public boolean wasApplied() {
		return lastExecuteApplied;
	}

	/** EE-115: rejects blank, duplicate, and unknown track ids in the requested prefix order. */
	static boolean isValidReorderRequest(List<Track> tracks, List<String> order) {
		if (tracks == null || order == null || order.isEmpty()) {
			return false;
		}
		Set<String> known = new HashSet<>();
		for (Track track : tracks) {
			if (track != null && track.getId() != null) {
				known.add(track.getId());
			}
		}
		Set<String> seen = new HashSet<>();
		for (String id : order) {
			if (id == null || id.isBlank()) {
				return false;
			}
			if (!seen.add(id)) {
				return false;
			}
			if (!known.contains(id)) {
				return false;
			}
		}
		return true;
	}

	private static boolean tracksEqualOrder(List<Track> left, List<Track> right) {
		if (left.size() != right.size()) {
			return false;
		}
		for (int i = 0; i < left.size(); i++) {
			if (!left.get(i).getId().equals(right.get(i).getId())) {
				return false;
			}
		}
		return true;
	}
}