package com.beatblock.automap.choreography;

import com.beatblock.audio.analysis.accent.CallResponseCandidate;
import com.beatblock.audio.analysis.accent.MusicalAccentEvent;
import com.beatblock.audio.analysis.accent.MusicalAccentLabel;
import com.beatblock.automap.engine.SectionType;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 重分析时合并音乐结构：保留 {@link SectionPlanSource#USER_EDITED} 与 {@link SectionPlanSource#LOCKED} 段落，
 * 其余时间区间用最新算法结果填充；同时对齐 {@link ChoreographyPlan.MusicalStructure}
 *（beat/bar 用新分析，protected 区间内的 musical phrase 保留旧结果）。
 */
public final class ChoreographyStructureMerger {

	private ChoreographyStructureMerger() {}

	public static ChoreographyPlan merge(@Nullable ChoreographyPlan existing, ChoreographyPlan analyzed) {
		if (analyzed == null) return existing != null ? existing : ChoreographyPlan.empty();
		if (existing == null) return analyzed;

		List<ChoreographyPlan.SectionPlan> mergedSections = mergeSections(
			existing.sections(), analyzed.sections());
		ChoreographyPlan.MusicalStructure mergedMusic = mergeMusicalStructure(
			existing.musicalStructure(),
			analyzed.musicalStructure(),
			existing.sections(),
			mergedSections
		);
		ChoreographyPlan merged = new ChoreographyPlan(
			mergedSections,
			existing.stageRoles().isEmpty() ? analyzed.stageRoles() : existing.stageRoles(),
			mergeMotionPhrases(existing, analyzed, mergedSections),
			mergeCameraPhrases(existing, analyzed, mergedSections),
			mergeVfxPhrases(existing, analyzed, mergedSections),
			rebuildDensityCurve(mergedSections),
			existing.sectionEdits(),
			mergedMusic,
			mergeSpatialMotifPhrases(existing, analyzed, mergedSections),
			mergeChoreographyPhrases(existing, analyzed, mergedSections),
			mergeBuildSequences(existing, analyzed)
		);
		return ChoreographyPlanEditor.rebindSectionIndices(merged);
	}

	public static ChoreographyPlan mergeStructureOnly(@Nullable ChoreographyPlan existing, ChoreographyPlan analyzed) {
		if (analyzed == null) return existing != null ? existing : ChoreographyPlan.empty();
		if (existing == null) return analyzed;

		List<ChoreographyPlan.SectionPlan> mergedSections = mergeSections(
			existing.sections(), analyzed.sections());
		ChoreographyPlan.MusicalStructure mergedMusic = mergeMusicalStructure(
			existing.musicalStructure(),
			analyzed.musicalStructure(),
			existing.sections(),
			mergedSections
		);
		return new ChoreographyPlan(
			mergedSections,
			existing.stageRoles().isEmpty() ? analyzed.stageRoles() : existing.stageRoles(),
			existing.motionPhrases(),
			existing.cameraPhrases(),
			existing.vfxPhrases(),
			rebuildDensityCurve(mergedSections),
			existing.sectionEdits(),
			mergedMusic,
			existing.spatialMotifPhrases(),
			existing.choreographyPhrases(),
			existing.buildSequences()
		);
	}

	/**
	 * 将分析得到的 MusicalStructure 与 protected Section 对齐：
	 * <ul>
	 *   <li>beatTimes / bars：采用新分析结果，并按 {@code mergedSections} 重绑 sectionIndex</li>
	 *   <li>phrases：落在 LOCKED / USER_EDITED 区间内的保留旧短语，其余用新分析；再重绑 sectionIndex 并重建 RepeatGroup</li>
	 * </ul>
	 * 保证 {@link ChoreographyPlan#sections()} 与 {@code musicalStructure} 的 section 归属不互相矛盾。
	 */
	static ChoreographyPlan.MusicalStructure mergeMusicalStructure(
		ChoreographyPlan.@Nullable MusicalStructure existing,
		ChoreographyPlan.@Nullable MusicalStructure analyzed,
		List<ChoreographyPlan.SectionPlan> existingSections,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		ChoreographyPlan.MusicalStructure existingMusic =
			existing != null ? existing : ChoreographyPlan.MusicalStructure.empty();
		ChoreographyPlan.MusicalStructure analyzedMusic =
			analyzed != null ? analyzed : ChoreographyPlan.MusicalStructure.empty();

		if (analyzedMusic.isEmpty()) {
			return rebindMusicalStructure(existingMusic, mergedSections);
		}
		if (existingMusic.isEmpty() || !hasProtectedSection(existingSections)) {
			return rebindMusicalStructure(analyzedMusic, mergedSections);
		}

		List<ChoreographyPlan.BarPlan> bars = rebindBars(analyzedMusic.bars(), mergedSections);
		List<ChoreographyPlan.MusicalPhrasePlan> phrases = mergeMusicalPhrases(
			existingMusic.phrases(),
			analyzedMusic.phrases(),
			existingSections,
			mergedSections
		);
		Map<Integer, Integer> analyzedToMerged = phraseIndexMapByOverlap(analyzedMusic.phrases(), phrases);
		List<ChoreographyPlan.MusicalPhrasePlan> withAnchors = remapRepeatAnchors(phrases, analyzedMusic.phrases(), analyzedToMerged);
		List<ChoreographyPlan.MusicalPhrasePlan> annotated = RepeatGroupBuilder.annotateRepeatAnchors(withAnchors);
		List<ChoreographyPlan.RepeatGroup> repeats = RepeatGroupBuilder.buildFromAnnotated(annotated);
		List<CallResponseCandidate> callResponse = remapCallResponse(
			analyzedMusic.callResponseCandidates(), analyzedToMerged);
		List<MusicalAccentEvent> accents = reconcileAccents(
			analyzedMusic.accents(), annotated, mergedSections);
		return new ChoreographyPlan.MusicalStructure(
			bars, annotated, repeats, analyzedMusic.beatTimes(),
			accents, callResponse);
	}

	private static ChoreographyPlan.MusicalStructure rebindMusicalStructure(
		ChoreographyPlan.MusicalStructure structure,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		if (structure == null || structure.isEmpty()) {
			return ChoreographyPlan.MusicalStructure.empty();
		}
		List<ChoreographyPlan.BarPlan> bars = rebindBars(structure.bars(), mergedSections);
		List<ChoreographyPlan.MusicalPhrasePlan> phrases = rebindMusicalPhrases(structure.phrases(), mergedSections);
		Map<Integer, Integer> selfMap = phraseIndexMapByOverlap(structure.phrases(), phrases);
		List<ChoreographyPlan.MusicalPhrasePlan> withAnchors = remapRepeatAnchors(phrases, structure.phrases(), selfMap);
		List<ChoreographyPlan.MusicalPhrasePlan> annotated = RepeatGroupBuilder.annotateRepeatAnchors(withAnchors);
		List<ChoreographyPlan.RepeatGroup> repeats = RepeatGroupBuilder.buildFromAnnotated(annotated);
		List<CallResponseCandidate> callResponse = remapCallResponse(structure.callResponseCandidates(), selfMap);
		List<MusicalAccentEvent> accents = reconcileAccents(structure.accents(), annotated, mergedSections);
		return new ChoreographyPlan.MusicalStructure(
			bars, annotated, repeats, structure.beatTimes(),
			accents, callResponse);
	}

	/** Map prior phraseIndex → merged list index by maximum time-overlap (BB-389). */
	static Map<Integer, Integer> phraseIndexMapByOverlap(
		List<ChoreographyPlan.MusicalPhrasePlan> prior,
		List<ChoreographyPlan.MusicalPhrasePlan> merged
	) {
		Map<Integer, Integer> map = new HashMap<>();
		if (prior == null || merged == null || prior.isEmpty() || merged.isEmpty()) return map;
		for (ChoreographyPlan.MusicalPhrasePlan oldPhrase : prior) {
			if (oldPhrase == null) continue;
			int best = -1;
			double bestOverlap = 0;
			for (int i = 0; i < merged.size(); i++) {
				ChoreographyPlan.MusicalPhrasePlan neu = merged.get(i);
				double overlap = intervalOverlap(
					oldPhrase.startSeconds(), oldPhrase.endSeconds(),
					neu.startSeconds(), neu.endSeconds());
				if (overlap > bestOverlap) {
					bestOverlap = overlap;
					best = i;
				}
			}
			if (best >= 0 && bestOverlap > 1e-6) {
				map.put(oldPhrase.phraseIndex(), best);
			}
		}
		return map;
	}

	private static double intervalOverlap(double a0, double a1, double b0, double b1) {
		double start = Math.max(a0, b0);
		double end = Math.min(a1, b1);
		return Math.max(0.0, end - start);
	}

	static List<ChoreographyPlan.MusicalPhrasePlan> remapRepeatAnchors(
		List<ChoreographyPlan.MusicalPhrasePlan> merged,
		List<ChoreographyPlan.MusicalPhrasePlan> prior,
		Map<Integer, Integer> priorToMerged
	) {
		if (merged == null || merged.isEmpty()) return List.of();
		Map<Integer, Integer> byOldIndex = priorToMerged != null ? priorToMerged : Map.of();
		Map<Integer, Integer> priorAnchor = new HashMap<>();
		if (prior != null) {
			for (ChoreographyPlan.MusicalPhrasePlan p : prior) {
				if (p != null && p.repeatAnchorPhraseIndex() >= 0) {
					priorAnchor.put(p.phraseIndex(), p.repeatAnchorPhraseIndex());
				}
			}
		}
		List<ChoreographyPlan.MusicalPhrasePlan> out = new ArrayList<>(merged.size());
		for (int i = 0; i < merged.size(); i++) {
			ChoreographyPlan.MusicalPhrasePlan phrase = merged.get(i);
			int remappedAnchor = phrase.repeatAnchorPhraseIndex();
			// Prefer remapping from prior identity when available.
			for (Map.Entry<Integer, Integer> e : byOldIndex.entrySet()) {
				if (e.getValue() != i) continue;
				Integer oldAnchor = priorAnchor.get(e.getKey());
				if (oldAnchor == null) break;
				Integer newAnchor = byOldIndex.get(oldAnchor);
				remappedAnchor = newAnchor != null ? newAnchor : -1;
				break;
			}
			out.add(new ChoreographyPlan.MusicalPhrasePlan(
				phrase.startSeconds(),
				phrase.endSeconds(),
				i,
				phrase.sectionIndex(),
				phrase.repetitionScore(),
				remappedAnchor,
				phrase.development()
			));
		}
		return out;
	}

	static List<CallResponseCandidate> remapCallResponse(
		List<CallResponseCandidate> candidates,
		Map<Integer, Integer> priorToMerged
	) {
		if (candidates == null || candidates.isEmpty()) return List.of();
		if (priorToMerged == null || priorToMerged.isEmpty()) return List.of();
		List<CallResponseCandidate> out = new ArrayList<>();
		for (CallResponseCandidate c : candidates) {
			if (c == null) continue;
			Integer call = priorToMerged.get(c.callPhraseIndex());
			Integer response = priorToMerged.get(c.responsePhraseIndex());
			if (call == null || response == null || call.equals(response)) continue;
			out.add(new CallResponseCandidate(call, response, c.score(), c.rationale()));
		}
		return List.copyOf(out);
	}

	/**
	 * Keep beat/accent times; refresh PHRASE_/SECTION_ boundary labels to merged structure (BB-389).
	 */
	static List<MusicalAccentEvent> reconcileAccents(
		List<MusicalAccentEvent> analyzedAccents,
		List<ChoreographyPlan.MusicalPhrasePlan> phrases,
		List<ChoreographyPlan.SectionPlan> sections
	) {
		List<MusicalAccentEvent> out = new ArrayList<>();
		if (analyzedAccents != null) {
			for (MusicalAccentEvent accent : analyzedAccents) {
				if (accent == null) continue;
				EnumSet<MusicalAccentLabel> keep = EnumSet.noneOf(MusicalAccentLabel.class);
				for (MusicalAccentLabel label : accent.labels()) {
					if (label == MusicalAccentLabel.PHRASE_START
						|| label == MusicalAccentLabel.PHRASE_END
						|| label == MusicalAccentLabel.SECTION_START
						|| label == MusicalAccentLabel.SECTION_END) {
						continue;
					}
					keep.add(label);
				}
				if (!keep.isEmpty()) {
					out.add(new MusicalAccentEvent(
						accent.timeSeconds(), keep, accent.strength(), accent.source(), accent.confidence()));
				}
			}
		}
		if (phrases != null) {
			for (ChoreographyPlan.MusicalPhrasePlan phrase : phrases) {
				out.add(MusicalAccentEvent.of(
					phrase.startSeconds(), MusicalAccentLabel.PHRASE_START, 0.65, "merge", 0.7));
				out.add(MusicalAccentEvent.of(
					phrase.endSeconds(), MusicalAccentLabel.PHRASE_END, 0.55, "merge", 0.65));
			}
		}
		if (sections != null) {
			for (ChoreographyPlan.SectionPlan section : sections) {
				out.add(MusicalAccentEvent.of(
					section.startSeconds(), MusicalAccentLabel.SECTION_START, 0.75, "merge", 0.7));
				out.add(MusicalAccentEvent.of(
					section.endSeconds(), MusicalAccentLabel.SECTION_END, 0.6, "merge", 0.65));
			}
		}
		out.sort(Comparator.comparingDouble(MusicalAccentEvent::timeSeconds));
		return List.copyOf(out);
	}

	private static List<ChoreographyPlan.BarPlan> rebindBars(
		List<ChoreographyPlan.BarPlan> bars,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		if (bars == null || bars.isEmpty()) return List.of();
		List<ChoreographyPlan.BarPlan> out = new ArrayList<>(bars.size());
		for (ChoreographyPlan.BarPlan bar : bars) {
			double mid = (bar.startSeconds() + bar.endSeconds()) * 0.5;
			out.add(new ChoreographyPlan.BarPlan(
				bar.startSeconds(),
				bar.endSeconds(),
				bar.barIndex(),
				MusicalStructureMapper.resolveSectionIndex(mergedSections, mid)
			));
		}
		return out;
	}

	private static List<ChoreographyPlan.MusicalPhrasePlan> mergeMusicalPhrases(
		List<ChoreographyPlan.MusicalPhrasePlan> existingPhrases,
		List<ChoreographyPlan.MusicalPhrasePlan> analyzedPhrases,
		List<ChoreographyPlan.SectionPlan> existingSections,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		List<double[]> protectedRanges = protectedTimeRanges(existingSections);
		List<ChoreographyPlan.MusicalPhrasePlan> merged = new ArrayList<>();
		for (ChoreographyPlan.MusicalPhrasePlan phrase : existingPhrases) {
			if (phraseMidInProtectedRange(phrase, protectedRanges)) {
				merged.add(phrase);
			}
		}
		for (ChoreographyPlan.MusicalPhrasePlan phrase : analyzedPhrases) {
			if (!phraseMidInProtectedRange(phrase, protectedRanges)) {
				merged.add(phrase);
			}
		}
		merged.sort(Comparator.comparingDouble(ChoreographyPlan.MusicalPhrasePlan::startSeconds));
		return reindexAndRebindMusicalPhrases(merged, mergedSections);
	}

	private static List<ChoreographyPlan.MusicalPhrasePlan> rebindMusicalPhrases(
		List<ChoreographyPlan.MusicalPhrasePlan> phrases,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		if (phrases == null || phrases.isEmpty()) return List.of();
		return reindexAndRebindMusicalPhrases(phrases, mergedSections);
	}

	private static List<ChoreographyPlan.MusicalPhrasePlan> reindexAndRebindMusicalPhrases(
		List<ChoreographyPlan.MusicalPhrasePlan> phrases,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		List<ChoreographyPlan.MusicalPhrasePlan> out = new ArrayList<>(phrases.size());
		for (int i = 0; i < phrases.size(); i++) {
			ChoreographyPlan.MusicalPhrasePlan phrase = phrases.get(i);
			double mid = (phrase.startSeconds() + phrase.endSeconds()) * 0.5;
			out.add(new ChoreographyPlan.MusicalPhrasePlan(
				phrase.startSeconds(),
				phrase.endSeconds(),
				i,
				MusicalStructureMapper.resolveSectionIndex(mergedSections, mid),
				phrase.repetitionScore(),
				-1,
				phrase.development()
			));
		}
		return out;
	}

	private static boolean phraseMidInProtectedRange(
		ChoreographyPlan.MusicalPhrasePlan phrase,
		List<double[]> protectedRanges
	) {
		double mid = (phrase.startSeconds() + phrase.endSeconds()) * 0.5;
		return timeInProtectedRange(mid, protectedRanges);
	}

	static List<ChoreographyPlan.SectionPlan> mergeSections(
		List<ChoreographyPlan.SectionPlan> existing,
		List<ChoreographyPlan.SectionPlan> analyzed
	) {
		if (analyzed == null || analyzed.isEmpty()) {
			return existing != null ? List.copyOf(existing) : List.of();
		}
		if (existing == null || existing.isEmpty()) {
			return List.copyOf(analyzed);
		}

		List<ChoreographyPlan.SectionPlan> preserved = existing.stream()
			.filter(ChoreographyPlan.SectionPlan::isProtected)
			.sorted(Comparator.comparingDouble(ChoreographyPlan.SectionPlan::startSeconds))
			.toList();
		if (preserved.isEmpty()) {
			return List.copyOf(analyzed);
		}

		double timelineEnd = Math.max(maxEnd(existing), maxEnd(analyzed));
		List<ChoreographyPlan.SectionPlan> merged = new ArrayList<>();
		double cursor = 0.0;
		for (ChoreographyPlan.SectionPlan protectedSection : preserved) {
			appendAnalyzedInRange(merged, analyzed, cursor, protectedSection.startSeconds());
			merged.add(protectedSection);
			cursor = Math.max(cursor, protectedSection.endSeconds());
		}
		appendAnalyzedInRange(merged, analyzed, cursor, timelineEnd);
		return normalize(merged);
	}

	private static void appendAnalyzedInRange(
		List<ChoreographyPlan.SectionPlan> out,
		List<ChoreographyPlan.SectionPlan> analyzed,
		double rangeStart,
		double rangeEnd
	) {
		if (rangeEnd - rangeStart < ChoreographyPlanEditor.MIN_SECTION_DURATION_SECONDS) return;
		for (ChoreographyPlan.SectionPlan section : analyzed) {
			double clipStart = Math.max(rangeStart, section.startSeconds());
			double clipEnd = Math.min(rangeEnd, section.endSeconds());
			if (clipEnd - clipStart < ChoreographyPlanEditor.MIN_SECTION_DURATION_SECONDS) continue;
			out.add(new ChoreographyPlan.SectionPlan(
				clipStart,
				clipEnd,
				section.sectionType(),
				section.label(),
				section.confidence(),
				SectionPlanSource.ANALYZED
			));
		}
	}

	private static List<ChoreographyPlan.SectionPlan> normalize(List<ChoreographyPlan.SectionPlan> sections) {
		if (sections.isEmpty()) return List.of();
		List<ChoreographyPlan.SectionPlan> sorted = new ArrayList<>(sections);
		sorted.sort(Comparator.comparingDouble(ChoreographyPlan.SectionPlan::startSeconds));
		List<ChoreographyPlan.SectionPlan> out = new ArrayList<>();
		for (ChoreographyPlan.SectionPlan section : sorted) {
			if (section.endSeconds() - section.startSeconds() < ChoreographyPlanEditor.MIN_SECTION_DURATION_SECONDS) {
				continue;
			}
			if (!out.isEmpty()) {
				ChoreographyPlan.SectionPlan last = out.getLast();
				if (sectionsOverlap(last, section)) {
					if (last.isProtected() && !section.isProtected()) continue;
					if (!last.isProtected() && section.isProtected()) {
						out.set(out.size() - 1, section);
						continue;
					}
					if (last.isProtected() && section.isProtected()) continue;
				}
			}
			out.add(section);
		}
		return List.copyOf(out);
	}

	private static boolean sectionsOverlap(
		ChoreographyPlan.SectionPlan left,
		ChoreographyPlan.SectionPlan right
	) {
		return left.startSeconds() < right.endSeconds() && right.startSeconds() < left.endSeconds();
	}

	private static double maxEnd(List<ChoreographyPlan.SectionPlan> sections) {
		double max = 0.0;
		for (ChoreographyPlan.SectionPlan section : sections) {
			max = Math.max(max, section.endSeconds());
		}
		return max;
	}

	private static List<ChoreographyPlan.MotionPhrase> mergeMotionPhrases(
		ChoreographyPlan existing,
		ChoreographyPlan analyzed,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		return mergePhrases(
			existing.sections(),
			existing.motionPhrases(),
			analyzed.motionPhrases(),
			ChoreographyPlan.MotionPhrase::sectionIndex,
			ChoreographyPlan.MotionPhrase::timeSeconds
		);
	}

	private static List<ChoreographyPlan.CameraPhrase> mergeCameraPhrases(
		ChoreographyPlan existing,
		ChoreographyPlan analyzed,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		return mergePhrases(
			existing.sections(),
			existing.cameraPhrases(),
			analyzed.cameraPhrases(),
			ChoreographyPlan.CameraPhrase::sectionIndex,
			ChoreographyPlan.CameraPhrase::timeSeconds
		);
	}

	private static List<ChoreographyVfx> mergeVfxPhrases(
		ChoreographyPlan existing,
		ChoreographyPlan analyzed,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		return mergePhrases(
			existing.sections(),
			existing.vfxPhrases(),
			analyzed.vfxPhrases(),
			ChoreographyVfx::sectionIndex,
			ChoreographyVfx::timeSeconds
		);
	}

	private static List<SpatialMotifPhrase> mergeSpatialMotifPhrases(
		ChoreographyPlan existing,
		ChoreographyPlan analyzed,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		return mergePhrases(
			existing.sections(),
			existing.spatialMotifPhrases(),
			analyzed.spatialMotifPhrases(),
			SpatialMotifPhrase::sectionIndex,
			SpatialMotifPhrase::timeSeconds
		);
	}

	private static List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> mergeChoreographyPhrases(
		ChoreographyPlan existing,
		ChoreographyPlan analyzed,
		List<ChoreographyPlan.SectionPlan> mergedSections
	) {
		return mergeGrammarPhrasesBySection(
			existing.sections(),
			existing.choreographyPhrases(),
			analyzed.sections(),
			analyzed.choreographyPhrases()
		);
	}

	/**
	 * Build 序列按起止时间做 protected 合并：无 protected 段落时采用 analyzed。
	 */
	static List<BuildSequencePlan> mergeBuildSequences(
		ChoreographyPlan existing,
		ChoreographyPlan analyzed
	) {
		List<BuildSequencePlan> existingSeq =
			existing != null ? existing.buildSequences() : List.of();
		List<BuildSequencePlan> analyzedSeq =
			analyzed != null ? analyzed.buildSequences() : List.of();
		List<ChoreographyPlan.SectionPlan> sections =
			existing != null ? existing.sections() : List.of();
		if (!hasProtectedSection(sections)) {
			return List.copyOf(analyzedSeq);
		}
		List<double[]> protectedRanges = protectedTimeRanges(sections);
		List<BuildSequencePlan> merged = new ArrayList<>();
			for (BuildSequencePlan sequence : existingSeq) {
				if (sequence != null && overlapsProtectedRange(
					sequence.startSeconds(), sequence.endSeconds(), protectedRanges)) {
					merged.add(sequence);
				}
			}
			for (BuildSequencePlan sequence : analyzedSeq) {
				if (sequence != null && !overlapsProtectedRange(
					sequence.startSeconds(), sequence.endSeconds(), protectedRanges)) {
					merged.add(sequence);
				}
			}
			return List.copyOf(merged);
		}

	/**
	 * Grammar Phrase 没有单点时间，不能用 fake {@code 0.0s} 做 protected 判断。
	 * 按 {@code sectionIndex}：保留落在 existing protected section 的旧短语；
	 * 丢弃其 analyzed section 与 protected 时间区间重叠的新短语。
	 */
	static List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> mergeGrammarPhrasesBySection(
		List<ChoreographyPlan.SectionPlan> existingSections,
		List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> existingPhrases,
		List<ChoreographyPlan.SectionPlan> analyzedSections,
		List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> analyzedPhrases
	) {
		List<ChoreographyPlan.SectionPlan> existing =
			existingSections != null ? existingSections : List.of();
		List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> keepExisting =
			existingPhrases != null ? existingPhrases : List.of();
		List<ChoreographyPlan.SectionPlan> analyzed =
			analyzedSections != null ? analyzedSections : List.of();
		List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> keepAnalyzed =
			analyzedPhrases != null ? analyzedPhrases : List.of();

		if (!hasProtectedSection(existing)) {
			return List.copyOf(keepAnalyzed);
		}

		List<double[]> protectedRanges = protectedTimeRanges(existing);
		List<com.beatblock.automap.choreography.grammar.ChoreographyPhrase> merged = new ArrayList<>();
		for (com.beatblock.automap.choreography.grammar.ChoreographyPhrase phrase : keepExisting) {
			if (phraseInProtectedSection(
				phrase, existing, com.beatblock.automap.choreography.grammar.ChoreographyPhrase::sectionIndex
			)) {
				merged.add(phrase);
			}
		}
		for (com.beatblock.automap.choreography.grammar.ChoreographyPhrase phrase : keepAnalyzed) {
			if (!analyzedGrammarPhraseConflictsWithProtected(phrase, analyzed, protectedRanges)) {
				merged.add(phrase);
			}
		}
		return List.copyOf(merged);
	}

	private static boolean analyzedGrammarPhraseConflictsWithProtected(
		com.beatblock.automap.choreography.grammar.ChoreographyPhrase phrase,
		List<ChoreographyPlan.SectionPlan> analyzedSections,
		List<double[]> protectedRanges
	) {
		int index = phrase.sectionIndex();
		if (index < 0 || index >= analyzedSections.size()) {
			return false;
		}
		ChoreographyPlan.SectionPlan section = analyzedSections.get(index);
		return section != null && sectionOverlapsProtectedRange(section, protectedRanges);
	}

	private static boolean sectionOverlapsProtectedRange(
		ChoreographyPlan.SectionPlan section,
		List<double[]> protectedRanges
	) {
		for (double[] range : protectedRanges) {
			if (section.startSeconds() < range[1] && range[0] < section.endSeconds()) {
				return true;
			}
		}
		return false;
	}

	private static <T> List<T> mergePhrases(
		List<ChoreographyPlan.SectionPlan> existingSections,
		List<T> existingPhrases,
		List<T> analyzedPhrases,
		java.util.function.ToIntFunction<T> sectionIndexFn,
		java.util.function.ToDoubleFunction<T> timeFn
	) {
		List<ChoreographyPlan.SectionPlan> sections = existingSections != null ? existingSections : List.of();
		List<T> existing = existingPhrases != null ? existingPhrases : List.of();
		List<T> analyzed = analyzedPhrases != null ? analyzedPhrases : List.of();
		if (!hasProtectedSection(sections)) {
			return List.copyOf(analyzed);
		}

		List<double[]> protectedRanges = protectedTimeRanges(sections);
		List<T> merged = new ArrayList<>();
		for (T phrase : existing) {
			if (phraseInProtectedSection(phrase, sections, sectionIndexFn)) {
				merged.add(phrase);
			}
		}
		for (T phrase : analyzed) {
			if (!timeInProtectedRange(timeFn.applyAsDouble(phrase), protectedRanges)) {
				merged.add(phrase);
			}
		}
		return List.copyOf(merged);
	}

	private static boolean hasProtectedSection(List<ChoreographyPlan.SectionPlan> sections) {
		for (ChoreographyPlan.SectionPlan section : sections) {
			if (section != null && section.isProtected()) return true;
		}
		return false;
	}

	private static List<double[]> protectedTimeRanges(List<ChoreographyPlan.SectionPlan> sections) {
		List<double[]> ranges = new ArrayList<>();
		for (ChoreographyPlan.SectionPlan section : sections) {
			if (section != null && section.isProtected()) {
				ranges.add(new double[] { section.startSeconds(), section.endSeconds() });
			}
		}
		return ranges;
	}

	private static <T> boolean phraseInProtectedSection(
		T phrase,
		List<ChoreographyPlan.SectionPlan> sections,
		java.util.function.ToIntFunction<T> sectionIndexFn
	) {
		int index = sectionIndexFn.applyAsInt(phrase);
		if (index < 0 || index >= sections.size()) return false;
		ChoreographyPlan.SectionPlan section = sections.get(index);
		return section != null && section.isProtected();
	}

		private static boolean timeInProtectedRange(double timeSeconds, List<double[]> protectedRanges) {
			for (double[] range : protectedRanges) {
				if (timeSeconds >= range[0] && timeSeconds < range[1]) {
					return true;
				}
			}
			return false;
		}

		/** BuildSequence 是时间窗：与 protected 区间有交集即受保护。 */
		static boolean overlapsProtectedRange(double startSeconds, double endSeconds, List<double[]> protectedRanges) {
			if (protectedRanges == null || protectedRanges.isEmpty()) {
				return false;
			}
			double start = Math.min(startSeconds, endSeconds);
			double end = Math.max(startSeconds, endSeconds);
			for (double[] range : protectedRanges) {
				if (start < range[1] && end > range[0]) {
					return true;
				}
			}
			return false;
		}

		private static DensityCurve rebuildDensityCurve(List<ChoreographyPlan.SectionPlan> sections) {
		if (sections.isEmpty()) return DensityCurve.uniform(1.0);
		List<DensityCurve.Point> points = new ArrayList<>();
		for (ChoreographyPlan.SectionPlan section : sections) {
			double density = ChoreographyBudget.sectionVisualDensity(section.sectionType());
			points.add(new DensityCurve.Point(section.startSeconds(), density));
		}
		return DensityCurve.ofPoints(points);
	}
}
