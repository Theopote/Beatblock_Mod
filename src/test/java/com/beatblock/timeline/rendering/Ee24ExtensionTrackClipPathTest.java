package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.interaction.TimelineContentHitTest;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4: extension dynamic tracks participate in clip/interaction geometry. */
class Ee24ExtensionTrackClipPathTest {

	@Test
	void buildForLayoutIncludesExtensionDynamicTracks() {
		Timeline timeline = timelineWithDynamics(35);
		TimelineTrackListState state = new TimelineTrackListState();
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		var model = buildModel(timeline, state, dynamic);
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentTop = 50f;

		List<TimelineInteractiveTrackSlots.InteractiveTrackSlot> slots =
			TimelineInteractiveTrackSlots.buildForLayout(timeline, layout);
		String extId = dynamic.get(34).getKey();
		boolean found = slots.stream().anyMatch(s -> extId.equals(s.trackId()) && s.usesVisibleRowGeometry());
		assertTrue(found, "extension track missing from interactive slots");
	}

	@Test
	void contentGeometryForExtensionSlotUsesVisibleRowScreenY() {
		Timeline timeline = timelineWithDynamics(33);
		TimelineTrackListState state = new TimelineTrackListState();
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		var model = buildModel(timeline, state, dynamic);
		TimelineVisibleRow extension = model.rowsInOrder().stream()
			.filter(r -> !r.hasLegacyRowIndex() && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(r.trackId()))
			.findFirst()
			.orElseThrow();
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentTop = 100f;

		int vis = model.layout().visibleIndexForLogical(model.rowsInOrder().indexOf(extension));
		var slot = new TimelineInteractiveTrackSlots.InteractiveTrackSlot(
			extension.trackId(), -1, vis, extension.rowId());
		var geom = layout.contentGeometryForSlot(slot.rowIndex(), slot.visibleRowIndex(), slot.rowId(), state);
		assertTrue(geom.visible());
		assertTrue(geom.screenY() >= layout.contentTop);
		assertEquals(layout.getVisibleRowScreenY(vis), geom.screenY(), 0.01f);
	}

	@Test
	void hiddenExtensionRowSkipsContentHitTest() {
		Timeline timeline = timelineWithDynamics(33);
		TimelineTrackListState state = new TimelineTrackListState();
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		var model = buildModel(timeline, state, dynamic);
		TimelineVisibleRow extension = model.rowsInOrder().stream()
			.filter(r -> !r.hasLegacyRowIndex())
			.findFirst()
			.orElseThrow();
		state.toggleRowVisibleById(extension.rowId(), -1);

		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentLeft = 200f;
		layout.contentTop = 80f;
		layout.contentWidth = 800f;

		int vis = model.layout().visibleIndexForLogical(model.rowsInOrder().indexOf(extension));
		float rowScreenY = layout.getVisibleRowScreenY(vis);
		float rowH = layout.getVisibleRowHeight(vis);
		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(40f);

		var geom = layout.contentGeometryForSlot(-1, vis, extension.rowId(), state);
		assertFalse(geom.visible());

		float mx = layout.contentLeft + 100f;
		float my = rowScreenY + rowH * 0.5f;
		HitResult hit = TimelineContentHitTest.hitContentAtMouse(timeline, viewState, layout, state, mx, my);
		assertTrue(hit.isEmpty() || !extension.trackId().equals(hit.getTrackId()));
	}

	@Test
	void extensionTrackAnimationEventIsHittable() {
		Timeline timeline = timelineWithDynamics(33);
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		String trackId = dynamic.get(32).getKey();
		Track track = timeline.getTrack(trackId);
		var clip = TimelineOperations.addClip(track, 0, 10);
		var event = TimelineOperations.addEvent(clip, 2.0, EventType.ANIMATION, null);

		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		var model = buildModel(timeline, state, dynamic);
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentLeft = 100f;
		layout.contentTop = 50f;
		layout.contentWidth = 1200f;

		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(50f);

		int vis = -1;
		for (int v = 0; v < model.visibleRowCount(); v++) {
			int logical = model.layout().logicalIndexForVisible(v);
			if (trackId.equals(model.rowsInOrder().get(logical).trackId())) {
				vis = v;
				break;
			}
		}
		assertTrue(vis >= 0);
		float rowScreenY = layout.getVisibleRowScreenY(vis);
		float rowH = layout.getVisibleRowHeight(vis);
		float mx = layout.contentLeft + viewState.timeToScreen(2.0);
		float my = rowScreenY + rowH * 0.5f;

		HitResult hit = TimelineContentHitTest.hitContentAtMouse(timeline, viewState, layout, state, mx, my);
		assertEquals(trackId, hit.getTrackId());
		assertEquals(event.getId(), hit.getEventId());
	}

	@Test
	void thirtyFourDynamicsYieldAtLeastTwoExtensionSlots() {
		Timeline timeline = timelineWithDynamics(34);
		var slots = TimelineInteractiveTrackSlots.buildForLayout(timeline, layoutFor(timeline));
		long extensionSlots = slots.stream()
			.filter(TimelineInteractiveTrackSlots.InteractiveTrackSlot::usesVisibleRowGeometry)
			.count();
		assertTrue(extensionSlots >= 2, "tracks beyond legacy slot 31 should be extension slots");
	}

	private static TimelineLayout layoutFor(Timeline timeline) {
		TimelineTrackListState state = new TimelineTrackListState();
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(buildModel(timeline, state, dynamic));
		layout.contentTop = 0f;
		return layout;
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

	private static TimelineVisibleRowModel buildModel(
		Timeline timeline,
		TimelineTrackListState state,
		List<com.beatblock.timeline.rendering.TrackDefinition> dynamic
	) {
		var audio = TrackRegistry.buildAudioSubTracks(timeline);
		var control = TrackRegistry.buildBlockAnimationControlTracks(timeline);
		var build = TrackRegistry.buildBuildLayerTracks(timeline);
		return TimelineVisibleRowBuilder.build(timeline, state, audio, control, dynamic, build);
	}
}