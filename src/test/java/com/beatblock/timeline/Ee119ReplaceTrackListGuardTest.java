package com.beatblock.timeline;

import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.ReorderTracksCommand;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE-119: {@link Timeline#replaceTrackList} cannot drop core tracks. */
class Ee119ReplaceTrackListGuardTest {

	@Test
	void replaceRejectsSubsetTrackList() {
		Timeline timeline = Timeline.createDefault();
		List<String> beforeIds = timeline.getTracks().stream().map(Track::getId).toList();
		List<Track> subset = new ArrayList<>();
		subset.add(timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK));
		assertFalse(timeline.replaceTrackList(subset));
		assertEquals(beforeIds, timeline.getTracks().stream().map(Track::getId).toList());
	}

	@Test
	void reorderStillAppliesViaCommand() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new CreateAnimationTrackCommand(timeline)));
		String dyn = DynamicAnimationTrackSupport.listTracks(timeline).get(0).getId();
		String block = Timeline.TRACK_ID_ANIMATION_BLOCK;
		assertTrue(commands.execute(new ReorderTracksCommand(timeline, List.of(dyn, block))));
		List<String> ids = timeline.getTracks().stream().map(Track::getId).toList();
		assertEquals(dyn, ids.get(0));
	}
}