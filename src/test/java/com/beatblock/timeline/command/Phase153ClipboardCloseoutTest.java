package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.editing.AudioClipEditConstraints;
import com.beatblock.timeline.editing.TimelineEventEditActions;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.generation.TimelineGenerationMetadataSupport;
import com.beatblock.timeline.interaction.DragController;
import com.beatblock.timeline.interaction.EventMoveSnapshot;
import com.beatblock.timeline.interaction.TimelineEventDragHandler;
import com.beatblock.timeline.interaction.TimelineEventDragSession;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.ui.presenter.EventPropertiesPresenter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1.5.3 named regression tests (BB-173–180 + Event multi-select). */
class Phase153ClipboardCloseoutTest {

	@Test
	void pasteExtendsTimelineDuration() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		Clip src = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 5.0);
		SelectionState selection = new SelectionState();
		selection.selectClip(src.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 20.0, null, null, null));
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(paste));
		assertEquals(25.0, timeline.getDurationSeconds(), 1e-9);
	}

	@Test
	void undoPasteRestoresOriginalDuration() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		Clip src = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 5.0);
		SelectionState selection = new SelectionState();
		selection.selectClip(src.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 20.0, null, null, null))));
		assertEquals(25.0, timeline.getDurationSeconds(), 1e-9);

		manager.undo();
		assertEquals(20.0, timeline.getDurationSeconds(), 1e-9);
		manager.redo();
		assertEquals(25.0, timeline.getDurationSeconds(), 1e-9);
	}

	@Test
	void audioDragCannotCreateOverlap() {
		Timeline timeline = Timeline.createDefault();
		Clip a = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 4.0);
		Clip b = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 5.0, 9.0);
		assertFalse(AudioClipEditConstraints.wouldOverlap(
			timeline.getTrack(Timeline.TRACK_ID_AUDIO), b.getId(), 5.0, 9.0));

		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		TimelineViewState view = new TimelineViewState();
		InteractionState interaction = new InteractionState();

		double result = DragController.dragClip(
			timeline,
			Timeline.TRACK_ID_AUDIO,
			b.getId(),
			2.0,
			5.0,
			5.0,
			4.0,
			toolbar,
			view,
			interaction);

		assertEquals(5.0, result, 1e-9);
		assertEquals(5.0, b.getStartTimeSeconds(), 1e-9);
		assertEquals(9.0, b.getEndTimeSeconds(), 1e-9);
		assertEquals(0.0, a.getStartTimeSeconds(), 1e-9);
	}

	@Test
	void audioPropertiesCannotCreateOverlap() {
		Timeline timeline = Timeline.createDefault();
		TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 4.0);
		Clip b = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 5.0, 9.0);
		assertFalse(AudioClipEditConstraints.isProposedBoundsLegal(
			timeline.getTrack(Timeline.TRACK_ID_AUDIO), b.getId(), 2.0, 6.0));
		assertTrue(AudioClipEditConstraints.isProposedBoundsLegal(
			timeline.getTrack(Timeline.TRACK_ID_AUDIO), b.getId(), 5.0, 9.0));
		assertTrue(AudioClipEditConstraints.isProposedBoundsLegal(
			timeline.getTrack(Timeline.TRACK_ID_AUDIO), b.getId(), 4.0, 8.0),
			"half-open touch at 4.0 is legal");
	}

	@Test
	void audioMoveReprojectsOwnedFeatures() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 1.0, 4.0);
		timeline.addFeatureEvent("energy", "Energy", new FeatureEvent(2.0, 0.8f));
		timeline.addFeatureEvent("energy", "Energy", new FeatureEvent(5.0, 0.4f));

		var state = new InteractionState();
		var view = new TimelineViewState();
		view.setZoom(100f);
		var layout = new com.beatblock.timeline.rendering.TimelineLayout();
		layout.contentLeft = 0f;
		var session = com.beatblock.timeline.interaction.TimelineClipDragSession.beginAudioClipDrag(
			timeline, Timeline.TRACK_ID_AUDIO, audio.getId(), audio, state, view, layout, 150f, 100f);
		assertFalse(session.featureEventSnapshot().isEmpty());

		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + view.timeToScreen(3.0);
		com.beatblock.timeline.interaction.TimelineClipDragCoordinator.applyDuringDrag(
			timeline, session, state, view, layout, toolbar, new TimelineTrackListState(), mx, null);

		double moved = -1;
		double outside = -1;
		for (FeatureEvent fe : timeline.getFeatureTracks().get("energy").getEvents()) {
			if (Math.abs(fe.getEnergy() - 0.8f) < 1e-5) moved = fe.getTimeSeconds();
			if (Math.abs(fe.getEnergy() - 0.4f) < 1e-5) outside = fe.getTimeSeconds();
		}
		assertEquals(3.5, moved, 1e-6, "in-window feature follows audio clip (delta +1.5)");
		assertEquals(5.0, outside, 1e-6, "outside feature stays put");
	}

	@Test
	void audioDuplicateReusesAssetAndProjectsFeatures() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		timeline.setMetadata("clipAudioAssetId_" + audio.getId(), "asset-shared");
		timeline.setMetadata("clipAudioPath_" + audio.getId(), "C:/shared.wav");
		timeline.addFeatureEvent("energy", "Energy", new FeatureEvent(1.0, 0.9f));

		SelectionState selection = new SelectionState();
		selection.selectClip(audio.getId());
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(new DuplicateTimelineEventsCommand(timeline, selection, null)));

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		assertEquals(2, audioTrack.getClips().size());
		Clip duplicated = audioTrack.getClips().stream()
			.filter(c -> !c.getId().equals(audio.getId()))
			.findFirst()
			.orElseThrow();
		assertEquals("asset-shared", timeline.getMetadata("clipAudioAssetId_" + duplicated.getId()));
		assertEquals("C:/shared.wav", timeline.getMetadata("clipAudioPath_" + duplicated.getId()));

		// Remove the duplicate so the original can move without audio overlap, then verify
		// owned features still reproject with the source clip.
		audioTrack.removeClip(duplicated.getId());
		var state = new InteractionState();
		var view = new TimelineViewState();
		view.setZoom(100f);
		var layout = new com.beatblock.timeline.rendering.TimelineLayout();
		layout.contentLeft = 0f;
		float pressX = layout.contentLeft + view.timeToScreen(0.0);
		var session = com.beatblock.timeline.interaction.TimelineClipDragSession.beginAudioClipDrag(
			timeline, Timeline.TRACK_ID_AUDIO, audio.getId(), audio, state, view, layout, pressX, 100f);
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + view.timeToScreen(1.0);
		com.beatblock.timeline.interaction.TimelineClipDragCoordinator.applyDuringDrag(
			timeline, session, state, view, layout, toolbar, new TimelineTrackListState(), mx, null);
		assertEquals(2.0, timeline.getFeatureTracks().get("energy").getEvents().getFirst().getTimeSeconds(), 1e-6);
	}

	@Test
	void mixedPasteFailureLeavesDocumentUnchanged() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		Clip anim = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 5.0);
		var event = TimelineOperations.addEvent(anim, 1.0, EventType.ANIMATION, Map.of());

		SelectionState selection = new SelectionState();
		selection.selectClip(audio.getId());
		selection.selectEvent(event.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		TimelineTrackListState tracks = new TimelineTrackListState();
		int row = com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_AUDIO);
		tracks.setLocked(row, true);

		int audioClipsBefore = timeline.getTrack(Timeline.TRACK_ID_AUDIO).getClips().size();
		int animEventsBefore = anim.getEvents().size();
		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 4.0, null, null, tracks));
		CommandManager manager = new CommandManager();
		assertFalse(manager.execute(paste));
		assertEquals(audioClipsBefore, timeline.getTrack(Timeline.TRACK_ID_AUDIO).getClips().size());
		assertEquals(animEventsBefore, anim.getEvents().size());
		assertEquals(10.0, timeline.getDurationSeconds(), 1e-9);
	}

	@Test
	void deletedSourceTrackCannotPasteToIncompatibleTrack() {
		Timeline timeline = Timeline.createDefault();
		List<TimelineInteractionClipboard.ClipboardEvent> events = List.of();
		List<TimelineInteractionClipboard.ClipboardClip> clips = List.of(
			new TimelineInteractionClipboard.ClipboardClip(
				"missing-camera-track",
				TrackType.CAMERA,
				0.0,
				2.0,
				List.of(),
				Map.of()
			)
		);

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, new SelectionState(), events, clips, 1.0,
				Timeline.TRACK_ID_ANIMATION_AUTO, null, null));
		assertFalse(new CommandManager().execute(paste));
		assertTrue(timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO).getClips().isEmpty()
			|| timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO).getClips().stream()
				.noneMatch(c -> Math.abs(c.getStartTimeSeconds() - 1.0) < 1e-9
					&& Math.abs(c.getEndTimeSeconds() - 3.0) < 1e-9));
	}

	@Test
	void cutBoundBuildEventCannotLoseBinding() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 4.0);
		var event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of(
			"layerBound", "true",
			"layerId", "layer-1"
		));
		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		assertTrue(TimelineInteractionClipboard.selectionHasUnsafeBoundBuildForCut(
			timeline, selection, null));

		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		CutTimelineEventsCommand cut = new CutTimelineEventsCommand(
			timeline, selection, new TimelineTrackListState(), events, clips);
		cut.execute();
		assertFalse(cut.wasApplied());
		assertNotNull(clip.getEvent(event.getId()));
	}

	@Test
	void redoWithMissingTargetDoesNotReportSuccess() {
		Timeline timeline = Timeline.createDefault();
		Clip camera = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 2.0);
		SelectionState selection = new SelectionState();
		selection.selectClip(camera.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		TimelineTrackListState trackList = new TimelineTrackListState();
		PasteTimelineEventsCommand cmd = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, new SelectionState(), events, clips, 3.0, null, null, trackList));
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(cmd));
		manager.undo();

		int row = com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_CAMERA);
		trackList.setLocked(row, true);
		manager.redo();
		assertFalse(cmd.wasApplied());
		assertEquals(0, manager.undoCount());
		assertEquals(1, manager.redoCount());
	}

	@Test
	void multiEventMovePreservesRelativeTiming() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		TimelineEvent first = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of());
		TimelineEvent second = TimelineOperations.addEvent(clip, 3.0, EventType.ANIMATION, Map.of());

		SelectionState selection = new SelectionState();
		selection.selectEvent(first.getId());
		selection.selectEvent(second.getId());
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), first.getId(), 1.0);
		InteractionState interaction = new InteractionState();
		TimelineEventDragSession session = TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, selection, null, 100f, 50f, false, false);
		assertNotNull(session);

		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		var layout = new com.beatblock.timeline.rendering.TimelineLayout();
		layout.contentLeft = 0f;
		TimelineToolbarState toolbar = snapDisabled();
		float mx = layout.contentLeft + view.timeToScreen(-2.0);
		TimelineEventDragHandler.applyDuringDrag(
			timeline, session, interaction, null, view, layout, toolbar, mx);

		assertEquals(2.0, second.getTimeSeconds() - first.getTimeSeconds(), 1e-9);
		assertEquals(0.0, first.getTimeSeconds(), 1e-9);
		assertEquals(2.0, second.getTimeSeconds(), 1e-9);
	}

	@Test
	void multiEventSnapUsesSingleAnchor() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("bpm", 120.0);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		TimelineEvent first = TimelineOperations.addEvent(clip, 1.05, EventType.ANIMATION, Map.of());
		TimelineEvent second = TimelineOperations.addEvent(clip, 3.05, EventType.ANIMATION, Map.of());

		SelectionState selection = new SelectionState();
		selection.selectEvent(first.getId());
		selection.selectEvent(second.getId());
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), first.getId(), 1.05);
		InteractionState interaction = new InteractionState();
		TimelineEventDragSession session = TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, selection, null, 100f, 50f, false, false);

		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		var layout = new com.beatblock.timeline.rendering.TimelineLayout();
		layout.contentLeft = 0f;
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(true);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + view.timeToScreen(2.04);
		TimelineEventDragHandler.applyDuringDrag(
			timeline, session, interaction, null, view, layout, toolbar, mx);

		assertEquals(2.0, second.getTimeSeconds() - first.getTimeSeconds(), 1e-9);
	}

	@Test
	void batchEditCannotModifyLockedTrack() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 5.0);
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of(
			"energy", 0.2f
		));
		editor.getSelectionState().selectEvent(event.getId());
		int row = com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO);
		editor.getTrackListState().setLocked(row, true);

		EventPropertiesPresenter presenter = testEventPropertiesPresenter();
		var outcome = presenter.applyBatchAnimationEdit(
			timeline,
			editor.getSelectionState(),
			editor.getCommandManager(),
			new EventPropertiesPresenter.BatchAnimationEditRequest(
				0.9f, null, null, null, null, null, null),
			editor);
		assertEquals(0, outcome.updatedCount());
		assertEquals(0.2f, ((Number) event.getParameter("energy")).floatValue(), 1e-5);
	}

	@Test
	void cancelDragRestoresAllAffectedEvents() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		TimelineEvent first = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of());
		TimelineEvent second = TimelineOperations.addEvent(clip, 3.0, EventType.ANIMATION, Map.of());

		SelectionState selection = new SelectionState();
		selection.selectEvent(first.getId());
		selection.selectEvent(second.getId());
		HitResult hit = HitResult.event(
			Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), first.getId(), 1.0);
		InteractionState interaction = new InteractionState();
		TimelineEventDragSession session = TimelineEventDragHandler.tryBeginFromHit(
			timeline, hit, interaction, selection, null, 100f, 50f, false, false);

		first.setTimeSeconds(4.0);
		second.setTimeSeconds(6.0);
		TimelineEventDragHandler.finishOnMouseRelease(
			timeline, null, session, interaction, selection, 101f, 50f);

		assertEquals(1.0, first.getTimeSeconds(), 1e-9);
		assertEquals(3.0, second.getTimeSeconds(), 1e-9);
	}

	@Test
	void undoMultiEventMoveRestoresOwnership() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		Map<String, Object> generated = TimelineGenerationMetadataSupport.apply(
			new HashMap<>(),
			TimelineGenerationMetadata.fromOrigin(TimelineEventOrigin.GENERATED));
		TimelineEvent event = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, generated);
		assertEquals(TimelineEventOrigin.GENERATED,
			TimelineGenerationMetadata.fromParameters(event.getParameters()).origin());

		CommandManager manager = new CommandManager();
		assertTrue(TimelineEventEditActions.commitEventMoves(
			timeline,
			manager,
			List.of(new EventMoveSnapshot(
				Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), event.getId(), 1.0, 2.5))));
		assertEquals(TimelineEventOrigin.USER_EDITED,
			TimelineGenerationMetadata.fromParameters(event.getParameters()).origin());

		manager.undo();
		assertEquals(1.0, event.getTimeSeconds(), 1e-9);
		assertEquals(TimelineEventOrigin.GENERATED,
			TimelineGenerationMetadata.fromParameters(event.getParameters()).origin());
	}

	@Test
	void batchParameterEditPreservesUnchangedFields() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 5.0);
		TimelineEvent a = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of(
			"energy", 0.3f,
			"animationType", "spin",
			"customTag", "keep-a"
		));
		TimelineEvent b = TimelineOperations.addEvent(clip, 2.0, EventType.ANIMATION, Map.of(
			"energy", 0.4f,
			"animationType", "pulse",
			"customTag", "keep-b"
		));
		SelectionState selection = new SelectionState();
		selection.selectEvent(a.getId());
		selection.selectEvent(b.getId());

		EventPropertiesPresenter presenter = testEventPropertiesPresenter();
		CommandManager manager = new CommandManager();
		var outcome = presenter.applyBatchAnimationEdit(
			timeline,
			selection,
			manager,
			new EventPropertiesPresenter.BatchAnimationEditRequest(
				0.8f, null, null, null, null, null, null));
		assertTrue(outcome.success());
		assertEquals(2, outcome.updatedCount());
		assertEquals(0.8f, ((Number) a.getParameter("energy")).floatValue(), 1e-5);
		assertEquals(0.8f, ((Number) b.getParameter("energy")).floatValue(), 1e-5);
		assertEquals("spin", String.valueOf(a.getParameter("animationType")));
		assertEquals("pulse", String.valueOf(b.getParameter("animationType")));
		assertEquals("keep-a", String.valueOf(a.getParameter("customTag")));
		assertEquals("keep-b", String.valueOf(b.getParameter("customTag")));
	}

	@Test
	void fullClipCutPasteUndoRedoRoundTrip() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(12.0);
		Clip src = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 1.0, 3.0);
		TimelineOperations.addEvent(src, 1.5, EventType.CAMERA_KEYFRAME, Map.of("x", 1.0));
		SelectionState selection = new SelectionState();
		selection.selectClip(src.getId());

		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(new CutTimelineEventsCommand(
			timeline, selection, new TimelineTrackListState(), events, clips)));
		assertTrue(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().isEmpty());
		assertFalse(clips.isEmpty());

		assertTrue(manager.execute(new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 4.0, null, null, null))));
		Clip pasted = timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().getFirst();
		assertEquals(4.0, pasted.getStartTimeSeconds(), 1e-9);
		assertEquals(6.0, pasted.getEndTimeSeconds(), 1e-9);
		assertEquals(1, pasted.getEvents().size());

		manager.undo();
		assertTrue(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().isEmpty());
		manager.undo();
		assertEquals(1, timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().size());
		manager.redo();
		assertTrue(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().isEmpty());
		manager.redo();
		assertEquals(1, timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().size());
	}

	private static TimelineToolbarState snapDisabled() {
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		return toolbar;
	}

	private static EventPropertiesPresenter testEventPropertiesPresenter() {
		return new EventPropertiesPresenter(
			id -> true,
			id -> true,
			List::of,
			List::of,
			() -> new EventPropertiesPresenter.CameraViewSample(0, 0, 0, 0, 0)
		);
	}
}
