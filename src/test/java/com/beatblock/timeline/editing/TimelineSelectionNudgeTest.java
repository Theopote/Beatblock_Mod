package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineSelectionNudgeTest {

	@Test
	void stepSecondsUsesPixelAtZoomAndCoarseShift() {
		TimelineViewState view = new TimelineViewState();
		view.setZoom(20f);
		assertEquals(0.05, TimelineSelectionNudge.stepSeconds(false, view), 1e-9);
		assertEquals(1.0, TimelineSelectionNudge.stepSeconds(true, view), 1e-9);
		assertEquals(TimelineSelectionNudge.FINE_STEP_SECONDS, TimelineSelectionNudge.stepSeconds(false, null), 1e-9);
	}

	@Test
	void nudgeSelectedClipMovesByDeltaAndUndoes() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 2.0, 4.0);
		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		CommandManager commands = new CommandManager();

		assertTrue(TimelineSelectionNudge.nudgeSelection(timeline, selection, null, commands, 0.5));
		assertEquals(2.5, clip.getStartTimeSeconds(), 1e-9);
		assertEquals(4.5, clip.getEndTimeSeconds(), 1e-9);

		assertTrue(commands.canUndo());
		commands.undo();
		assertEquals(2.0, clip.getStartTimeSeconds(), 1e-9);
		assertEquals(4.0, clip.getEndTimeSeconds(), 1e-9);
	}

	@Test
	void nudgeCameraClipStopsAtNeighborBoundary() {
		Timeline timeline = Timeline.createDefault();
		Clip left = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 2.0);
		Clip right = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 2.0, 4.0);
		SelectionState selection = new SelectionState();
		selection.selectClip(left.getId());
		CommandManager commands = new CommandManager();

		assertFalse(TimelineSelectionNudge.nudgeSelection(timeline, selection, null, commands, 0.5));
		assertEquals(0.0, left.getStartTimeSeconds(), 1e-9);
		assertEquals(2.0, right.getStartTimeSeconds(), 1e-9);
	}

	@Test
	void nudgeSelectedEventsMovesAndUndoesAsOneHistoryEntry() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		var event = TimelineOperations.addEvent(clip, 3.0, EventType.ANIMATION, Map.of());
		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		CommandManager commands = new CommandManager();

		assertTrue(TimelineSelectionNudge.nudgeSelection(timeline, selection, null, commands, -0.25));
		assertEquals(2.75, event.getTimeSeconds(), 1e-9);
		assertTrue(commands.canUndo());
		commands.undo();
		assertEquals(3.0, event.getTimeSeconds(), 1e-9);
	}

	@Test
	void nudgeReturnsFalseWhenNothingSelected() {
		Timeline timeline = Timeline.createDefault();
		SelectionState selection = new SelectionState();
		CommandManager commands = new CommandManager();
		assertFalse(TimelineSelectionNudge.nudgeSelection(timeline, selection, null, commands, 0.1));
	}
}
