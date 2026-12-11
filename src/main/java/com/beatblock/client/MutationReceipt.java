package com.beatblock.client;

import org.jspecify.annotations.Nullable;

/**
 * Lightweight execution receipt for one authoritative mutation batch.
 * <p>
 * Counts are <b>per mutation operation</b> in the submitted batch (not unique block
 * positions). The same coordinate mutated twice in one batch increments the
 * counters twice.
 * <p>
 * Invariant (BB-251): when {@code failed == 0} and {@code deferred == 0},
 * {@code requested == applied + alreadySatisfied} is required for {@link MutationOutcome#APPLIED}.
 * <p>
 * BB-277: {@link MutationOutcome#NO_OP} is valid only when every count is zero.
 */
public record MutationReceipt(
	MutationOutcome outcome,
	int requested,
	int applied,
	int alreadySatisfied,
	int deferred,
	int failed
) {
	public MutationReceipt {
		requested = Math.max(0, requested);
		applied = Math.max(0, applied);
		alreadySatisfied = Math.max(0, alreadySatisfied);
		deferred = Math.max(0, deferred);
		failed = Math.max(0, failed);
	}

	public static MutationReceipt noOp() {
		return new MutationReceipt(MutationOutcome.NO_OP, 0, 0, 0, 0, 0);
	}

	public static MutationReceipt unsupported(int requested) {
		return new MutationReceipt(MutationOutcome.UNSUPPORTED, Math.max(0, requested), 0, 0, 0, 0);
	}

	public static MutationReceipt cancelled(int requested) {
		return new MutationReceipt(MutationOutcome.CANCELLED, Math.max(0, requested), 0, 0, 0, 0);
	}

	/**
	 * Merge two batch receipts by summing operation counts.
	 * CANCELLED / UNSUPPORTED outcomes win the label but must not zero successful counts (BB-049).
	 * Illegal NO_OP receipts with non-zero counts are not silently dropped (BB-277).
	 */
	public static MutationReceipt merge(@Nullable MutationReceipt a, @Nullable MutationReceipt b) {
		if (a == null) {
			return b != null ? b : noOp();
		}
		if (b == null) {
			return a;
		}
		boolean aCleanNoOp = a.outcome() == MutationOutcome.NO_OP && a.allCountsZero();
		boolean bCleanNoOp = b.outcome() == MutationOutcome.NO_OP && b.allCountsZero();
		if (aCleanNoOp) {
			return b;
		}
		if (bCleanNoOp) {
			return a;
		}
		int requested = a.requested() + b.requested();
		int applied = a.applied() + b.applied();
		int alreadySatisfied = a.alreadySatisfied() + b.alreadySatisfied();
		int deferred = a.deferred() + b.deferred();
		int failed = a.failed() + b.failed();
		if (a.outcome() == MutationOutcome.CANCELLED || b.outcome() == MutationOutcome.CANCELLED) {
			return new MutationReceipt(
				MutationOutcome.CANCELLED, requested, applied, alreadySatisfied, deferred, failed);
		}
		if (a.outcome() == MutationOutcome.UNSUPPORTED || b.outcome() == MutationOutcome.UNSUPPORTED) {
			return new MutationReceipt(
				MutationOutcome.UNSUPPORTED, requested, applied, alreadySatisfied, deferred, failed);
		}
		return fromCounts(requested, applied, alreadySatisfied, deferred, failed);
	}

	public static MutationReceipt fromCounts(
		int requested,
		int applied,
		int alreadySatisfied,
		int deferred,
		int failed
	) {
		int req = Math.max(0, requested);
		int app = Math.max(0, applied);
		int sat = Math.max(0, alreadySatisfied);
		int def = Math.max(0, deferred);
		int fail = Math.max(0, failed);
		if (req == 0 && app == 0 && sat == 0 && def == 0 && fail == 0) {
			return noOp();
		}
		if (req == 0) {
			// BB-277: non-zero leftover counts with requested==0 cannot become a clean NO_OP.
			return new MutationReceipt(MutationOutcome.PARTIAL, req, app, sat, def, fail);
		}
		MutationOutcome outcome;
		if (fail == 0 && def == 0) {
			// BB-251: APPLIED requires count conservation.
			if (req == app + sat) {
				outcome = MutationOutcome.APPLIED;
			} else {
				outcome = MutationOutcome.PARTIAL;
			}
		} else if (fail == 0 && app == 0 && def > 0) {
			outcome = MutationOutcome.DEFERRED;
		} else if (fail == 0) {
			outcome = MutationOutcome.PARTIAL;
		} else if (app == 0 && def == 0 && sat == 0) {
			outcome = MutationOutcome.FAILED;
		} else {
			outcome = MutationOutcome.PARTIAL;
		}
		return new MutationReceipt(outcome, req, app, sat, def, fail);
	}

	/**
	 * Soft realtime playback may continue; export/strict gates must not.
	 * BB-261: also requires {@link #hasConservedCounts()} so a hand-built
	 * {@code APPLIED} label cannot bypass conservation.
	 */
	public boolean isStrictSuccess() {
		return (outcome == MutationOutcome.NO_OP || outcome == MutationOutcome.APPLIED)
			&& hasConservedCounts();
	}

	/** True when accounting is conserved for a finished batch (no deferred/failed leftover). */
	public boolean hasConservedCounts() {
		if (outcome == MutationOutcome.NO_OP) {
			// BB-277: illegal NO_OP with non-zero counts fails conservation.
			return allCountsZero();
		}
		return failed == 0
			&& deferred == 0
			&& requested == applied + alreadySatisfied;
	}

	public boolean allCountsZero() {
		return requested == 0
			&& applied == 0
			&& alreadySatisfied == 0
			&& deferred == 0
			&& failed == 0;
	}

	public boolean hasUnresolvedWork() {
		return deferred > 0 || failed > 0
			|| outcome == MutationOutcome.PARTIAL
			|| outcome == MutationOutcome.DEFERRED
			|| outcome == MutationOutcome.FAILED
			|| outcome == MutationOutcome.UNSUPPORTED
			|| outcome == MutationOutcome.CANCELLED
			|| (outcome == MutationOutcome.NO_OP && !allCountsZero());
	}
}
