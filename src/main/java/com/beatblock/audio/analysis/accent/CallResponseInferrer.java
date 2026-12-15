package com.beatblock.audio.analysis.accent;

import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.choreography.ChoreographyPlan;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Infers lightweight call/response candidates from adjacent high-similarity phrases (AE.2.2 Phase D).
 */
public final class CallResponseInferrer {

	private static final double MIN_SCORE = 0.45;

	private CallResponseInferrer() {}

	public static List<CallResponseCandidate> infer(@Nullable MusicStructure structure) {
		if (structure == null || structure.phrases().isEmpty()) return List.of();
		List<MusicStructure.PhraseSpan> phrases = structure.phrases();
		List<CallResponseCandidate> out = new ArrayList<>();
		for (int i = 0; i + 1 < phrases.size(); i++) {
			MusicStructure.PhraseSpan a = phrases.get(i);
			MusicStructure.PhraseSpan b = phrases.get(i + 1);
			boolean alternating = a.matchPriorPhraseIndex() < 0
				&& b.matchPriorPhraseIndex() == a.phraseIndex();
			boolean mutual =
				a.matchPriorPhraseIndex() == b.phraseIndex()
					|| b.matchPriorPhraseIndex() == a.phraseIndex();
			double score = Math.max(a.repetitionScore(), b.repetitionScore());
			if (alternating) {
				score = Math.max(score, 0.55 + 0.35 * b.repetitionScore());
			} else if (mutual) {
				score = Math.max(score, 0.5 * (a.repetitionScore() + b.repetitionScore()));
			} else {
				continue;
			}
			if (score < MIN_SCORE) continue;
			out.add(new CallResponseCandidate(
				a.phraseIndex(),
				b.phraseIndex(),
				score,
				alternating ? "adjacent_repeat_anchor" : "mutual_similarity"
			));
		}
		return List.copyOf(out);
	}

	public static List<CallResponseCandidate> inferFromPlanPhrases(
		@Nullable List<ChoreographyPlan.MusicalPhrasePlan> phrases
	) {
		if (phrases == null || phrases.isEmpty()) return List.of();
		List<CallResponseCandidate> out = new ArrayList<>();
		for (int i = 0; i + 1 < phrases.size(); i++) {
			ChoreographyPlan.MusicalPhrasePlan a = phrases.get(i);
			ChoreographyPlan.MusicalPhrasePlan b = phrases.get(i + 1);
			boolean responseOfCall = b.repeatAnchorPhraseIndex() == a.phraseIndex();
			if (!responseOfCall) continue;
			double score = Math.max(a.repetitionScore(), b.repetitionScore());
			if (score < MIN_SCORE) continue;
			out.add(new CallResponseCandidate(
				a.phraseIndex(),
				b.phraseIndex(),
				Math.max(0.55, score),
				"plan_repeat_anchor"
			));
		}
		return List.copyOf(out);
	}
}
