package com.beatblock.timeline.command;

import org.jspecify.annotations.Nullable;

/**
 * Signals that a command's compensating rollback itself failed, leaving the document
 * potentially inconsistent. {@link CommandManager#execute} marks history corrupt on this
 * type only — not on arbitrary {@link Throwable#getSuppressed()} noise (BB-303 / R3-02 / R3-03).
 */
public final class CommandRollbackFailedException extends RuntimeException {

	public CommandRollbackFailedException(String message, @Nullable Throwable cause) {
		super(message, cause);
	}

	public CommandRollbackFailedException(String message) {
		super(message);
	}
}
