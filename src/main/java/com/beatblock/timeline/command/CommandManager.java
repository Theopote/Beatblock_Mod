package com.beatblock.timeline.command;

import com.beatblock.client.ClientThreadGuard;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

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
 * <p>
 * At most one async document transaction may be pending (BB-230). While pending,
 * {@link #execute}, {@link #undo}, and {@link #redo} refuse conflicting edits.
 */
public final class CommandManager {

	/** Kind of in-flight async history transaction (BB-230). */
	public enum PendingKind {
		COMMIT,
		UNDO,
		REDO
	}

	private final Deque<Command> undoStack = new ArrayDeque<>();
	private final Deque<Command> redoStack = new ArrayDeque<>();
	private static final int MAX_UNDO = 128;
	private boolean historyCorrupt;
	private @Nullable String historyCorruptReason;
	private @Nullable Command pendingCommand;
	private @Nullable PendingKind pendingKind;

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
		if (hasPendingDocumentTransaction()) return false;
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
			// Command never entered the undo stack. Corrupt only on explicit rollback-failed
			// signal — not arbitrary Throwable suppressed noise (BB-303 / R3-02 / R3-03).
			if (failure instanceof CommandRollbackFailedException
				|| failure.getCause() instanceof CommandRollbackFailedException) {
				markHistoryCorrupt("execute rollback failed: " + failure.getMessage());
			}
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
		if (hasPendingDocumentTransaction()) return;
		Command cmd = undoStack.peek();
		try {
			cmd.undo();
		} catch (RuntimeException | Error failure) {
			markHistoryCorrupt("undo failed: " + failure.getMessage());
			return;
		}
		if (cmd instanceof AppliedCommand applied && applied.wasApplied()) {
			// Async undo still in flight — leave stacks until completePendingUndo (BB-219 / BB-230).
			return;
		}
		undoStack.pop();
		redoStack.push(cmd);
		notifyHistoryCommit();
	}

	public void redo() {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || redoStack.isEmpty()) return;
		if (hasPendingDocumentTransaction()) return;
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

	/** {@code true} when an async document transaction is waiting on world settle (BB-230). */
	public boolean hasPendingDocumentTransaction() {
		return pendingCommand != null;
	}

	public @Nullable Command pendingCommand() {
		return pendingCommand;
	}

	public @Nullable PendingKind pendingKind() {
		return pendingKind;
	}

	/**
	 * Arm the sole pending document transaction. Refuses when another command already owns it.
	 *
	 * @return {@code true} when this command owns the pending slot
	 */
	public boolean beginPending(@Nullable Command cmd, @Nullable PendingKind kind) {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || cmd == null || kind == null) {
			return false;
		}
		if (pendingCommand != null && pendingCommand != cmd) {
			return false;
		}
		if (pendingCommand == cmd && pendingKind != kind) {
			// A14: a stale callback must not flip COMMIT/UNDO/REDO mid-flight;
			// same-kind re-arm stays idempotent for layer undo paths.
			return false;
		}
		pendingCommand = cmd;
		pendingKind = kind;
		return true;
	}

		/** Drop pending ownership without moving stacks (history refused / session switch). */
		public void clearPending() {
			pendingCommand = null;
			pendingKind = null;
		}

		/**
		 * Release pending ownership only when {@code cmd} still owns the slot (BB-240).
		 * Stale callbacks must not clear a newer transaction.
		 *
		 * @return {@code true} when this command's pending was cleared
		 */
		public boolean cancelPending(@Nullable Command cmd) {
			ClientThreadGuard.assertClientThread();
			if (cmd == null || pendingCommand != cmd) {
				return false;
			}
			pendingCommand = null;
			pendingKind = null;
			return true;
		}

	/**
	 * History eligibility for finishing an async undo — must pass before document commit (BB-230).
	 */
	public boolean canCompletePendingUndo(@Nullable Command cmd) {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || cmd == null) return false;
		if (pendingCommand != cmd || pendingKind != PendingKind.UNDO) return false;
		return !undoStack.isEmpty() && undoStack.peek() == cmd;
	}

	/**
	 * History eligibility for finishing an async commit / redo — must pass before document commit.
	 */
	public boolean canCompletePendingCommit(@Nullable Command cmd) {
		ClientThreadGuard.assertClientThread();
		if (historyCorrupt || cmd == null) return false;
		if (pendingCommand != cmd) return false;
		return pendingKind == PendingKind.COMMIT || pendingKind == PendingKind.REDO;
	}

	/**
	 * Commit an async command after a prior {@link #execute}/{@link #redo} left it unapplied.
	 * Completing a redo does not clear remaining redo history (BB-216 / BB-217).
	 *
	 * @return {@code true} when the command entered the undo stack
	 */
	public boolean completePendingCommit(@Nullable Command cmd) {
		ClientThreadGuard.assertClientThread();
		if (!canCompletePendingCommit(cmd)) {
			return false;
		}
		Command pending = Objects.requireNonNull(cmd);
		boolean completingRedo = pendingKind == PendingKind.REDO
			|| (!redoStack.isEmpty() && redoStack.peek() == pending);
		try {
			pending.execute();
		} catch (RuntimeException | Error failure) {
			clearPending();
			markHistoryCorrupt("pending commit failed: " + failure.getMessage());
			throw failure;
		}
		if (pending instanceof AppliedCommand applied && !applied.wasApplied()) {
			return false;
		}
		if (completingRedo) {
			if (!redoStack.isEmpty() && redoStack.peek() == pending) {
				redoStack.pop();
			}
		} else {
			redoStack.clear();
		}
		if (undoStack.isEmpty() || undoStack.peek() != pending) {
			undoStack.push(pending);
			if (undoStack.size() > MAX_UNDO) undoStack.removeLast();
		}
		clearPending();
		notifyHistoryCommit();
		return true;
	}

	/**
	 * Finish an async undo that left the command applied until side effects settled (BB-219).
	 * Caller must set {@link AppliedCommand#wasApplied()} false and finish document commit
	 * only after {@link #canCompletePendingUndo} succeeds (BB-230).
	 *
	 * @return {@code true} when the command moved from undo to redo
	 */
	public boolean completePendingUndo(@Nullable Command cmd) {
		ClientThreadGuard.assertClientThread();
		if (!canCompletePendingUndo(cmd)) {
			return false;
		}
		Command pending = Objects.requireNonNull(cmd);
		if (pending instanceof AppliedCommand applied && applied.wasApplied()) {
			return false;
		}
		undoStack.pop();
		redoStack.push(pending);
		clearPending();
		notifyHistoryCommit();
		return true;
	}

	public boolean canUndo() {
		return !historyCorrupt && !hasPendingDocumentTransaction() && !undoStack.isEmpty();
	}

	public boolean canRedo() {
		return !historyCorrupt && !hasPendingDocumentTransaction() && !redoStack.isEmpty();
	}

	public void clear() {
		undoStack.clear();
		redoStack.clear();
		historyCorrupt = false;
		historyCorruptReason = null;
		clearPending();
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

	/**
	 * BB-316: dual-failure / rollback-failed that occurs outside {@link #execute}
	 * (e.g. Presenter {@code runAndCapture}) must still enter the same corrupt gate.
	 */
	public void reportRollbackFailed(@Nullable CommandRollbackFailedException failure) {
		ClientThreadGuard.assertClientThread();
		String detail = failure != null && failure.getMessage() != null && !failure.getMessage().isBlank()
			? failure.getMessage()
			: "command rollback failed";
		markHistoryCorrupt("execute rollback failed: " + detail);
	}

	private void markHistoryCorrupt(@Nullable String reason) {
		historyCorrupt = true;
		historyCorruptReason = reason != null && !reason.isBlank()
			? reason
			: "edit history is inconsistent";
		undoStack.clear();
		redoStack.clear();
		clearPending();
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
