package com.beatblock.client;

/**
 * Sticky recovery responsibility for a mutation journal.
 * {@link #MUST_RESTORE} survives export isolation teardown and blocks Persistent discard (BB-056).
 */
public enum JournalRecoveryPolicy {
	/** Follow timeline metadata (Persistent may discard when not exporting). */
	FOLLOW_TIMELINE,
	/** Export / forced journal writes — never discard until restored or quarantine on leave. */
	MUST_RESTORE
}
