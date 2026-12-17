package com.beatblock.timeline;

/**
 * EE.1: stable stage-event cache bucket for animation-related tracks.
 * Compiler uses this instead of inferring semantics from arbitrary track IDs.
 */
public enum AnimationStageBucket {
	/** Manual / block-side animation (includes dynamic animation tracks). */
	BLOCK,
	/** Smart Auto-Map animation_auto track only. */
	AUTO,
	/** Build-layer / build-reveal tracks. */
	BUILD
}