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
		MutationReceipt merged = MutationReceipt.merge(
			MutationReceipt.fromCounts(1000, 1000, 0, 0, 0),
			MutationReceipt.cancelled(200));
		assertEquals(MutationOutcome.CANCELLED, merged.outcome());
		assertEquals(1000, merged.applied(), "successful writes must survive CANCELLED merge");
		assertEquals(1200, merged.requested());
		assertFalse(merged.isStrictSuccess());

		MutationReceipt unsupported = MutationReceipt.merge(
			MutationReceipt.unsupported(1), MutationReceipt.fromCounts(2, 2, 0, 0, 0));
		assertEquals(MutationOutcome.UNSUPPORTED, unsupported.outcome());
		assertEquals(2, unsupported.applied());
	}

	@Test
	void staleSessionReceiptDoesNotPolluteCurrentSession() {
		MutationReceiptAccumulator acc = new MutationReceiptAccumulator();
		acc.bindMutationSession(10L);
		acc.record(MutationReceipt.fromCounts(1, 1, 0, 0, 0), 10L);
		acc.record(MutationReceipt.cancelled(5), 9L);
		assertTrue(acc.requireStrictSuccess());
		assertEquals(1, acc.snapshot().applied());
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

	@Test
	void strictReceiptRequiresCountConservation() {
		MutationReceipt conserved = MutationReceipt.fromCounts(5, 3, 2, 0, 0);
		assertEquals(MutationOutcome.APPLIED, conserved.outcome());
		assertTrue(conserved.isStrictSuccess());
		assertTrue(conserved.hasConservedCounts());

		MutationReceipt partial = MutationReceipt.fromCounts(100, 1, 0, 0, 0);
		assertEquals(MutationOutcome.PARTIAL, partial.outcome());
		assertFalse(partial.isStrictSuccess());
		assertFalse(partial.hasConservedCounts());

		// Hand-built APPLIED label must not bypass conservation (BB-261).
		MutationReceipt forged = new MutationReceipt(MutationOutcome.APPLIED, 100, 1, 0, 0, 0);
		assertFalse(forged.hasConservedCounts());
		assertFalse(forged.isStrictSuccess());
	}
}
