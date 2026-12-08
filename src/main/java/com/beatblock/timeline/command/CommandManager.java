package com.beatblock.timeline.command;

import com.beatblock.client.ClientThreadGuard;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 命令管理：执行、撤销、重做。
 * <p>
 * History mutates only after a successful apply. Merge candidates are computed without
 * popping the undo top; stacks move only when the applied command reports success.
 * Each successful history mutation fires a single
 * {@link TimelineDocumentChangeNotifier#notifyDocumentEdited()} (BB-159 / Phase 1.5.1).
 */
public final class CommandManager {

	private final Deque<Command> undoStack = new ArrayDeque<>();
	private final Deque<Command> redoStack = new ArrayDeque<>();
	private static final int MAX_UNDO = 128;

	/**
	 * @return {@code true} when the command was committed to undo history;
	 *         {@code false} when refused / no-op ({@link AppliedCommand#wasApplied()} false) or {@code cmd} null.
	 */
	public boolean execute(@Nullable Command cmd) {
		return execute(cmd, true);
	}

	/**
	 * History commit without {@link TimelineDocumentChangeNotifier} (draft / generated batch writes).
	 * Undo/redo of the resulting entry still notify on later user undo/redo.
	 *
	 * @return same as {@link #execute(Command)}
	 */
	public boolean executeWithoutDocumentNotify(@Nullable Command cmd) {
		return execute(cmd, false);
	}

	private boolean execute(@Nullable Command cmd, boolean notifyDocument) {
		ClientThreadGuard.assertClientThread();
		if (cmd == null) return false;
		Command toExecute = cmd;
		boolean merging = false;
		if (!undoStack.isEmpty()) {
			Command top = undoStack.peek();
			if (top instanceof MergeableCommand mergeable && mergeable.canMergeWith(cmd)) {
				toExecute = mergeable.mergeWith(cmd);
				merging = true;
			}
		}
		toExecute.execute();
		if (toExecute instanceof AppliedCommand applied && !applied.wasApplied()) {
			// Leave stacks unchanged — merge candidate was never popped (BB-159).
			return false;
		}
		if (merging) {
			undoStack.pop();
		}
		undoStack.push(toExecute);
		if (undoStack.size() > MAX_UNDO) undoStack.removeLast();
		redoStack.clear();
		if (notifyDocument) {
			notifyHistoryCommit();
		}
		return true;
	}

	public void undo() {
		ClientThreadGuard.assertClientThread();
		if (undoStack.isEmpty()) return;
		Command cmd = undoStack.peek();
		cmd.undo();
		undoStack.pop();
		redoStack.push(cmd);
		notifyHistoryCommit();
	}

	public void redo() {
		ClientThreadGuard.assertClientThread();
		if (redoStack.isEmpty()) return;
		Command cmd = redoStack.peek();
		cmd.execute();
		if (cmd instanceof AppliedCommand applied && !applied.wasApplied()) {
			// Refused redo stays on the redo stack (BB-160).
			return;
		}
		redoStack.pop();
		undoStack.push(cmd);
		notifyHistoryCommit();
	}

	public boolean canUndo() { return !undoStack.isEmpty(); }
	public boolean canRedo() { return !redoStack.isEmpty(); }
	public void clear() { undoStack.clear(); redoStack.clear(); }

	public int undoCount() { return undoStack.size(); }
	public int redoCount() { return redoStack.size(); }

	public List<String> undoDescriptionsNewestFirst() {
		return describeStack(undoStack);
	}

	public List<String> redoDescriptionsNewestFirst() {
		return describeStack(redoStack);
	}

	private static void notifyHistoryCommit() {
		TimelineDocumentChangeNotifier.notifyDocumentEdited();
	}

	private static List<String> describeStack(Deque<Command> stack) {
		List<String> out = new ArrayList<>(stack.size());
		for (Command command : stack) {
			out.add(CommandDescriptions.describe(command));
		}
		return out;
	}
}
