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
 * <p>
 * When undo/redo cannot restore a consistent transaction, history is marked corrupt and
 * further mutations are refused until {@link #clear()} (BB-187).
 */
public final class CommandManager {

	private final Deque<Command> undoStack = new ArrayDeque<>();
	private final Deque<Command> redoStack = new ArrayDeque<>();
	private static final int MAX_UNDO = 128;
	private boolean historyCorrupt;
	private @Nullable String historyCorruptReason;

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
		if (historyCorrupt || cmd == null) return false;
		Command toExecute = cmd;
		boolean merging = false;
		if (!undoStack.isEmpty()) {
			Command top = undoStack.peek();
			if (top instanceof MergeableCommand mergeable && mergeable.canMergeWith(cmd)) {
				toExecute = mergeable.mergeWith(cmd);
				merging = true;
			}
		}
		try {
			toExecute.execute();
		} catch (RuntimeException | Error failure) {
			markHistoryCorrupt("execute failed: " + failure.getMessage());
			throw failure;
		}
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
		if (historyCorrupt || undoStack.isEmpty()) return;
		Command cmd = undoStack.peek();
		try {
			cmd.undo();
		} catch (RuntimeException | Error failure) {
			markHistoryCorrupt("undo failed: " + failure.getMessage());
			return;
		}
		if (cmd instanceof AppliedCommand applied && applied.wasApplied()) {
			// Async undo still in flight — leave stacks until completePendingUndo (BB-219).
			return;
		}
		undoStack.pop();
		redoStack.push(cmd);
		notifyHistoryCommit();
	}

	public void redo() {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || redoStack.isEmpty()) return;
		Command cmd = redoStack.peek();
		try {
			cmd.execute();
		} catch (RuntimeException | Error failure) {
			markHistoryCorrupt("redo failed: " + failure.getMessage());
			return;
		}
		if (cmd instanceof AppliedCommand applied && !applied.wasApplied()) {
			// Refused / async redo stays on the redo stack (BB-160 / BB-217).
			return;
		}
		redoStack.pop();
		undoStack.push(cmd);
		notifyHistoryCommit();
	}

	/**
	 * Commit an async command after a prior {@link #execute}/{@link #redo} left it unapplied.
	 * Completing a redo does not clear remaining redo history (BB-216 / BB-217).
	 *
	 * @return {@code true} when the command entered the undo stack
	 */
	public boolean completePendingCommit(@Nullable Command cmd) {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || cmd == null) return false;
		boolean completingRedo = !redoStack.isEmpty() && redoStack.peek() == cmd;
		try {
			cmd.execute();
		} catch (RuntimeException | Error failure) {
			markHistoryCorrupt("pending commit failed: " + failure.getMessage());
			throw failure;
		}
		if (cmd instanceof AppliedCommand applied && !applied.wasApplied()) {
			return false;
		}
		if (completingRedo) {
			redoStack.pop();
		} else {
			redoStack.clear();
		}
		if (undoStack.isEmpty() || undoStack.peek() != cmd) {
			undoStack.push(cmd);
			if (undoStack.size() > MAX_UNDO) undoStack.removeLast();
		}
		notifyHistoryCommit();
		return true;
	}

	/**
	 * Finish an async undo that left the command applied until side effects settled (BB-219).
	 *
	 * @return {@code true} when the command moved from undo to redo
	 */
	public boolean completePendingUndo(@Nullable Command cmd) {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || cmd == null) return false;
		if (undoStack.isEmpty() || undoStack.peek() != cmd) return false;
		if (cmd instanceof AppliedCommand applied && applied.wasApplied()) {
			return false;
		}
		undoStack.pop();
		redoStack.push(cmd);
		notifyHistoryCommit();
		return true;
	}

	public boolean canUndo() { return !historyCorrupt && !undoStack.isEmpty(); }
	public boolean canRedo() { return !historyCorrupt && !redoStack.isEmpty(); }

	public void clear() {
		undoStack.clear();
		redoStack.clear();
		historyCorrupt = false;
		historyCorruptReason = null;
	}

	/** {@code true} when a prior undo/redo left history unusable (BB-187). */
	public boolean isHistoryCorrupt() {
		return historyCorrupt;
	}

	public @Nullable String historyCorruptReason() {
		return historyCorruptReason;
	}

	public int undoCount() { return undoStack.size(); }
	public int redoCount() { return redoStack.size(); }

	public List<String> undoDescriptionsNewestFirst() {
		return describeStack(undoStack);
	}

	public List<String> redoDescriptionsNewestFirst() {
		return describeStack(redoStack);
	}

	private void markHistoryCorrupt(@Nullable String reason) {
		historyCorrupt = true;
		historyCorruptReason = reason != null && !reason.isBlank()
			? reason
			: "edit history is inconsistent";
		undoStack.clear();
		redoStack.clear();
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
