package com.beatblock.ui.presenter;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.AddTimelineAnimationEventCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UndoHistoryPanelPresenterTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private TimelineEditorPresenter editorPresenter;
	private UndoHistoryPanelPresenter presenter;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		editor = new TimelineEditor(timeline);
		editorPresenter = new TimelineEditorPresenter(() -> editor, ignored -> {});
		presenter = new UndoHistoryPanelPresenter(editorPresenter, () -> editor);
	}

	@Test
	void viewStateHandlesMissingEditor() {
		UndoHistoryPanelPresenter unavailable = new UndoHistoryPanelPresenter(editorPresenter, () -> null);
		var state = unavailable.viewState();
		assertFalse(state.editorReady());
		assertEquals(0, state.undoCount());
		assertEquals(0, state.redoCount());
		assertTrue(state.undoDescriptions().isEmpty());
		assertTrue(state.redoDescriptions().isEmpty());
	}

	@Test
	void viewStateTracksUndoAndRedoStacksAndDelegatesExecution() {
		var ev1 = new TimelineAnimationEvent("ev1", 1.0, 1.0, "Pulse", "stage", 1f, Map.of());
		var ev2 = new TimelineAnimationEvent("ev2", 2.0, 1.0, "Wave", "stage", 1f, Map.of());
		editor.getCommandManager().execute(new AddTimelineAnimationEventCommand(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, ev1));
		editor.getCommandManager().execute(new AddTimelineAnimationEventCommand(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, ev2));

		var before = presenter.viewState();
		assertTrue(before.editorReady());
		assertTrue(before.canUndo());
		assertFalse(before.canRedo());
		assertEquals(2, before.undoCount());
		assertEquals(0, before.redoCount());
		assertEquals(2, before.undoDescriptions().size());

		assertTrue(presenter.undo());
		var afterUndo = presenter.viewState();
		assertEquals(1, afterUndo.undoCount());
		assertEquals(1, afterUndo.redoCount());
		assertTrue(afterUndo.canUndo());
		assertTrue(afterUndo.canRedo());
		var commands = editor.getCommandManager();
		var pending = new AddTimelineAnimationEventCommand(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, ev2);
		assertTrue(commands.beginPending(pending, com.beatblock.timeline.command.CommandManager.PendingKind.COMMIT));
		var busy = presenter.viewState();
		assertTrue(busy.pending());
		assertFalse(busy.canUndo());
		assertFalse(busy.canRedo());
		assertTrue(commands.cancelPending(pending));

		assertTrue(presenter.redo());
		var afterRedo = presenter.viewState();
		assertEquals(2, afterRedo.undoCount());
		assertEquals(0, afterRedo.redoCount());
	}
}
