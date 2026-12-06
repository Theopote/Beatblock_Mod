package com.beatblock.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MutationReceiptTest {

	@Test
	void mergeSumsCountsAndRederivesOutcome() {
		MutationReceipt a = MutationReceipt.fromCounts(2, 2, 0, 0, 0);
		MutationReceipt b = MutationReceipt.fromCounts(3, 1, 0, 1, 1);
		MutationReceipt merged = MutationReceipt.merge(a, b);
		assertEquals(5, merged.requested());
		assertEquals(3, merged.applied());
		assertEquals(1, merged.deferred());
		assertEquals(1, merged.failed());
		assertEquals(MutationOutcome.PARTIAL, merged.outcome());
		assertFalse(merged.isStrictSuccess());
	}

	@Test
	void mergePreservesCancelledAndUnsupported() {
		assertEquals(
			MutationOutcome.CANCELLED,
			MutationReceipt.merge(MutationReceipt.cancelled(2), MutationReceipt.fromCounts(1, 1, 0, 0, 0)).outcome());
		assertEquals(
			MutationOutcome.UNSUPPORTED,
			MutationReceipt.merge(MutationReceipt.unsupported(1), MutationReceipt.fromCounts(2, 2, 0, 0, 0)).outcome());
	}

	@Test
	void accumulatorRequireStrictSuccessTracksFailures() {
		MutationReceiptAccumulator acc = new MutationReceiptAccumulator();
		acc.record(MutationReceipt.fromCounts(1, 1, 0, 0, 0));
		assertTrue(acc.requireStrictSuccess());
		acc.record(MutationReceipt.fromCounts(1, 0, 0, 0, 1));
		assertFalse(acc.requireStrictSuccess());
		assertEquals(MutationOutcome.FAILED, acc.lastStrictFailure().outcome());
	}
}
