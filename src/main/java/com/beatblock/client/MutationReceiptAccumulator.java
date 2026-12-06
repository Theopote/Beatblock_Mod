package com.beatblock.client;

import org.jspecify.annotations.Nullable;

/**
 * Playback-scoped collector for authoritative {@link MutationReceipt}s.
 * Soft paths only record; export/strict paths call {@link #requireStrictSuccess()}.
 */
public final class MutationReceiptAccumulator {

	private final Object lock = new Object();
	private MutationReceipt aggregate = MutationReceipt.noOp();
	private @Nullable MutationReceipt lastStrictFailure;

	public void record(@Nullable MutationReceipt receipt) {
		if (receipt == null) return;
		synchronized (lock) {
			aggregate = MutationReceipt.merge(aggregate, receipt);
			if (!receipt.isStrictSuccess()) {
				lastStrictFailure = receipt;
			}
		}
	}

	public MutationReceipt snapshot() {
		synchronized (lock) {
			return aggregate;
		}
	}

	public @Nullable MutationReceipt lastStrictFailure() {
		synchronized (lock) {
			return lastStrictFailure;
		}
	}

	public void clear() {
		synchronized (lock) {
			aggregate = MutationReceipt.noOp();
			lastStrictFailure = null;
		}
	}

	/**
	 * @return true when every recorded batch so far is strict-success
	 */
	public boolean requireStrictSuccess() {
		synchronized (lock) {
			return aggregate.isStrictSuccess() && lastStrictFailure == null;
		}
	}
}
