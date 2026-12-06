package com.beatblock.client;

/**
 * Authoritative world-mutation batch outcome.
 * <p>
 * Distinguishes empty work, full success, deferred chunk work, partial progress,
 * hard failure, unsupported environments, and cancelled sessions.
 */
public enum MutationOutcome {
	NO_OP,
	APPLIED,
	DEFERRED,
	PARTIAL,
	FAILED,
	UNSUPPORTED,
	CANCELLED
}
