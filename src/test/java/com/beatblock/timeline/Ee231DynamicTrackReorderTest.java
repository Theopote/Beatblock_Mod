package com.beatblock.timeline;

import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.SwapAdjacentDynamicTracksCommand;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackRowBindings;
import com.beatblock.timeline.rendering.TrackRegistry;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE-211: dynamic track move up/down follows dynamic-only adjacency in document order. */
class Ee231DynamicTrackReorderTest {

	@Test
	void firstDynamicCannotMoveUpPastCoreTrack() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		String only = DynamicAnimationTrackSupport.listTracks(timeline).get(0).getId();
		assertNull(DynamicAnimationTrackSupport.adjacentDynamicTrackId(timeline, only, true));
		assertFalse(DynamicAnimationTrackSupport.canSwapAdjacentDynamicTrack(timeline, only, true));
	}

	@Test
	void swapSecondWithFirstPreservesNonDynamicOrder() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		List<String> beforeNonDyn = nonDynamicIds(timeline);

		assertTrue(commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, ids.get(1), true)));
		List<String> afterIds = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		assertEquals(List.of(ids.get(1), ids.get(0)), afterIds);
		assertEquals(beforeNonDyn, nonDynamicIds(timeline));

		commands.undo();
		assertEquals(ids, DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList());
	}

	@Test
	void swapAcrossInterleavedCoreTrackInDocumentList() {
		Timeline timeline = Timeline.createDefault();
		Track dynA = new Track(DynamicAnimationTrackSupport.nextTrackId(), "A", TrackType.ANIMATION);
		Track dynB = new Track(DynamicAnimationTrackSupport.nextTrackId(), "B", TrackType.ANIMATION);
		DynamicAnimationTrackSupport.insertTrack(timeline, dynA);
		DynamicAnimationTrackSupport.insertTrack(timeline, dynB);

		List<Track> tracks = new ArrayList<>(timeline.getTracks());
		Track block = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		tracks.remove(block);
		int iA = indexOf(tracks, dynA.getId());
		tracks.add(iA + 1, block);
		assertTrue(timeline.replaceTrackList(tracks));
		assertFalse(DynamicAnimationTrackSupport.isDynamicAnimationTrack(tracks.get(iA + 1)));

		assertTrue(DynamicAnimationTrackSupport.canSwapAdjacentDynamicTrack(timeline, dynB.getId(), true));
		assertEquals(dynA.getId(), DynamicAnimationTrackSupport.adjacentDynamicTrackId(timeline, dynB.getId(), true));

		assertTrue(DynamicAnimationTrackSupport.swapAdjacentDynamicTracks(timeline, dynB.getId(), true));
		List<String> order = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		assertEquals(List.of(dynB.getId(), dynA.getId()), order);
	}

	private static List<String> nonDynamicIds(Timeline timeline) {
		List<String> out = new ArrayList<>();
		for (Track t : timeline.getTracks()) {
			if (!DynamicAnimationTrackSupport.isDynamicAnimationTrack(t)) {
				out.add(t.getId());
			}
		}
		return out;
	}

	@Test
	void undoThenRedoRestoresSwappedOrder() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();

		assertTrue(commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, ids.get(1), true)));
		commands.undo();
		assertEquals(ids, DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList());
		commands.redo();
		assertEquals(List.of(ids.get(1), ids.get(0)),
			DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList());
	}

	@Test
	void consecutiveSwapsMatchDocumentAndVisibleRowOrder() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();

		assertTrue(commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, ids.get(2), true)));
		assertTrue(commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, ids.get(2), true)));

		List<String> docOrder = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		assertEquals(List.of(ids.get(2), ids.get(0), ids.get(1)), docOrder);

		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		var model = TimelineVisibleRowBuilder.build(
			timeline,
			state,
			TrackRegistry.buildAudioSubTracks(timeline),
			TrackRegistry.buildBlockAnimationControlTracks(timeline),
			dynamic,
			TrackRegistry.buildBuildLayerTracks(timeline));
		var rowTrackIds = model.rowsInOrder().stream()
			.map(r -> r.trackId())
			.filter(id -> id != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(id))
			.toList();
		assertEquals(docOrder, rowTrackIds);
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