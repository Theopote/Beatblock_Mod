package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.command.track.SetTrackFlagsCommand;
import com.beatblock.timeline.command.track.SwapAdjacentDynamicTracksCommand;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowIds;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.3: track management commands + per-row UI visibility persistence helpers. */
class Ee23TrackManagementAndUiStateTest {

	@Test
	void visibleByRowIdCopyApplyRoundTrip() {
		TimelineTrackListState state = new TimelineTrackListState();
		String rowId = TimelineVisibleRowIds.documentTrack("animation_dyn_test");
		state.toggleRowVisibleById(rowId, -1);
		Map<String, Boolean> copy = state.copyVisibleByRowId();
		TimelineTrackListState other = new TimelineTrackListState();
		other.applyVisibleByRowId(copy);
		assertFalse(other.isRowVisibleById(rowId, -1));
	}

	@Test
	void applyVisibleByRowIdClearsPreviousProjectEntries() {
		TimelineTrackListState state = new TimelineTrackListState();
		String rowA = TimelineVisibleRowIds.documentTrack("animation_dyn_a");
		String rowB = TimelineVisibleRowIds.documentTrack("animation_dyn_b");
		Map<String, Boolean> projectA = Map.of(rowA, false);
		state.applyVisibleByRowId(projectA);
		assertFalse(state.isRowVisibleById(rowA, -1));

		Map<String, Boolean> projectB = Map.of(rowB, false);
		state.applyVisibleByRowId(projectB);
		assertTrue(state.isRowVisibleById(rowA, -1));
		assertFalse(state.isRowVisibleById(rowB, -1));
	}

	@Test
	void deleteTrackPrunesVisibleByRowIdOnDocumentFrame() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(0).getId();
		String rowId = TimelineVisibleRowIds.documentTrack(trackId);

		TimelineTrackListState state = new TimelineTrackListState();
		state.toggleRowVisibleById(rowId, -1);
		assertTrue(state.copyVisibleByRowId().containsKey(rowId));

		commands.execute(new DeleteTrackCommand(timeline, trackId));
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		assertFalse(state.copyVisibleByRowId().containsKey(rowId));
	}

	@Test
	void swapAdjacentDynamicTracksUndoRestoresOrder() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		assertEquals(2, ids.size());

		var swap = new SwapAdjacentDynamicTracksCommand(timeline, ids.get(1), true);
		assertTrue(commands.execute(swap));
		List<String> after = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		assertEquals(ids.get(1), after.get(0));
		assertEquals(ids.get(0), after.get(1));

		commands.undo();
		List<String> undone = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		assertEquals(ids, undone);
	}

	@Test
	void setTrackFlagsMuteDoesNotChangeRowVisibility() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(0).getId();
		String rowId = TimelineVisibleRowIds.documentTrack(trackId);
		Track track = timeline.getTrack(trackId);

		TimelineTrackListState state = new TimelineTrackListState();
		assertTrue(state.isRowVisibleById(rowId, -1));
		commands.execute(new SetTrackFlagsCommand(
			timeline,
			trackId,
			new SetTrackFlagsCommand.Flags(true, true, false, false)));
		assertTrue(track.isMuted());
		assertTrue(state.isRowVisibleById(rowId, -1));
	}

	@Test
	void thirtyFiveTracksIsolatedVisibilityEntries() {
		Timeline timeline = timelineWithDynamics(35);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		String id0 = dynamic.get(0).getKey();
		String id34 = dynamic.get(34).getKey();
		state.toggleRowVisibleById(TimelineVisibleRowIds.documentTrack(id34), -1);
		assertFalse(state.isRowVisibleById(TimelineVisibleRowIds.documentTrack(id34), -1));
		assertTrue(state.isRowVisibleById(TimelineVisibleRowIds.documentTrack(id0), -1));
	}

	@Test
	void canCreateUpToMaxTracks() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		for (int i = 0; i < DynamicAnimationTrackSupport.MAX_TRACKS; i++) {
			assertTrue(commands.execute(new CreateAnimationTrackCommand(timeline)), "create " + i);
		}
		assertFalse(DynamicAnimationTrackSupport.canCreateMore(timeline));
		assertEquals(DynamicAnimationTrackSupport.MAX_TRACKS, DynamicAnimationTrackSupport.listTracks(timeline).size());
	}

	private static Timeline timelineWithDynamics(int count) {
		Timeline timeline = Timeline.createDefault();
		for (int i = 0; i < count; i++) {
			timeline.addTrack(new Track(
				DynamicAnimationTrackSupport.nextTrackId(),
				"Anim " + i,
				TrackType.ANIMATION));
		}
		return timeline;
	}
}