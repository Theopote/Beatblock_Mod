package com.beatblock.timeline.command;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandManagerTest {

	@Test
	void executeUndoRedoCycle() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		var event = new TimelineAnimationEvent("ev1", 1.0, 1.0, "build", "stage", 1f, Map.of());

		manager.execute(new AddTimelineAnimationEventCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO, event));
		assertEquals(1, timeline.getAutoAnimationEvents().size());
		assertTrue(manager.canUndo());
		assertFalse(manager.canRedo());

		manager.undo();
		assertTrue(timeline.getAutoAnimationEvents().isEmpty());
		assertFalse(manager.canUndo());
		assertTrue(manager.canRedo());

		manager.redo();
		assertEquals(1, timeline.getAutoAnimationEvents().size());
	}

	@Test
	void clearEmptiesStacks() {
		CommandManager manager = new CommandManager();
		AtomicBoolean executed = new AtomicBoolean();
		manager.execute(new Command() {
			@Override public void execute() { executed.set(true); }
			@Override public void undo() { executed.set(false); }
		});
		assertTrue(manager.canUndo());
		manager.clear();
		assertFalse(manager.canUndo());
		assertFalse(manager.canRedo());
	}

	@Test
	void mergesConsecutiveUpdateAnimationEventCommandsIntoSingleUndo() {
		Timeline timeline = Timeline.createDefault();
		var track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		var clip = com.beatblock.timeline.TimelineOperations.addClip(track, 1.0, 4.0);
		var event = com.beatblock.timeline.TimelineOperations.addEvent(
			clip, 2.0, com.beatblock.timeline.EventType.ANIMATION, Map.of("energy", 0.5));

		var before = com.beatblock.timeline.editing.AnimationEventSnapshot.capture(event, clip);
		var midParams = new java.util.HashMap<>(event.getParameters());
		midParams.put("energy", 0.7);
		var mid = new com.beatblock.timeline.editing.AnimationEventSnapshot(2.0, midParams, 1.0, 4.0);
		var endParams = new java.util.HashMap<>(event.getParameters());
		endParams.put("energy", 0.9);
		var end = new com.beatblock.timeline.editing.AnimationEventSnapshot(2.0, endParams, 1.0, 4.0);

		long anchor = System.currentTimeMillis();
		CommandManager manager = new CommandManager();
		manager.execute(new UpdateAnimationEventCommand(
			timeline, track.getId(), clip.getId(), event.getId(), before, mid, anchor));
		manager.execute(new UpdateAnimationEventCommand(
			timeline, track.getId(), clip.getId(), event.getId(), mid, end, anchor));

		assertEquals(0.9, event.getParameter("energy"));
		assertTrue(manager.canUndo());
		manager.undo();
		assertEquals(0.5, event.getParameter("energy"));
		assertFalse(manager.canUndo());
	}

	@Test
	void doesNotMergeUpdateCommandsForDifferentEvents() {
		Timeline timeline = Timeline.createDefault();
		var track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		var clip = com.beatblock.timeline.TimelineOperations.addClip(track, 0.0, 6.0);
		var eventA = com.beatblock.timeline.TimelineOperations.addEvent(
			clip, 1.0, com.beatblock.timeline.EventType.ANIMATION, Map.of("energy", 0.1));
		var eventB = com.beatblock.timeline.TimelineOperations.addEvent(
			clip, 3.0, com.beatblock.timeline.EventType.ANIMATION, Map.of("energy", 0.2));

		var beforeA = com.beatblock.timeline.editing.AnimationEventSnapshot.capture(eventA, clip);
		var afterAParams = new java.util.HashMap<>(eventA.getParameters());
		afterAParams.put("energy", 0.5);
		var afterA = new com.beatblock.timeline.editing.AnimationEventSnapshot(1.0, afterAParams, 0.0, 6.0);
		var beforeB = com.beatblock.timeline.editing.AnimationEventSnapshot.capture(eventB, clip);
		var afterBParams = new java.util.HashMap<>(eventB.getParameters());
		afterBParams.put("energy", 0.8);
		var afterB = new com.beatblock.timeline.editing.AnimationEventSnapshot(3.0, afterBParams, 0.0, 6.0);

		long anchor = System.currentTimeMillis();
		CommandManager manager = new CommandManager();
		manager.execute(new UpdateAnimationEventCommand(
			timeline, track.getId(), clip.getId(), eventA.getId(), beforeA, afterA, anchor));
		manager.execute(new UpdateAnimationEventCommand(
			timeline, track.getId(), clip.getId(), eventB.getId(), beforeB, afterB, anchor));

		manager.undo();
		assertEquals(0.5, eventA.getParameter("energy"));
		assertEquals(0.2, eventB.getParameter("energy"));
		manager.undo();
		assertEquals(0.1, eventA.getParameter("energy"));
	}

	@Test
	void mergesConsecutiveMoveEventCommandsIntoSingleUndo() {
		Timeline timeline = Timeline.createDefault();
		var track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		var clip = com.beatblock.timeline.TimelineOperations.addClip(track, 1.0, 6.0);
		var event = com.beatblock.timeline.TimelineOperations.addEvent(
			clip, 2.0, com.beatblock.timeline.EventType.ANIMATION, Map.of());

		long anchor = System.currentTimeMillis();
		CommandManager manager = new CommandManager();
		manager.execute(new MoveEventCommand(
			timeline, track.getId(), clip.getId(), event.getId(), 2.0, 3.0, anchor));
		manager.execute(new MoveEventCommand(
			timeline, track.getId(), clip.getId(), event.getId(), 3.0, 4.5, anchor));

		assertEquals(4.5, event.getTimeSeconds(), 1e-9);
		manager.undo();
		assertEquals(2.0, event.getTimeSeconds(), 1e-9);
		assertFalse(manager.canUndo());
	}

	@Test
	void failedMergedCommandPreservesUndoHistory() {
		CommandManager manager = new CommandManager();
		AtomicInteger value = new AtomicInteger(0);
		MergeableCounter first = new MergeableCounter(value, 1, true);
		manager.execute(first);
		assertEquals(1, manager.undoCount());
		assertEquals(1, value.get());

		MergeableCounter refusedMerge = new MergeableCounter(value, 2, false);
		manager.execute(refusedMerge);
		assertEquals(1, manager.undoCount(), "refused merge must keep prior undo top");
		assertEquals(1, value.get());
		assertEquals(0, manager.redoCount());
	}

	@Test
	void refusedCommandPreservesRedoHistory() {
		CommandManager manager = new CommandManager();
		manager.execute(new ToggleCommand());
		manager.undo();
		assertTrue(manager.canRedo());
		int redoBefore = manager.redoCount();

		manager.execute(new RefusedCommand());
		assertEquals(redoBefore, manager.redoCount(), "refused execute must not clear redo");
		assertEquals(0, manager.undoCount());
	}

	@Test
	void failedUndoMarksHistoryCorrupt() {
		// BB-187: undo failures mark history corrupt and clear stacks instead of rethrowing.
		CommandManager manager = new CommandManager();
		manager.execute(new FailingUndoCommand());
		assertEquals(1, manager.undoCount());
		manager.undo();
		assertTrue(manager.isHistoryCorrupt());
		assertEquals(0, manager.undoCount());
		assertEquals(0, manager.redoCount());
		assertFalse(manager.canUndo());
		assertFalse(manager.canRedo());
	}

	@Test
	void refusedRedoDoesNotEnterUndoStack() {
		CommandManager manager = new CommandManager();
		RefusedAfterUndoCommand command = new RefusedAfterUndoCommand();
		manager.execute(command);
		manager.undo();
		assertTrue(manager.canRedo());
		assertEquals(0, manager.undoCount());

		manager.redo();
		assertEquals(0, manager.undoCount(), "refused redo must stay off undo stack");
		assertEquals(1, manager.redoCount());
	}

	@Test
	void compositeFailureRollsBackAppliedChildren() {
		AtomicInteger a = new AtomicInteger();
		AtomicInteger b = new AtomicInteger();
		CommandManager manager = new CommandManager();
		CompositeCommand composite = CompositeCommand.of(
			new CountingAppliedCommand(a, true),
			new CountingAppliedCommand(b, false)
		);
		manager.execute(composite);
		assertFalse(composite.wasApplied());
		assertEquals(0, a.get(), "first child must roll back");
		assertEquals(0, b.get());
		assertEquals(0, manager.undoCount());
	}

	@Test
	void compositeExecuteExceptionWithSuccessfulRollbackLeavesHistoryClean() {
		// BB-303: mid-composite throw + child undo OK → not corrupt; history continues.
		AtomicInteger a = new AtomicInteger();
		CommandManager manager = new CommandManager();
		manager.execute(new ToggleCommand());
		assertEquals(1, manager.undoCount());

		CompositeCommand composite = CompositeCommand.of(
			new CountingAppliedCommand(a, true),
			new ThrowingExecuteCommand("boom mid composite")
		);
		IllegalStateException failure = assertThrows(IllegalStateException.class,
			() -> manager.execute(composite));
		assertEquals("boom mid composite", failure.getMessage());
		assertEquals(0, failure.getSuppressed().length);
		assertEquals(0, a.get(), "first child rolled back");
		assertFalse(manager.isHistoryCorrupt());
		assertEquals(1, manager.undoCount(), "prior history preserved");
		assertTrue(manager.canUndo());
	}

	@Test
	void compositeExecuteExceptionWithFailedRollbackMarksHistoryCorrupt() {
		// BB-303 / R3-02: rollback itself fails → explicit CommandRollbackFailedException → corrupt.
		CommandManager manager = new CommandManager();
		manager.execute(new ToggleCommand());
		CompositeCommand composite = CompositeCommand.of(
			new FailingUndoCommand(),
			new ThrowingExecuteCommand("boom after sticky child")
		);
		CommandRollbackFailedException failure = assertThrows(CommandRollbackFailedException.class,
			() -> manager.execute(composite));
		assertTrue(failure.getMessage().contains("boom after sticky child"));
		assertTrue(failure.getCause() instanceof IllegalStateException);
		assertTrue(failure.getCause().getSuppressed().length > 0, "rollback failure attached");
		assertTrue(manager.isHistoryCorrupt());
		assertEquals(0, manager.undoCount());
		assertFalse(manager.canUndo());
	}

	@Test
	void compositeRefuseWithSingleRollbackFailureMarksHistoryCorrupt() {
		// R3-02 false-negative fix: refuse path + one undo failure had suppressed.length==0.
		CommandManager manager = new CommandManager();
		manager.execute(new ToggleCommand());
		CompositeCommand composite = CompositeCommand.of(
			new FailingUndoCommand(),
			new RefusedCommand()
		);
		CommandRollbackFailedException failure = assertThrows(CommandRollbackFailedException.class,
			() -> manager.execute(composite));
		assertTrue(failure.getMessage().contains("child refuse"));
		assertTrue(manager.isHistoryCorrupt());
		assertEquals(0, manager.undoCount());
	}

	@Test
	void executeFailureWithIncidentalSuppressedDoesNotCorruptHistory() {
		// R3-03 false-positive fix: try-with-resources-style suppressed must not wipe history.
		CommandManager manager = new CommandManager();
		manager.execute(new ToggleCommand());
		assertEquals(1, manager.undoCount());
		IllegalStateException failure = assertThrows(IllegalStateException.class,
			() -> manager.execute(new ThrowingExecuteWithSuppressedCommand()));
		assertEquals(1, failure.getSuppressed().length);
		assertFalse(manager.isHistoryCorrupt());
		assertEquals(1, manager.undoCount());
	}

	@Test
	void compositeUndoOnlyRevertsAppliedChildren() {
		AtomicInteger a = new AtomicInteger();
		AtomicInteger b = new AtomicInteger();
		CommandManager manager = new CommandManager();
		CompositeCommand composite = CompositeCommand.of(
			new CountingAppliedCommand(a, true),
			new CountingAppliedCommand(b, true)
		);
		manager.execute(composite);
		assertEquals(1, a.get());
		assertEquals(1, b.get());
		manager.undo();
		assertEquals(0, a.get());
		assertEquals(0, b.get());
	}

	@Test
	void emptyCompositeDoesNotChangeHistory() {
		CommandManager manager = new CommandManager();
		manager.execute(new ToggleCommand());
		manager.undo();
		assertEquals(1, manager.redoCount());

		manager.execute(CompositeCommand.of());
		assertEquals(0, manager.undoCount());
		assertEquals(1, manager.redoCount(), "empty composite must not clear redo");
	}

	@Test
	void noOpCommandDoesNotInvalidateCompiledProgram() {
		AtomicInteger notifications = new AtomicInteger();
		TimelineDocumentChangeNotifier.Listener listener = notifications::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(listener);
		try {
			CommandManager manager = new CommandManager();
			manager.execute(new RefusedCommand());
			assertEquals(0, notifications.get());
			assertEquals(0, manager.undoCount());
		} finally {
			TimelineDocumentChangeNotifier.removeListener(listener);
		}
	}

	@Test
	void compositeEditTriggersSingleCommitNotification() {
		AtomicInteger notifications = new AtomicInteger();
		TimelineDocumentChangeNotifier.Listener listener = notifications::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(listener);
		try {
			CommandManager manager = new CommandManager();
			manager.execute(CompositeCommand.of(
				new ToggleCommand(),
				new ToggleCommand(),
				new ToggleCommand()
			));
			assertEquals(1, notifications.get(), "one composite commit → one notify");
			assertEquals(1, manager.undoCount());
		} finally {
			TimelineDocumentChangeNotifier.removeListener(listener);
		}
	}

	@Test
	void historyLimitRemainsConsistentAfterUndoRedo() {
		CommandManager manager = new CommandManager();
		for (int i = 0; i < 140; i++) {
			manager.execute(new ToggleCommand());
		}
		assertEquals(128, manager.undoCount());
		manager.undo();
		manager.undo();
		assertEquals(126, manager.undoCount());
		assertEquals(2, manager.redoCount());
		manager.redo();
		assertEquals(127, manager.undoCount());
		assertEquals(1, manager.redoCount());
		manager.execute(new ToggleCommand());
		assertEquals(128, manager.undoCount());
		assertEquals(0, manager.redoCount());
	}

	@Test
	void pendingKindCannotBeChangedByStaleCallback() {
		CommandManager manager = new CommandManager();
		Command cmd = new ToggleCommand();
		assertTrue(manager.beginPending(cmd, CommandManager.PendingKind.COMMIT));
		// Same command + same kind re-arm stays idempotent (layer undo paths rely on it).
		assertTrue(manager.beginPending(cmd, CommandManager.PendingKind.COMMIT));
		// A stale callback must not flip the transaction kind mid-flight (A14).
		assertFalse(manager.beginPending(cmd, CommandManager.PendingKind.UNDO));
		assertEquals(CommandManager.PendingKind.COMMIT, manager.pendingKind());
		assertTrue(manager.cancelPending(cmd));
		assertFalse(manager.hasPendingDocumentTransaction());
	}

	private static final class ToggleCommand implements Command {
		private boolean on;

		@Override
		public void execute() {
			on = true;
		}

		@Override
		public void undo() {
			on = false;
		}
	}

	private static final class RefusedCommand implements AppliedCommand {
		@Override
		public boolean wasApplied() {
			return false;
		}

		@Override
		public void execute() {}

		@Override
		public void undo() {}
	}

	private static final class FailingUndoCommand implements Command {
		@Override
		public void execute() {}

		@Override
		public void undo() {
			throw new IllegalStateException("undo boom");
		}
	}

	private static final class ThrowingExecuteCommand implements Command {
		private final String message;

		private ThrowingExecuteCommand(String message) {
			this.message = message;
		}

		@Override
		public void execute() {
			throw new IllegalStateException(message);
		}

		@Override
		public void undo() {}
	}

	private static final class ThrowingExecuteWithSuppressedCommand implements Command {
		@Override
		public void execute() {
			IllegalStateException failure = new IllegalStateException("primary with incidental suppressed");
			failure.addSuppressed(new IllegalStateException("close failed"));
			throw failure;
		}

		@Override
		public void undo() {}
	}

	private static final class RefusedAfterUndoCommand implements AppliedCommand {
		private boolean applied;

		@Override
		public boolean wasApplied() {
			return applied;
		}

		@Override
		public void execute() {
			// First execute applies; redo after undo refuses.
			if (!applied && !everUndone) {
				applied = true;
				return;
			}
			applied = false;
		}

		private boolean everUndone;

		@Override
		public void undo() {
			applied = false;
			everUndone = true;
		}
	}

	private static final class CountingAppliedCommand implements AppliedCommand {
		private final AtomicInteger counter;
		private final boolean apply;
		private boolean applied;

		private CountingAppliedCommand(AtomicInteger counter, boolean apply) {
			this.counter = counter;
			this.apply = apply;
		}

		@Override
		public boolean wasApplied() {
			return applied;
		}

		@Override
		public void execute() {
			if (!apply) {
				applied = false;
				return;
			}
			counter.incrementAndGet();
			applied = true;
		}

		@Override
		public void undo() {
			if (!applied) {
				return;
			}
			counter.decrementAndGet();
			applied = false;
		}
	}

	private static final class MergeableCounter implements MergeableCommand, AppliedCommand {
		private final AtomicInteger counter;
		private final int delta;
		private final boolean apply;
		private final long mergeAnchorMs = System.currentTimeMillis();
		private boolean applied;

		private MergeableCounter(AtomicInteger counter, int delta, boolean apply) {
			this.counter = counter;
			this.delta = delta;
			this.apply = apply;
		}

		@Override
		public long mergeWindowMs() {
			return CommandMergePolicy.DEFAULT_MERGE_WINDOW_MS;
		}

		@Override
		public boolean canMergeWith(Command other) {
			return other instanceof MergeableCounter;
		}

		@Override
		public Command mergeWith(Command other) {
			MergeableCounter cmd = (MergeableCounter) other;
			return new MergeableCounter(counter, cmd.delta, cmd.apply);
		}

		@Override
		public boolean wasApplied() {
			return applied;
		}

		@Override
		public void execute() {
			if (!apply) {
				applied = false;
				return;
			}
			counter.set(delta);
			applied = true;
		}

		@Override
		public void undo() {
			if (!applied) {
				return;
			}
			counter.set(0);
			applied = false;
		}
	}
}
