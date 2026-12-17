package com.beatblock.timeline.rendering.visible;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.ReorderTracksCommand;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TimelineTrackRowBindings;
import com.beatblock.timeline.rendering.TrackRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE-204: visible-row layout hit tests and stable row ids (EE-201). */
class Ee22VisibleRowLayoutMigrationTest {

	@Test
	void gapBetweenRowsDoesNotHit() {
		var model = buildModel(Timeline.createDefault(), new TimelineTrackListState());
		var layout = model.layout();
		float gap = layout.rowGapPx();
		assertTrue(gap > 0f);
		float inGap = layout.topYForVisibleIndex(0) + layout.heightForVisibleIndex(0) + gap * 0.5f;
		assertNull(layout.rowAtContentY(inGap, model.rowsInOrder()));
	}

	@Test
	void emptyModelMissesHit() {
		var layout = TimelineVisibleRowLayout.empty(TimelineLayout.ROW_GAP);
		assertEquals(-1, layout.findVisibleRowAtY(0f));
		assertEquals(0f, layout.totalHeightPx());
	}

	@Test
	void veryLargeYMisses() {
		var model = buildModel(Timeline.createDefault(), new TimelineTrackListState());
		assertNull(model.layout().rowAtContentY(1_000_000f, model.rowsInOrder()));
	}

	@Test
	void buildLayerRowIdFollowsTrackNotSlot() {
		Timeline timeline = Timeline.createDefault();
		var layers = BuildLayerTrackSupport.listTracks(timeline);
		if (layers.isEmpty()) {
			return;
		}
		String trackId = layers.get(0).getId();
		var model = buildModel(timeline, new TimelineTrackListState());
		var row = model.findByTrackId(trackId);
		assertNotNull(row);
		assertEquals(TimelineVisibleRowIds.documentTrack(trackId), row.rowId());
	}

	@Test
	void reorderChangesLegacySlotButNotRowId() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		String idA = ids.get(0);
		String idB = ids.get(1);
		String rowIdA = TimelineVisibleRowIds.documentTrack(idA);

		commands.execute(new ReorderTracksCommand(timeline, List.of(idB, idA)));
		var model = buildModel(timeline, new TimelineTrackListState());
		assertEquals(rowIdA, model.findByTrackId(idA).rowId());
		assertNotEquals(model.findByTrackId(idA).legacyRowIndex(), model.findByTrackId(idB).legacyRowIndex());
	}

	@Test
	void collapseShrinksHitSpace() {
		Timeline timeline = Timeline.createDefault();
		TimelineTrackListState state = new TimelineTrackListState();
		var expanded = buildModel(timeline, state);
		float h0 = expanded.totalHeightPx();

		state.setGroupCollapsed(TimelineTrackMeta.ROW_ACTION_GROUP, true);
		var collapsed = buildModel(timeline, state);
		assertTrue(collapsed.totalHeightPx() < h0);
	}

	private static TimelineVisibleRowModel buildModel(Timeline timeline, TimelineTrackListState state) {
		var audio = TrackRegistry.buildAudioSubTracks(timeline);
		var control = TrackRegistry.buildBlockAnimationControlTracks(timeline);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		var build = TrackRegistry.buildBuildLayerTracks(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		return TimelineVisibleRowBuilder.build(timeline, state, audio, control, dynamic, build);
	}
}