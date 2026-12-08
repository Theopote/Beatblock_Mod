package com.beatblock.timeline.command;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 将多条命令合并为一步 Undo/Redo。
 * <p>
 * Ordinary batch edits are atomic (BB-161 / BB-162): on child refuse or exception,
 * already-applied children are reverse-undone and {@link #wasApplied()} stays false
 * so {@link CommandManager} does not commit history. Empty composites are no-ops.
 */
public final class CompositeCommand implements AppliedCommand {

	private final List<Command> commands;
	private final @Nullable String label;
	private final List<Command> appliedChildren = new ArrayList<>();
	private boolean applied;

	public CompositeCommand(@Nullable List<Command> commands) {
		this(commands, null);
	}

	public CompositeCommand(@Nullable List<Command> commands, @Nullable String label) {
		this.commands = commands != null ? List.copyOf(commands) : List.of();
		this.label = label != null && !label.isBlank() ? label.trim() : null;
	}

	public static @NonNull CompositeCommand of(@Nullable Command... commands) {
		if (commands == null || commands.length == 0) {
			return new CompositeCommand(List.of());
		}
		List<Command> list = new ArrayList<>(commands.length);
		Collections.addAll(list, commands);
		return new CompositeCommand(list);
	}

	public int commandCount() {
		return commands.size();
	}

	public @Nullable String label() {
		return label;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		appliedChildren.clear();
		applied = false;
		if (commands.isEmpty()) {
			return;
		}
		for (Command command : commands) {
			if (command == null) {
				continue;
			}
			try {
				command.execute();
			} catch (RuntimeException | Error failure) {
				rollbackAppliedChildren(failure);
				throw failure;
			}
			if (command instanceof AppliedCommand appliedCommand && !appliedCommand.wasApplied()) {
				rollbackAppliedChildren(null);
				return;
			}
			appliedChildren.add(command);
		}
		applied = !appliedChildren.isEmpty();
	}

	@Override
	public void undo() {
		RuntimeException firstFailure = null;
		// BB-187: stop on the first child failure and leave remaining applied children
		// so CommandManager can mark history corrupt without re-undoing success paths.
		while (!appliedChildren.isEmpty()) {
			int last = appliedChildren.size() - 1;
			Command child = appliedChildren.get(last);
			try {
				child.undo();
				appliedChildren.remove(last);
			} catch (RuntimeException | Error undoFailure) {
				firstFailure = undoFailure instanceof RuntimeException runtime
					? runtime
					: new RuntimeException(undoFailure);
				break;
			}
		}
		applied = !appliedChildren.isEmpty();
		if (firstFailure != null) {
			throw firstFailure;
		}
		applied = false;
	}

	/**
	 * Reverse-undo applied children. Rollback failures are attached to {@code primaryFailure}
	 * when present; otherwise the first rollback failure is rethrown (BB-163).
	 */
	private void rollbackAppliedChildren(@Nullable Throwable primaryFailure) {
		RuntimeException orphanRollback = null;
		for (int i = appliedChildren.size() - 1; i >= 0; i--) {
			try {
				appliedChildren.get(i).undo();
			} catch (RuntimeException | Error rollbackFailure) {
				if (primaryFailure != null) {
					primaryFailure.addSuppressed(rollbackFailure);
				} else if (orphanRollback == null) {
					orphanRollback = rollbackFailure instanceof RuntimeException runtime
						? runtime
						: new RuntimeException(rollbackFailure);
				} else {
					orphanRollback.addSuppressed(rollbackFailure);
				}
			}
		}
		appliedChildren.clear();
		applied = false;
		if (primaryFailure == null && orphanRollback != null) {
			throw orphanRollback;
		}
	}
}
