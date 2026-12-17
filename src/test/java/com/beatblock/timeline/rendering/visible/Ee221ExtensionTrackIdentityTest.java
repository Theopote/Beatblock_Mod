package com.beatblock.timeline.rendering.visible;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackRowBindings;
import com.beatblock.timeline.rendering.TrackDefinition;
import com.beatblock.timeline.rendering.TrackRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE-205～207: extension dynamic tracks (33+) identity and layout hit. */
class Ee221ExtensionTrackIdentityTest {

	@Test
	void thirtyFiveDynamicsHaveUniqueStableRowIds() {
		Timeline timeline = timelineWithDynamics(35);
		var model = buildModel(timeline);
		Set<String> rowIds = new HashSet<>();
		for (TimelineVisibleRow row : model.rowsInOrder()) {
			if (row.trackId() == null || !DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
				continue;
			}
			assertTrue(rowIds.add(row.rowId()), "duplicate row id " + row.rowId());
			assertTrue(row.rowId().startsWith("doc:"));
			assertEquals(TimelineVisibleRowIds.documentTrack(row.trackId()), row.rowId());
		}
		assertEquals(35, rowIds.size());
	}

	@Test
	void documentFrameBindsAllDynamicsNotOnlyFirst32() {
		Timeline timeline = timelineWithDynamics(40);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		String lastId = dynamic.get(39).getKey();
		assertNotNull(timeline.getTrack(lastId));
		state.setDocumentTrackFlagHandler((id, en, mu, so, lo) -> {
			Track track = timeline.getTrack(id);
			if (track != null) {
				track.setMuted(mu);
			}
		});
		state.toggleDocumentDynamicTrackMuted(lastId);
		state.beginDocumentFrame(timeline, dynamic);
		assertTrue(state.isDocumentDynamicTrackMuted(lastId));
	}

	@Test
	void muteTogglesAreIsolatedPerTrackId() {
		Timeline timeline = timelineWithDynamics(38);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		String idA = dynamic.get(33).getKey();
		String idB = dynamic.get(37).getKey();
		TimelineTrackListState state = new TimelineTrackListState();
		state.setDocumentTrackFlagHandler((id, en, mu, so, lo) -> {
			Track track = timeline.getTrack(id);
			if (track != null) {
				track.setMuted(mu);
			}
		});
		state.beginDocumentFrame(timeline, dynamic);
		state.toggleDocumentDynamicTrackMuted(idA);
		state.beginDocumentFrame(timeline, dynamic);
		assertTrue(state.isDocumentDynamicTrackMuted(idA));
		assertFalse(state.isDocumentDynamicTrackMuted(idB));
	}

	@Test
	void layoutHitReturnsExtensionRowWithoutLegacyIndex() {
		Timeline timeline = timelineWithDynamics(35);
		var model = buildModel(timeline);
		TimelineVisibleRow extension = model.rowsInOrder().stream()
			.filter(r -> r.trackId() != null && !r.hasLegacyRowIndex())
			.findFirst()
			.orElseThrow();
		int logical = model.rowsInOrder().indexOf(extension);
		int vis = model.layout().visibleIndexForLogical(logical);
		assertTrue(vis >= 0);
		float top = model.layout().topYForVisibleIndex(vis);
		TimelineVisibleRow hit = model.layout().rowAtContentY(top + 1f, model.rowsInOrder());
		assertEquals(extension.rowId(), hit.rowId());
		assertEquals(extension.trackId(), hit.trackId());
	}

	@Test
	void simulatedLayoutFindVisibleRowAtScreenY() {
		Timeline timeline = timelineWithDynamics(36);
		var model = buildModel(timeline);
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentTop = 100f;
		TimelineVisibleRow extension = model.rowsInOrder().stream()
			.filter(r -> !r.hasLegacyRowIndex() && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(r.trackId()))
			.findFirst()
			.orElseThrow();
		int logical = model.rowsInOrder().indexOf(extension);
		int vis = model.layout().visibleIndexForLogical(logical);
		float screenY = 100f + model.layout().topYForVisibleIndex(vis) + 1f;
		TimelineVisibleRow hit = layout.findVisibleRowAtScreenY(screenY);
		assertNotNull(hit);
		assertEquals(extension.trackId(), hit.trackId());
		assertEquals(-1, layout.findRowAtScreenY(screenY));
	}

	@Test
	void visibilityByRowIdDoesNotAffectOtherRows() {
		Timeline timeline = timelineWithDynamics(34);
		var model = buildModel(timeline);
		List<TimelineVisibleRow> extensions = model.rowsInOrder().stream()
			.filter(r -> !r.hasLegacyRowIndex() && r.trackId() != null)
			.toList();
		assertTrue(extensions.size() >= 2);
		TimelineTrackListState state = new TimelineTrackListState();
		state.toggleRowVisibleById(extensions.get(0).rowId(), -1);
		assertFalse(state.isRowVisibleById(extensions.get(0).rowId(), -1));
		assertTrue(state.isRowVisibleById(extensions.get(1).rowId(), -1));
	}

	@Test
	void renameSessionBindsTrackIdForExtensionRow() {
		Timeline timeline = timelineWithDynamics(33);
		var model = buildModel(timeline);
		TimelineVisibleRow ext = model.rowsInOrder().stream()
			.filter(r -> !r.hasLegacyRowIndex())
			.findFirst()
			.orElseThrow();
		TimelineTrackListState state = new TimelineTrackListState();
		state.startEditingVisibleRow(ext, "Rename Me");
		assertEquals(ext.trackId(), state.getEditingTrackId());
		assertEquals(ext.rowId(), state.getEditingRowId());
		assertNotEquals(Timeline.TRACK_ID_GLOBAL, state.getEditingTrackId());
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

	private static TimelineVisibleRowModel buildModel(Timeline timeline) {
		var audio = TrackRegistry.buildAudioSubTracks(timeline);
		var control = TrackRegistry.buildBlockAnimationControlTracks(timeline);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		var build = TrackRegistry.buildBuildLayerTracks(timeline);
		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		return TimelineVisibleRowBuilder.build(timeline, state, audio, control, dynamic, build);
	}
}