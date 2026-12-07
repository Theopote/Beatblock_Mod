package com.beatblock.client;

/**
 * Outcome of post-reconstruct world-write settle before transport resume (BB-150 / BB-151).
 * Distinct from {@link BarrierResult#canProceed()}, which only means tracked Futures terminated.
 */
public enum ReconstructSettle {
	/** Barrier still pending, deferred mutations, or target BUILD not yet flushed by engine.tick. */
	WAITING,
	/** Target-time writes submitted and receipts allow transport resume. */
	READY,
	/** Hard failure / cancel / unsupported — keep frozen; do not auto-play. */
	FAILED
}
