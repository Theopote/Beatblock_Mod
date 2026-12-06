package com.beatblock.client;

/**
 * Thrown by strict authoritative sinks when a mutation batch is not
 * {@link MutationReceipt#isStrictSuccess()}. Export must abort the current frame.
 */
public final class StrictMutationFailedException extends RuntimeException {

	private final MutationReceipt receipt;

	public StrictMutationFailedException(MutationReceipt receipt) {
		super("Strict world mutation failed: " + (receipt != null ? receipt.outcome() : "null"));
		this.receipt = receipt != null ? receipt : MutationReceipt.fromCounts(1, 0, 0, 0, 1);
	}

	public MutationReceipt receipt() {
		return receipt;
	}
}
