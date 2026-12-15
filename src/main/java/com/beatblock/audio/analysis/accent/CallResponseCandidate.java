package com.beatblock.audio.analysis.accent;

/**
 * Lightweight inferred call/response pairing between phrases (AE.2.2 Phase D).
 * Not a claim of full music-theory understanding.
 */
public record CallResponseCandidate(
	int callPhraseIndex,
	int responsePhraseIndex,
	double score,
	String rationale
) {
	public CallResponseCandidate {
		callPhraseIndex = Math.max(0, callPhraseIndex);
		responsePhraseIndex = Math.max(0, responsePhraseIndex);
		score = !Double.isFinite(score) ? 0 : Math.max(0.0, Math.min(1.0, score));
		rationale = rationale != null ? rationale : "";
	}
}
