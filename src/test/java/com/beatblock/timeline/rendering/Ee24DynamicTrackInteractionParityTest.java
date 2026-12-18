package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.command.track.SwapAdjacentDynamicTracksCommand;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionBox;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.interaction.TimelineBoxSelectHandler;
import com.beatblock.timeline.interaction.TimelineEventDragHandler;
import com.beatblock.timeline.interaction.TimelineInteractionDeleteSupport;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.interaction.MusicalAnimationBarTrimHandler;
import com.beatblock.timeline.command.track.DeleteTrackCommand;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4 / EE-213: interaction parity on legacy vs extension dynamic ordinals. */
class Ee24DynamicTrackInteractionParityTest {

	@ParameterizedTest
	@ValueSource(ints = {1, 32, 33, 64})
	void eventDragBeginsFromHitOnDynamicOrdinal(int oneBased) {
		Timeline timeline = timelineWithDynamics(oneBased);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(oneBased - 1).getId();
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 10);
		var event = TimelineOperations.addEvent(clip, 2.0, EventType.ANIMATION, Map.of());
		HitResult hit = HitResult.event(trackId, clip.getId(), event.getId(), 2.0);

		InteractionState interaction = new InteractionState();
		var session = TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, new SelectionState(), new TimelineTrackListState(),
			100f, 50f, false, false);

		assertNotNull(session);
		assertEquals(InteractionMode.DRAG_EVENT, interaction.getMode());
	}

	@Test
	void lockedDocumentDynamicAllowsSelectButBlocksDrag() {
		Timeline timeline = timelineWithDynamics(33);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(32).getId();
		timeline.getTrack(trackId).setLocked(true);
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 10);
		var event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of());
		HitResult hit = HitResult.event(trackId, clip.getId(), event.getId(), 1.0);

		InteractionState interaction = new InteractionState();
		SelectionState selection = new SelectionState();
		assertNull(TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, selection, new TimelineTrackListState(), 0f, 0f, false, false));
		assertTrue(selection.isEventSelected(event.getId()));
	}

	@ParameterizedTest
	@ValueSource(ints = {33, 64})
	void boxSelectFindsExtensionTrackEvent(int count) {
		Timeline timeline = timelineWithDynamics(count);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(count - 1).getId();
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 20);
		var event = TimelineOperations.addEvent(clip, 4.0, EventType.ANIMATION, Map.of());

		var layout = layoutFor(timeline);
		var slot = TimelineInteractiveTrackSlots.buildForLayout(timeline, layout).stream()
			.filter(s -> trackId.equals(s.trackId()))
			.findFirst()
			.orElseThrow();
		var geom = TimelineInteractiveTrackSlots.slotContentGeometry(layout, new TimelineTrackListState(), slot);

		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(50f);
		float eventX = layout.contentLeft + viewState.timeToScreen(4.0);
		float midY = geom.screenY() + geom.height() * 0.5f;

		SelectionBox box = new SelectionBox();
		box.setStart(eventX - 5, midY - 5);
		box.setEnd(eventX + 5, midY + 5);
		box.setActive(true);
		SelectionState selection = new SelectionState();

		TimelineBoxSelectHandler.applySelection(timeline, layout, viewState, new TimelineTrackListState(), box, selection);
		assertTrue(selection.isEventSelected(event.getId()));
	}

	@Test
	void deleteTargetTrackMakesSwapNoOpWithoutHistoryPollution() {
		Timeline timeline = Timeline.createDefault();
		CommandManager commands = new CommandManager();
		commands.execute(new CreateAnimationTrackCommand(timeline));
		commands.execute(new CreateAnimationTrackCommand(timeline));
		List<String> ids = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();

		commands.execute(new DeleteTrackCommand(timeline, ids.get(0)));
		assertFalse(commands.execute(new SwapAdjacentDynamicTracksCommand(timeline, ids.get(1), true)));
		assertEquals(1, DynamicAnimationTrackSupport.listTracks(timeline).size());
	}

	@ParameterizedTest
	@ValueSource(ints = {32, 33, 64})
	void eventDragCommitAndUndoOnDynamicOrdinal(int oneBased) {
		Timeline timeline = timelineWithDynamics(oneBased);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(oneBased - 1).getId();
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 20);
		TimelineEvent event = TimelineOperations.addEvent(clip, 3.0, EventType.ANIMATION, Map.of());
		HitResult hit = HitResult.event(trackId, clip.getId(), event.getId(), 3.0);

		InteractionState interaction = new InteractionState();
		var session = TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, new SelectionState(), new TimelineTrackListState(),
			100f, 50f, false, false);
		assertNotNull(session);

		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(100f);
		var layout = new TimelineLayout();
		layout.contentLeft = 0f;
		var toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + viewState.timeToScreen(6.0);
		TimelineEventDragHandler.applyDuringDrag(
			timeline, session, interaction, new TimelineTrackListState(), viewState, layout, toolbar, mx);
		assertEquals(6.0, event.getTimeSeconds(), 1e-9);

		TimelineEditor editor = new TimelineEditor(timeline);
		TimelineEventDragHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, new SelectionState(),
			new TimelineTrackListState(), 120f, 80f);
		assertEquals(6.0, event.getTimeSeconds(), 1e-9);
		assertTrue(editor.getCommandManager().canUndo());
		editor.getCommandManager().undo();
		assertEquals(3.0, event.getTimeSeconds(), 1e-9);
	}

	@ParameterizedTest
	@ValueSource(ints = {8, 33, 64})
	void oscSaveLoadPreservesDynamicTrackDocumentOrder(int trackCount, @TempDir Path tempDir) throws Exception {
		Timeline timeline = timelineWithDynamics(trackCount);
		List<String> original = DynamicAnimationTrackSupport.listTracks(timeline).stream().map(Track::getId).toList();
		List<String> reversed = new ArrayList<>(original);
		java.util.Collections.reverse(reversed);
		DynamicAnimationTrackSupport.applyPersistedDocumentOrder(timeline, reversed);

		Path osc = tempDir.resolve("order-" + trackCount + ".osc");
		OscProjectStore.save(osc, timeline);
		Timeline loaded = Timeline.createDefault();
		OscProjectStore.load(osc, null, loaded);

		List<String> loadedIds = DynamicAnimationTrackSupport.listTracks(loaded).stream().map(Track::getId).toList();
		assertEquals(reversed, loadedIds);
	}

	@ParameterizedTest
	@ValueSource(ints = {32, 33, 64})
	void eventDragCommitSupportsRedoOnLegacyExtensionBoundary(int oneBased) {
		Timeline timeline = timelineWithDynamics(oneBased);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(oneBased - 1).getId();
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 20);
		TimelineEvent event = TimelineOperations.addEvent(clip, 2.0, EventType.ANIMATION, Map.of());
		HitResult hit = HitResult.event(trackId, clip.getId(), event.getId(), 2.0);

		InteractionState interaction = new InteractionState();
		var session = TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, new SelectionState(), new TimelineTrackListState(),
			50f, 40f, false, false);
		assertNotNull(session);

		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(100f);
		var layout = new TimelineLayout();
		layout.contentLeft = 0f;
		var toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + viewState.timeToScreen(5.0);
		TimelineEventDragHandler.applyDuringDrag(
			timeline, session, interaction, new TimelineTrackListState(), viewState, layout, toolbar, mx);

		TimelineEditor editor = new TimelineEditor(timeline);
		TimelineEventDragHandler.finishOnMouseRelease(
			timeline, editor, session, interaction, new SelectionState(),
			new TimelineTrackListState(), 70f, 55f);
		assertTrue(editor.getCommandManager().canUndo());
		editor.getCommandManager().undo();
		assertEquals(2.0, event.getTimeSeconds(), 1e-9);
		assertTrue(editor.getCommandManager().canRedo());
		editor.getCommandManager().redo();
		assertEquals(5.0, event.getTimeSeconds(), 1e-9);
	}

	@Test
	void lockedDynamicTrackBlocksTrimAndDeleteSelection() {
		Timeline timeline = timelineWithDynamics(33);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(32).getId();
		timeline.getTrack(trackId).setLocked(true);
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 12);
		Map<String, Object> params = new java.util.HashMap<>();
		params.put("durationSeconds", 1.5);
		params.put("pulseGapSeconds", 0.4);
		var event = TimelineOperations.addEvent(clip, 2.0, EventType.ANIMATION, params);
		HitResult hit = HitResult.animationTrimRight(trackId, clip.getId(), event.getId(), 3.0);

		InteractionState interaction = new InteractionState();
		assertNull(MusicalAnimationBarTrimHandler.tryBeginFromHit(
			timeline, hit, interaction, new TimelineTrackListState(), 200f, 10f));

		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		assertFalse(TimelineInteractionDeleteSupport.hasDeletableSelection(
			timeline, selection, new TimelineTrackListState()));
		TimelineInteractionDeleteSupport.deleteSelectedEntries(timeline, selection, new TimelineTrackListState());
		assertNotNull(clip.getEvent(event.getId()));
	}

	@Test
	void hiddenDynamicRowExcludesEventFromBoxSelect() {
		Timeline timeline = timelineWithDynamics(33);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(32).getId();
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 20);
		var event = TimelineOperations.addEvent(clip, 4.0, EventType.ANIMATION, Map.of());

		TimelineTrackListState trackList = new TimelineTrackListState();
		var layout = layoutFor(timeline, trackList);
		var slot = TimelineInteractiveTrackSlots.buildForLayout(timeline, layout).stream()
			.filter(s -> trackId.equals(s.trackId()))
			.findFirst()
			.orElseThrow();
		trackList.applyVisibleByRowId(Map.of(slot.rowId(), false));

		layout = layoutFor(timeline, trackList);
		var geom = TimelineInteractiveTrackSlots.slotContentGeometry(layout, trackList, slot);

		TimelineViewState viewState = new TimelineViewState();
		viewState.setZoom(50f);
		float eventX = layout.contentLeft + viewState.timeToScreen(4.0);
		float midY = geom.screenY() + geom.height() * 0.5f;

		SelectionBox box = new SelectionBox();
		box.setStart(eventX - 5, midY - 5);
		box.setEnd(eventX + 5, midY + 5);
		box.setActive(true);
		SelectionState selection = new SelectionState();
		TimelineBoxSelectHandler.applySelection(timeline, layout, viewState, trackList, box, selection);
		assertFalse(selection.isEventSelected(event.getId()));
	}

	@Test
	void lockedDynamicTrackBlocksDeleteSelection() {
		Timeline timeline = timelineWithDynamics(33);
		String trackId = DynamicAnimationTrackSupport.listTracks(timeline).get(32).getId();
		timeline.getTrack(trackId).setLocked(true);
		var clip = TimelineOperations.addClip(timeline.getTrack(trackId), 0, 10);
		var event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of());

		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		assertFalse(TimelineInteractionDeleteSupport.hasDeletableSelection(
			timeline, selection, new TimelineTrackListState()));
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

	private static TimelineLayout layoutFor(Timeline timeline) {
		return layoutFor(timeline, new TimelineTrackListState());
	}

	private static TimelineLayout layoutFor(Timeline timeline, TimelineTrackListState state) {
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		var model = TimelineVisibleRowBuilder.build(
			timeline,
			state,
			TrackRegistry.buildAudioSubTracks(timeline),
			TrackRegistry.buildBlockAnimationControlTracks(timeline),
			dynamic,
			TrackRegistry.buildBuildLayerTracks(timeline));
		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentLeft = 80f;
		layout.contentTop = 20f;
		layout.contentWidth = 900f;
		return layout;
	}
}