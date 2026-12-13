package com.beatblock.timeline.playback;

/**
 * Modes of seeking/rewinding in the timeline.
 */
public enum SeekMode {
	/**
	 * Realtime scrubbing and previewing in the editor UI.
	 */
	SCRUB_PREVIEW,

	/**
	 * Reconstruction of states (Stateful and Idempotent events) on rewind.
	 * TRANSIENT: only events still active at the target (pose settle; no historical impulse).
	 */
	RECONSTRUCT_STATE,

	/**
	 * Ordered export frame rebuild (BB-343).
	 * Like {@link #RECONSTRUCT_STATE}, plus TRANSIENT events whose lifetime intersects
	 * {@code (previousSample, current]} so discrete Impact crossing is not lost when
	 * the clip ends before the current export sample.
	 */
	EXPORT_RECONSTRUCT,

	/**
	 * Direct jump without replaying any past events.
	 */
	JUMP_WITHOUT_REPLAY,

	/** Explicitly replay every event up to the seek target. */
	REPLAY_ALL
}
