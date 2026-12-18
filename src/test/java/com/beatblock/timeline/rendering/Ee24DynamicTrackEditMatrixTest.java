package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.interaction.TimelineContentHitTest;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowIds;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.4: dynamic tracks 1, 32, 33, 64 (1-based ordinal among dynamics) share hit-test + slot geometry.
 */
class Ee24DynamicTrackEditMatrixTest {

	@ParameterizedTest
	@ValueSource(ints = {1, 32, 33, 64})
	void dynamicOrdinalHasConsistentInteractionSlot(int oneBasedOrdinal) {
		Timeline timeline = timelineWithDynamics(oneBasedOrdinal);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		String trackId = dynamic.get(oneBasedOrdinal - 1).getKey();

		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		var model = buildModel(timeline, state, dynamic);
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentLeft = 120f;
		layout.contentTop = 40f;
		layout.contentWidth = 1000f;

		var slot = TimelineInteractiveTrackSlots.buildForLayout(timeline, layout).stream()
			.filter(s -> trackId.equals(s.trackId()))
			.findFirst()
			.orElseThrow();

		var geom = layout.contentGeometryForSlot(
			slot.rowIndex(), slot.visibleRowIndex(), slot.rowId(), state);
		assertTrue(geom.visible());
		assertTrue(geom.screenY() >= layout.contentTop);

		if (oneBasedOrdinal <= 32) {
			assertFalse(slot.usesVisibleRowGeometry());
			assertTrue(slot.rowIndex() >= 0);
		} else {
			assertTrue(slot.usesVisibleRowGeometry());
			assertEquals(-1, slot.rowIndex());
		}

		Track track = timeline.getTrack(trackId);
		assertNotNull(track);
		var clip = TimelineOperations.addClip(track, 0, 12);
		var event = TimelineOperations.addEvent(clip, 3.0, EventType.ANIMATION, null);

		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(40f);
		float mx = layout.contentLeft + viewState.timeToScreen(3.0);
		float my = geom.screenY() + geom.height() * 0.5f;

		var hit = TimelineContentHitTest.hitContentAtMouse(timeline, viewState, layout, state, mx, my);
		assertEquals(trackId, hit.getTrackId());
		assertEquals(event.getId(), hit.getEventId());

		state.toggleRowVisibleById(TimelineVisibleRowIds.documentTrack(trackId), slot.rowIndex());
		geom = layout.contentGeometryForSlot(
			slot.rowIndex(), slot.visibleRowIndex(), slot.rowId(), state);
		assertFalse(geom.visible());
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

	private static com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel buildModel(
		Timeline timeline,
		TimelineTrackListState state,
		List<TrackDefinition> dynamic
	) {
		return TimelineVisibleRowBuilder.build(
			timeline,
			state,
			TrackRegistry.buildAudioSubTracks(timeline),
			TrackRegistry.buildBlockAnimationControlTracks(timeline),
			dynamic,
			TrackRegistry.buildBuildLayerTracks(timeline));
	}
}