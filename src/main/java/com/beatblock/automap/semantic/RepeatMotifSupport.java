package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.automap.choreography.ChoreographyPlan;
import org.jspecify.annotations.Nullable;

/**
 * AE.2.3 Phase D: detect repeat-of-earlier-phrase and whether to intensify.
 */
public final class RepeatMotifSupport {

	private RepeatMotifSupport() {}

	public static boolean isRepeatPhrase(
		ChoreographyPlan.@Nullable MusicalStructure musical,
		double timeSeconds
	) {
		ChoreographyPlan.MusicalPhrasePlan phrase = phraseAt(musical, timeSeconds);
		return phrase != null && phrase.repeatAnchorPhraseIndex() >= 0;
	}

	public static boolean shouldIntensify(
		ChoreographyPlan.@Nullable MusicalStructure musical,
		double timeSeconds
	) {
		ChoreographyPlan.MusicalPhrasePlan phrase = phraseAt(musical, timeSeconds);
		if (phrase == null) return false;
		PhraseDevelopment development = phrase.development();
		return development == PhraseDevelopment.BUILD_UP
			|| development == PhraseDevelopment.CLIMAX;
	}

	private static ChoreographyPlan.@Nullable MusicalPhrasePlan phraseAt(
		ChoreographyPlan.@Nullable MusicalStructure musical,
		double timeSeconds
	) {
		if (musical == null || musical.phrases().isEmpty()) return null;
		for (ChoreographyPlan.MusicalPhrasePlan phrase : musical.phrases()) {
			boolean withinEnd = phrase.phraseIndex() == musical.phrases().size() - 1
				? timeSeconds <= phrase.endSeconds()
				: timeSeconds < phrase.endSeconds();
			if (timeSeconds >= phrase.startSeconds() && withinEnd) {
				return phrase;
			}
		}
		return null;
	}
}
