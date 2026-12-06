package com.beatblock.client;

import org.jspecify.annotations.Nullable;

/**
 * Playback-scoped collector for authoritative {@link MutationReceipt}s.
 * Soft paths only record; export/strict paths call {@link #requireStrictSuccess()}.
 * Stale-session receipts are ignored (BB-050).
 */
public final class MutationReceiptAccumulator {

	private final Object lock = new Object();
	private MutationReceipt aggregate = MutationReceipt.noOp();
	private @Nullable MutationReceipt lastStrictFailure;
	/** When non-zero, only receipts from this mutation session are accepted. */
	private long boundMutationSession;
	private final java.util.Set<Long> recordedBatchIds = new java.util.HashSet<>();

	public void bindMutationSession(long session) {
		synchronized (lock) {
			boundMutationSession = session;
			recordedBatchIds.clear();
		}
	}

	public void record(@Nullable MutationReceipt receipt) {
		record(receipt, BeatBlockAuthoritativeWorldMutator.currentMutationSession(), 0L);
	}

	public void record(@Nullable MutationReceipt receipt, long mutationSession) {
		record(receipt, mutationSession, 0L);
	}

	public void record(@Nullable MutationReceipt receipt, long mutationSession, long batchId) {
		if (receipt == null) return;
		synchronized (lock) {
			if (boundMutationSession != 0L
				&& mutationSession != 0L
				&& mutationSession != boundMutationSession) {
				return;
			}
			if (batchId != 0L && !recordedBatchIds.add(batchId)) {
				return;
			}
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
			recordedBatchIds.clear();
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
