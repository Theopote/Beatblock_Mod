package com.beatblock.client.export;

/**
 * Result of preparing one export frame's authoritative world / stage state.
 * Only {@link #READY} may proceed to GPU capture / encoder submit.
 */
public enum FramePreparationStatus {
	READY,
	WAITING_FOR_WORLD,
	FAILED,
	CANCELLED
}
