package com.beatblock.timeline.rendering.visible;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.ReorderTracksCommand;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.timeline.rendering.TimelineTrackRowBindings;
import com.beatblock.timeline.rendering.TrackRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ee21DynamicVisibleRowModelTest {

	@Test
	void addingDynamicTracksIncreasesVisibleRowCount() {
		Timeline timeline = Timeline.createDefault();
		TimelineTrackListState state = new TimelineTrackListState();
		var empty = buildModel(timeline, state);
		int baseVisible = empty.visibleRowCount();

		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		var withOne = buildModel(timeline, state);
		assertTrue(withOne.visibleRowCount() > baseVisible);
		assertNotNull(withOne.findByTrackId(DynamicAnimationTrackSupport.listTracks(timeline).get(0).getId()));
	}

	@Test
	void reorderPreservesTrackIdRowBinding() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> dynIds = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		commands.execute(new ReorderTracksCommand(timeline, List.of(dynIds.get(1), dynIds.get(0))));

		TimelineVisibleRowModel model = buildModel(timeline, new TimelineTrackListState());
		assertEquals(TimelineVisibleRowIds.documentTrack(dynIds.get(1)), model.findByTrackId(dynIds.get(1)).rowId());
		assertEquals(TimelineVisibleRowIds.documentTrack(dynIds.get(0)), model.findByTrackId(dynIds.get(0)).rowId());
	}

	@Test
	void collapseActionGroupHidesChildrenAndShrinksHeight() {
		Timeline timeline = Timeline.createDefault();
		TimelineTrackListState state = new TimelineTrackListState();
		var expanded = buildModel(timeline, state);
		float expandedHeight = expanded.totalHeightPx();

		state.setGroupCollapsed(TimelineTrackMeta.ROW_ACTION_GROUP, true);
		var collapsed = buildModel(timeline, state);
		assertTrue(collapsed.visibleRowCount() < expanded.visibleRowCount());
		assertTrue(collapsed.totalHeightPx() < expandedHeight);
		var blockRow = collapsed.findByLegacyRowIndex(TimelineTrackMeta.ROW_ANIM_BLOCK);
		assertNotNull(blockRow);
		int blockLogical = collapsed.rowsInOrder().indexOf(blockRow);
		assertEquals(-1, collapsed.layout().visibleIndexForLogical(blockLogical));
	}

	@Test
	void audioRowHeightAffectsHitTestY() {
		Timeline timeline = Timeline.createDefault();
		timeline.setWaveform(new com.beatblock.timeline.WaveformData(new float[]{0.5f}, 1.0, 44100));
		TimelineTrackListState state = new TimelineTrackListState();
		state.setAudioRowHeight(40f);
		var model = buildModel(timeline, state);
		TimelineVisibleRow wave = model.rowsInOrder().stream()
			.filter(r -> "waveform".equals(r.trackId()))
			.findFirst()
			.orElseThrow();
		int logical = model.rowsInOrder().indexOf(wave);
		int visible = model.layout().visibleIndexForLogical(logical);
		assertTrue(visible >= 0);
		float top = model.layout().topYForVisibleIndex(visible);
		TimelineVisibleRow hit = model.layout().rowAtContentY(top + 1f, model.rowsInOrder());
		assertEquals(wave.rowId(), hit.rowId());
		assertTrue(hit.rowHeightPx() >= 40f - 0.01f);
	}

	@Test
	void coreDocumentAndBuildLayerRowsPresent() {
		Timeline timeline = Timeline.createDefault();
		TimelineTrackListState state = new TimelineTrackListState();
		var model = buildModel(timeline, state);
		assertNotNull(model.findByLegacyRowIndex(TimelineTrackMeta.ROW_ANIM_BLOCK));
		assertNotNull(model.findByLegacyRowIndex(TimelineTrackMeta.ROW_CAMERA));
		assertNotNull(model.findByLegacyRowIndex(TimelineTrackMeta.ROW_GLOBAL_EVENT));
	}

	@Test
	void modelSupportsMoreThanLegacyDynamicSlots() {
		Timeline timeline = Timeline.createDefault();
		for (int i = 0; i < 35; i++) {
			timeline.addTrack(new Track(
				DynamicAnimationTrackSupport.nextTrackId(),
				"Anim " + i,
				TrackType.ANIMATION));
		}
		var model = buildModel(timeline, new TimelineTrackListState());
		assertEquals(3, model.extensionDynamicRowCount());
		long dynamicRows = model.rowsInOrder().stream()
			.filter(r -> r.trackId() != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(r.trackId()))
			.count();
		assertEquals(35, dynamicRows);
	}

	@Test
	void renameBindingUsesStableTrackIdNotSlot() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		var create = new CreateAnimationTrackCommand(timeline);
		commands.execute(create);
		String trackId = create.getCreatedTrackId();
		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline));
		state.startEditing(TimelineTrackMeta.ROW_DYNAMIC_ANIM_START);
		assertEquals(trackId, state.getEditingTrackId());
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