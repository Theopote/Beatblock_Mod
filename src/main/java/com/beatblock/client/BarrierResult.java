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
		 * True when every tracked Future has terminated (success or failure).
		 * Safe to begin restore — does not require {@link WaitOutcome#OK} (BB-064).
		 * Does <b>not</b> mean all mutations applied successfully; inspect {@link #completed()}.
		 */
		public boolean canProceed() {
			return pending == 0;
		}

		/**
		 * True when waitOutcome is OK and nothing is pending.
		 * Means “no outstanding wait”, not “all mutation receipts were APPLIED” (BB-083).
		 * Use {@link #completed()}{@code failed()} for execution failure counts.
		 */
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
