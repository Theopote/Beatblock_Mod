package com.beatblock.timeline.playback;

/**
 * Why formal playback requested a world reconstruct (AE.1.1 R2 / BB-337–338).
 * Distinct from {@link com.beatblock.client.PlaybackExecutionMode} (write policy).
 */
public enum WorldReconstructReason {
	/** Explicit user/API seek or scrub settle. */
	SEEK,
	/** Toolbar loop wrap back to Loop In. */
	LOOP
}
