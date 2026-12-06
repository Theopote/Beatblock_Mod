package com.beatblock.client;

/**
 * Separates barrier wait outcome from completed mutation statistics (BB-054).
 * {@link MutationReceipt#isStrictSuccess()} alone must never authorize restore.
 */
public record BarrierResult(
	WaitOutcome waitOutcome,
	MutationReceipt completed,
	int pending
) {
	public BarrierResult {
		completed = completed != null ? completed : MutationReceipt.noOp();
		pending = Math.max(0, pending);
		waitOutcome = waitOutcome != null ? waitOutcome : WaitOutcome.FAILED;
	}

	public enum WaitOutcome {
		OK,
		TIMEOUT,
		FAILED,
		CANCELLED
	}

		/**
		 * True when every tracked task has terminated (success or failure).
		 * Safe to begin restore — does not require waitOutcome==OK (BB-064).
		 */
		public boolean canProceed() {
			return pending == 0;
		}

		/** True when wait finished cleanly with no pending work. */
		public boolean waitSucceeded() {
			return waitOutcome == WaitOutcome.OK && pending == 0;
		}

	public static BarrierResult ok(MutationReceipt completed) {
		return new BarrierResult(WaitOutcome.OK, completed, 0);
	}

	public static BarrierResult idle() {
		return new BarrierResult(WaitOutcome.OK, MutationReceipt.noOp(), 0);
	}
}
