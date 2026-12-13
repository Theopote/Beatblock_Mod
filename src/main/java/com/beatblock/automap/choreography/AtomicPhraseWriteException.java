package com.beatblock.automap.choreography;

/**
 * Hard failure of an atomic phrase / batch write during choreography compile (BB-320).
 * <p>
 * Thrown so outer {@link com.beatblock.timeline.generation.GenerationDocumentSnapshot}
 * transactions restore the before-state instead of committing a cleared timeline.
 */
public final class AtomicPhraseWriteException extends IllegalStateException {

	public AtomicPhraseWriteException(String message) {
		super(message != null && !message.isBlank()
			? message
			: "atomic phrase write failed");
	}

	public AtomicPhraseWriteException(String message, Throwable cause) {
		super(message != null && !message.isBlank()
			? message
			: "atomic phrase write failed", cause);
	}
}
