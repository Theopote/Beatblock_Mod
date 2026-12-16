package com.beatblock.automap.choreography;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按频段对 {@link ChoreographyPlan.MotionPhrase} 应用最小时间间隔。
 * AE.2.4: gap evaluated on final intervals (effectiveStart after Impact anticipation).
 */
final class ChoreographyMotionGapResolver {

	private ChoreographyMotionGapResolver() {}

	static List<ChoreographyPlan.MotionPhrase> resolve(
		List<ChoreographyPlan.MotionPhrase> phrases,
		double defaultMinGapSeconds
	) {
		if (phrases == null || phrases.isEmpty()) return List.of();
		double fallbackGap = Math.max(0.0, defaultMinGapSeconds);

		List<ChoreographyPlan.MotionPhrase> sorted = new ArrayList<>(phrases);
		sorted.sort(Comparator
			.comparingDouble(ChoreographyPlan.MotionPhrase::effectiveStartSeconds)
			.thenComparing(ChoreographyPlan.MotionPhrase::energy, Comparator.reverseOrder()));

		Map<String, Double> lastEndByFeature = new HashMap<>();
		List<ChoreographyPlan.MotionPhrase> accepted = new ArrayList<>(sorted.size());
		for (ChoreographyPlan.MotionPhrase phrase : sorted) {
			String featureKey = phrase.normalizedFeatureKey();
			double minGap = phrase.resolveMinGap(fallbackGap);
			double start = phrase.effectiveStartSeconds();
			double lastEnd = lastEndByFeature.getOrDefault(featureKey, -minGap - 1);
			if (start < lastEnd + minGap) {
				continue;
			}
			accepted.add(phrase);
			lastEndByFeature.put(featureKey, phrase.effectiveEndSeconds());
		}
		return accepted;
	}
}
