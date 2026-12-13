package com.beatblock.engine.influence;

/**
 * Explicit sampling semantics for influence / Impact evaluation (AE.1.1 R1 / BB-332).
 * Callers must supply this — do not infer Seek from wall-clock Δt alone.
 */
public enum InfluenceSamplingIntent {
	/** Realtime or continuous forward advance — edge-detect Impact. */
	CONTINUOUS_PLAY,
	/** Scrub / formal seek reconstruct — pose only; arm fired, never spawn historical Impact. */
	SEEK_POSE,
	/** First sample of a play round (typically t≈0) — allow Zero Anticipation fire. */
	INITIAL_PLAY,
	/** After loop reconstruct — re-armed play round; first sample may cross Impact. */
	LOOP_RESTART,
	/**
	 * Ordered export frame sample. Previous time is the prior export sample
	 * (set via {@link BlockInfluenceOrchestrator#beginExportFrame}); schedule rebuild is not Seek.
	 */
	EXPORT_FRAME
}
