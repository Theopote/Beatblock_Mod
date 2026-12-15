package com.beatblock.automap.choreography;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.accent.CallResponseCandidate;
import com.beatblock.audio.analysis.accent.CallResponseInferrer;
import com.beatblock.audio.analysis.accent.MusicalAccentAnalyzer;
import com.beatblock.audio.analysis.accent.MusicalAccentEvent;
import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.audio.analysis.accent.PhraseDevelopmentClassifier;
import com.beatblock.audio.analysis.structure.BarGridBuilder;
import com.beatblock.audio.analysis.structure.MusicStructure;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps {@link MusicStructure} analysis output into {@link ChoreographyPlan.MusicalStructure}.
 */
public final class MusicalStructureMapper {

	private MusicalStructureMapper() {}

	public static ChoreographyPlan.MusicalStructure fromAnalysis(
		MusicStructure structure,
		List<ChoreographyPlan.SectionPlan> sectionPlans
	) {
		return fromAnalysis(structure, sectionPlans, null);
	}

	public static ChoreographyPlan.MusicalStructure fromAnalysis(
		MusicStructure structure,
		List<ChoreographyPlan.SectionPlan> sectionPlans,
		@Nullable AudioFeatureTimeline timeline
	) {
		if (structure == null) {
			return ChoreographyPlan.MusicalStructure.empty();
		}
		List<MusicalAccentEvent> accents = MusicalAccentAnalyzer.analyze(structure, timeline);
		List<ChoreographyPlan.BarPlan> bars = toBarPlans(structure.bars(), sectionPlans);
		List<ChoreographyPlan.MusicalPhrasePlan> rawPhrases =
			toPhrasePlans(structure.phrases(), sectionPlans, structure, timeline, accents);
		List<ChoreographyPlan.MusicalPhrasePlan> phrases = RepeatGroupBuilder.annotateRepeatAnchors(rawPhrases);
		List<ChoreographyPlan.RepeatGroup> repeats = RepeatGroupBuilder.buildFromAnnotated(phrases);
		List<CallResponseCandidate> callResponse = CallResponseInferrer.infer(structure);
		if (callResponse.isEmpty()) {
			callResponse = CallResponseInferrer.inferFromPlanPhrases(phrases);
		}
		return new ChoreographyPlan.MusicalStructure(
			bars, phrases, repeats, structure.beatTimes(), accents, callResponse);
	}

	private static List<ChoreographyPlan.BarPlan> toBarPlans(
		List<BarGridBuilder.BarSpan> bars,
		List<ChoreographyPlan.SectionPlan> sectionPlans
	) {
		if (bars == null || bars.isEmpty()) return List.of();
		List<ChoreographyPlan.BarPlan> out = new ArrayList<>(bars.size());
		for (BarGridBuilder.BarSpan bar : bars) {
			double mid = (bar.startSeconds() + bar.endSeconds()) * 0.5;
			out.add(new ChoreographyPlan.BarPlan(
				bar.startSeconds(),
				bar.endSeconds(),
				bar.barIndex(),
				resolveSectionIndex(sectionPlans, mid)
			));
		}
		return out;
	}

	private static List<ChoreographyPlan.MusicalPhrasePlan> toPhrasePlans(
		List<MusicStructure.PhraseSpan> phrases,
		List<ChoreographyPlan.SectionPlan> sectionPlans,
		MusicStructure structure,
		@Nullable AudioFeatureTimeline timeline,
		List<MusicalAccentEvent> accents
	) {
		if (phrases == null || phrases.isEmpty()) return List.of();
		List<ChoreographyPlan.MusicalPhrasePlan> out = new ArrayList<>(phrases.size());
		for (MusicStructure.PhraseSpan phrase : phrases) {
			double mid = (phrase.startSeconds() + phrase.endSeconds()) * 0.5;
			int matchAnchor = phrase.matchPriorPhraseIndex();
			if (matchAnchor >= phrase.phraseIndex()) {
				matchAnchor = -1;
			}
			PhraseDevelopment development = PhraseDevelopmentClassifier.classify(
				phrase, structure, timeline, accents);
			out.add(new ChoreographyPlan.MusicalPhrasePlan(
				phrase.startSeconds(),
				phrase.endSeconds(),
				phrase.phraseIndex(),
				resolveSectionIndex(sectionPlans, mid),
				phrase.repetitionScore(),
				matchAnchor,
				development
			));
		}
		return out;
	}

	public static int resolveSectionIndex(List<ChoreographyPlan.SectionPlan> sections, double timeSeconds) {
		for (int i = 0; i < sections.size(); i++) {
			ChoreographyPlan.SectionPlan section = sections.get(i);
			boolean withinEnd = i == sections.size() - 1
				? timeSeconds <= section.endSeconds()
				: timeSeconds < section.endSeconds();
			if (timeSeconds >= section.startSeconds() && withinEnd) {
				return i;
			}
		}
		return -1;
	}
}
