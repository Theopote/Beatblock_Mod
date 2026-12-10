package com.beatblock.timeline.playback;

/**
 * Result of dispatching a compiled stage event (BB-246 / BB-255–256).
 * Distinguishes Expected theory from successful schedule / confirmed apply.
 */
public enum StageDispatchOutcome {
	/** Null event / missing engine — no work attempted. */
	IGNORED,
	/** Deterministic energy gate refused execution. */
	SKIPPED_ENERGY,
	/** No target / empty plan / missing world. */
	SKIPPED,
	/** Authoritative world writes unavailable. */
	UNSUPPORTED,
	/**
	 * Successfully scheduled or submitted (ANIMATE instance, BUILD sequencer,
	 * preview overlay, or world mutation submit). Not yet world-APPLIED for BUILD.
	 */
	DISPATCHED,
	/**
	 * PLACE/CLEAR planned zero mutations because the world already matches the target
	 * ({@code ControlSkipReason.NO_STATE_CHANGE}). Counts as success without writes (BB-256).
	 */
	ALREADY_SATISFIED;

	/** True for outcomes that should register stage labels / not fail export. */
	public boolean countsAsDispatched() {
		return this == DISPATCHED || this == ALREADY_SATISFIED;
	}
}
