package com.beatblock.client;

/**
 * Lightweight execution receipt for one authoritative mutation batch.
 * <p>
 * Counts are <b>per mutation operation</b> in the submitted batch (not unique block
 * positions). The same coordinate mutated twice in one batch increments the
 * counters twice.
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
		if (req == 0) {
			return noOp();
		}
		MutationOutcome outcome;
		if (fail == 0 && def == 0) {
			outcome = MutationOutcome.APPLIED;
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

	/** Soft realtime playback may continue; export/strict gates must not. */
	public boolean isStrictSuccess() {
		return outcome == MutationOutcome.NO_OP || outcome == MutationOutcome.APPLIED;
	}

	public boolean hasUnresolvedWork() {
		return deferred > 0 || failed > 0
			|| outcome == MutationOutcome.PARTIAL
			|| outcome == MutationOutcome.DEFERRED
			|| outcome == MutationOutcome.FAILED
			|| outcome == MutationOutcome.UNSUPPORTED
			|| outcome == MutationOutcome.CANCELLED;
	}
}
