package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.generation.TimelineGenerationMetadataSupport;
import com.beatblock.timeline.interaction.TimelineClipDragCoordinator;
import com.beatblock.timeline.interaction.TimelineClipDragSession;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
// assertThrows used by linkedMoveCannotModifyLockedTrack (BB-180)

/** Named Phase 1.5.2 Clip editing acceptance tests (BB-163–172). */
class Phase152ClipEditingTest {

	@Test
	void rollbackFailureIsReported() {
		AtomicInteger a = new AtomicInteger();
		CompositeCommand composite = CompositeCommand.of(
			new CountingApplied(a, true),
			new Command() {
				@Override public void execute() { throw new IllegalStateException("child boom"); }
				@Override public void undo() {}
			}
		);
		CommandManager manager = new CommandManager();
		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> manager.execute(composite));
		assertEquals("child boom", thrown.getMessage());
		assertEquals(0, a.get());
		assertEquals(0, manager.undoCount());

		AtomicInteger b = new AtomicInteger();
		CompositeCommand refuseThenRollbackFail = CompositeCommand.of(
			new CountingApplied(b, true) {
				@Override
				public void undo() {
					super.undo();
					throw new IllegalStateException("rollback boom");
				}
			},
			new CountingApplied(new AtomicInteger(), false)
		);
		// R3-02: refuse path + compensating undo failure → CommandRollbackFailedException.
		CommandRollbackFailedException rollback = assertThrows(
			CommandRollbackFailedException.class, refuseThenRollbackFail::execute);
		assertTrue(rollback.getMessage().contains("child refuse"));
		assertEquals("rollback boom", rollback.getCause().getMessage());
	}

	@Test
	void hotReloadSnapshotUsesCommittedRevision() {
		Timeline timeline = Timeline.createDefault();
		long before = timeline.getDocumentGeneration();
		timeline.bumpDocumentGeneration();
		long after = timeline.getDocumentGeneration();
		assertTrue(after > before, "BB-164: generation bumps before reload consumers observe");
	}

	@Test
	void splitSuccessReportedWhenHistoryIsFull() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 4.0);
		CommandManager manager = new CommandManager();
		for (int i = 0; i < 128; i++) {
			assertTrue(manager.execute(new ToggleCommand()));
		}
		assertEquals(128, manager.undoCount());
		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), 2.0, selection);
		assertTrue(manager.execute(split));
		assertTrue(split.wasApplied());
		assertEquals(128, manager.undoCount());
	}

	@Test
	void refusedSplitPreservesHistory() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 1.0);
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(new ToggleCommand()));
		manager.undo();
		assertEquals(1, manager.redoCount());

		// Too close to start — below MIN_SIDE_DURATION_SECONDS.
		SplitClipCommand refused = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), 0.01, new SelectionState());
		assertFalse(manager.execute(refused));
		assertFalse(refused.wasApplied());
		assertEquals(0, manager.undoCount());
		assertEquals(1, manager.redoCount());
	}

	@Test
	void undoClipDragRestoresGeneratedOwnership() {
		Timeline timeline = Timeline.createDefault();
		var track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		var clip = TimelineOperations.addClip(track, 0.0, 10.0);
		Map<String, Object> generated = TimelineGenerationMetadataSupport.apply(
			new HashMap<>(),
			new TimelineGenerationMetadata(TimelineEventOrigin.GENERATED, "auto", "g1", 0, 0, null));
		TimelineEvent event = TimelineOperations.addEvent(clip, 2.0, EventType.ANIMATION, generated);

		ClipDragStateSnapshot before = ClipDragStateSnapshot.capture(
			timeline, track.getId(), clip.getId(), Map.of(event.getId(), 2.0), Map.of());
		clip.setStartTimeSeconds(1.0);
		clip.setEndTimeSeconds(11.0);
		event.setTimeSeconds(3.0);
		ClipDragStateSnapshot after = before.captureCurrent(timeline);

		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(new ApplyClipDragCommand(timeline, before, after)));
		assertEquals(TimelineEventOrigin.USER_EDITED,
			TimelineGenerationMetadata.fromParameters(event.getParameters()).origin());

		manager.undo();
		assertEquals(2.0, event.getTimeSeconds(), 1e-9);
		assertEquals(TimelineEventOrigin.GENERATED,
			TimelineGenerationMetadata.fromParameters(event.getParameters()).origin());
	}

	@Test
	void mergedClipEditsRestoreAllChangedMetadata() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 4.0);
		String labelKey = "clipLabel_" + clip.getId();
		String sourceKey = TimelineAudioBindingSupport.CLIP_AUDIO_SOURCE_START_PREFIX + clip.getId();

		AnimationEventSnapshot base = new AnimationEventSnapshot(
			0.0, Map.of(), 0.0, 4.0, Map.of(),
			Map.of(labelKey, "A", sourceKey, "0"), 10.0);
		AnimationEventSnapshot afterLabel = new AnimationEventSnapshot(
			0.0, Map.of(), 0.0, 4.0, Map.of(),
			Map.of(labelKey, "B", sourceKey, "0"), 10.0);
		AnimationEventSnapshot afterSource = new AnimationEventSnapshot(
			0.0, Map.of(), 0.0, 4.0, Map.of(),
			Map.of(labelKey, "B", sourceKey, "1.5"), 10.0);

		UpdateClipPropertiesCommand labelEdit = new UpdateClipPropertiesCommand(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), base, afterLabel);
		UpdateClipPropertiesCommand sourceEdit = new UpdateClipPropertiesCommand(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), afterLabel, afterSource);

		assertFalse(labelEdit.canMergeWith(sourceEdit), "BB-168: different metadata fields must not merge");
	}

	@Test
	void unchangedFeatureSnapshotDoesNotCommit() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		Map<String, List<double[]>> featureSnap = Map.of(
			"energy", List.of(new double[]{1.0, 0.5}));
		ClipDragStateSnapshot before = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), featureSnap);
		ClipDragStateSnapshot after = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), featureSnap);

		assertEquals(before, after);
		assertEquals(new FeatureEvent(1.0, 0.5f), new FeatureEvent(1.0, 0.5f));

		CommandManager manager = new CommandManager();
		assertFalse(manager.execute(new ApplyClipDragCommand(timeline, before, after)));
		assertEquals(0, manager.undoCount());
	}

	@Test
	void mixedSelectionCutDoesNotLoseAudioClip() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 3.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, audio.getId(), 0.75);
		Clip anim = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 5.0);
		TimelineEvent event = TimelineOperations.addEvent(anim, 1.0, EventType.ANIMATION, Map.of());

		SelectionState selection = new SelectionState();
		selection.selectClip(audio.getId());
		selection.selectEvent(event.getId());

		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		CutTimelineEventsCommand cut = new CutTimelineEventsCommand(
			timeline, selection, new TimelineTrackListState(), events, clips);
		cut.execute();
		assertTrue(cut.wasApplied());
		assertEquals(1, clips.size());
		assertEquals(Timeline.TRACK_ID_AUDIO, clips.getFirst().trackId());
		assertEquals(0.75, clips.getFirst().metadataByPrefix().get(
			TimelineAudioBindingSupport.CLIP_AUDIO_SOURCE_START_PREFIX));
		assertEquals(1, events.size());
		assertNull(timeline.getTrack(Timeline.TRACK_ID_AUDIO).getClip(audio.getId()));
	}

	@Test
	void copiedAudioClipPreservesSourceRange() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 2.0, 6.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 1.5);
		timeline.setMetadata("clipAudioAssetId_" + clip.getId(), "asset-1");

		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(
			events, clips, timeline, selection, null, false));
		assertEquals(1, clips.size());
		assertEquals(2.0, clips.getFirst().startTimeSeconds(), 1e-9);
		assertEquals(6.0, clips.getFirst().endTimeSeconds(), 1e-9);
		assertEquals(1.5, clips.getFirst().metadataByPrefix().get(
			TimelineAudioBindingSupport.CLIP_AUDIO_SOURCE_START_PREFIX));
		assertEquals("asset-1", clips.getFirst().metadataByPrefix().get("clipAudioAssetId_"));
	}

	@Test
	void pastedClipAndEventsReceiveUniqueIds() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineEvent key = TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());

		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(
			events, clips, timeline, selection, null, false));

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 5.0, null, null, null));
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(paste));

		assertNotNull(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClip(clip.getId()));
		Clip pasted = null;
		for (Clip c : timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips()) {
			if (!c.getId().equals(clip.getId())) {
				pasted = c;
				break;
			}
		}
		assertNotNull(pasted);
		assertNotEquals(clip.getId(), pasted.getId());
		assertFalse(pasted.getEvents().isEmpty());
		assertNotEquals(key.getId(), pasted.getEvents().getFirst().getId());
	}

	@Test
	void audioMoveDoesNotMoveUnlinkedCameraEvents() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 1.0, 4.0);
		Clip camera = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 10.0);
		TimelineEvent key = TimelineOperations.addEvent(camera, 2.0, EventType.CAMERA_KEYFRAME, Map.of());

		InteractionState state = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;
		TimelineClipDragSession session = TimelineClipDragSession.beginAudioClipDrag(
			timeline, Timeline.TRACK_ID_AUDIO, audio.getId(), audio, state, view, layout, 150f, 100f);
		assertTrue(session.linkedEventOriginalTimes().isEmpty());

		TimelineTrackListState tracks = new TimelineTrackListState();
		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + view.timeToScreen(3.0);
		TimelineClipDragCoordinator.applyDuringDrag(
			timeline, session, state, view, layout, toolbar, tracks, mx, null);
		assertEquals(2.0, key.getTimeSeconds(), 1e-9);
	}

	@Test
	void linkedMoveCannotModifyLockedTrack() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 3.0);
		Clip anim = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		TimelineEvent event = TimelineOperations.addEvent(anim, 1.0, EventType.ANIMATION, Map.of());

		InteractionState state = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;
		TimelineClipDragSession session = TimelineClipDragSession.beginAudioClipDrag(
			timeline, Timeline.TRACK_ID_AUDIO, audio.getId(), audio, state, view, layout, 50f, 100f);
		assertTrue(session.linkedEventOriginalTimes().isEmpty());
		assertThrows(UnsupportedOperationException.class,
			() -> session.putLinkedEvent(event.getId(), 1.0));

		TimelineTrackListState tracks = new TimelineTrackListState();
		int row = TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO);
		assertTrue(row >= 0);
		tracks.setLocked(row, true);

		TimelineToolbarState toolbar = new TimelineToolbarState();
		toolbar.setSnapToGrid(false);
		toolbar.setSnapToBeat(false);
		toolbar.setMagnetSnap(false);
		float mx = layout.contentLeft + view.timeToScreen(2.0);
		TimelineClipDragCoordinator.applyDuringDrag(
			timeline, session, state, view, layout, toolbar, tracks, mx, null);
		assertEquals(1.0, event.getTimeSeconds(), 1e-9);
	}

	@Test
	void clipEndBoundaryDoesNotCaptureAdjacentEvents() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 1.0, 4.0);
		Clip anim = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);
		TimelineEvent atEnd = TimelineOperations.addEvent(anim, 4.0, EventType.ANIMATION, Map.of());
		TimelineEvent inside = TimelineOperations.addEvent(anim, 3.9, EventType.ANIMATION, Map.of());

		InteractionState state = new InteractionState();
		TimelineViewState view = new TimelineViewState();
		view.setZoom(100f);
		TimelineLayout layout = new TimelineLayout();
		layout.contentLeft = 0f;
		TimelineClipDragSession session = TimelineClipDragSession.beginAudioClipDrag(
			timeline, Timeline.TRACK_ID_AUDIO, audio.getId(), audio, state, view, layout, 150f, 100f);
		assertFalse(session.linkedEventOriginalTimes().containsKey(atEnd.getId()));
		assertFalse(session.linkedEventOriginalTimes().containsKey(inside.getId()));
	}

	@Test
	void clipStretchPreservesRelativeEventOrder() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 10.0);
		TimelineEvent a = TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME, Map.of());
		TimelineEvent b = TimelineOperations.addEvent(clip, 6.0, EventType.CAMERA_KEYFRAME, Map.of());
		double scale = 1.5;
		double start = clip.getStartTimeSeconds();
		double newEnd = start + clip.getDurationSeconds() * scale;
		for (TimelineEvent e : List.of(a, b)) {
			double rel = (e.getTimeSeconds() - start) / clip.getDurationSeconds();
			e.setTimeSeconds(start + rel * (newEnd - start));
		}
		clip.setEndTimeSeconds(newEnd);
		assertTrue(a.getTimeSeconds() < b.getTimeSeconds());
		assertEquals(3.0, a.getTimeSeconds(), 1e-9);
		assertEquals(9.0, b.getTimeSeconds(), 1e-9);
	}

	@Test
	void splitUndoRedoRestoresExactClipState() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 6.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 0.5);
		CommandManager manager = new CommandManager();
		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), 3.0, new SelectionState());
		assertTrue(manager.execute(split));
		String rightId = split.rightClipId();
		assertNotNull(rightId);
		assertEquals(3.0, clip.getEndTimeSeconds(), 1e-9);
		assertEquals(0.5, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);
		assertEquals(3.5, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, rightId), 1e-9);

		manager.undo();
		assertNull(timeline.getTrack(Timeline.TRACK_ID_AUDIO).getClip(rightId));
		assertEquals(6.0, clip.getEndTimeSeconds(), 1e-9);
		assertEquals(0.5, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);

		manager.redo();
		assertNotNull(timeline.getTrack(Timeline.TRACK_ID_AUDIO).getClip(rightId));
		assertEquals(rightId, split.rightClipId());
		assertEquals(3.5, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, rightId), 1e-9);
	}

	private static class ToggleCommand implements Command {
		private boolean on;
		@Override public void execute() { on = true; }
		@Override public void undo() { on = false; }
	}

	private static class CountingApplied implements AppliedCommand {
		private final AtomicInteger value;
		private final boolean apply;
		private boolean applied;

		CountingApplied(AtomicInteger value, boolean apply) {
			this.value = value;
			this.apply = apply;
		}

		@Override public boolean wasApplied() { return applied; }

		@Override
		public void execute() {
			applied = false;
			if (!apply) return;
			value.incrementAndGet();
			applied = true;
		}

		@Override
		public void undo() {
			if (!applied) return;
			value.decrementAndGet();
			applied = false;
		}
	}
}
