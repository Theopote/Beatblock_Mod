package com.beatblock.client;

/**
 * Restore work was requested but skipped (session/archive mismatch, no server).
 * Completing a future normally in these cases would look like success and allow snapshot deletion (BB-059).
 */
public final class MutationRestoreSkippedException extends RuntimeException {
	public MutationRestoreSkippedException(String message) {
		super(message);
	}
}
