package com.beatblock.client;

/**
 * Gate between world restore and formal stage reconstruction.
 * <p>
 * {@link #RESTORING} means a restore was submitted but not confirmed.
 * Reconstruction that needs a clean world must wait for {@link #CONFIRMED}.
 * {@link #FAILED} retains journal recovery data and blocks the next construction pass.
 */
public enum WorldRestorePhase {
	IDLE,
	RESTORING,
	CONFIRMED,
	FAILED
}
