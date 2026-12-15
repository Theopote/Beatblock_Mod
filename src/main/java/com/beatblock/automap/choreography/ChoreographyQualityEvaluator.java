package com.beatblock.automap.choreography;

import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.Track;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Automated Choreography Quality Metrics evaluator for {@link ChoreographyPlan} and its compiled {@link Timeline}.
 * <p>
 * Quantifies five aesthetic/structural dimensions to support Showcase regression gates and
 * iterative tuning of {@link ChoreographyBudgetEnforcer} and {@code PerformancePlanShaper}:
 * <ol>
 *   <li>Breathing / whitespace ratio (fraction of timeline with visual rest)</li>
 *   <li>Consecutive spatial motif repetition rate &amp; distinct motif count</li>
 *   <li>Hero scarcity (hero count, hero ratio, max heroes in any single section)</li>
 *   <li>Energy-to-density correlation across sections</li>
 *   <li>Camera shot minimum &amp; average hold duration</li>
 * </ol>
 */
public final class ChoreographyQualityEvaluator {

	private static final double WHITESPACE_BUCKET_SECONDS = 0.5;

	public record Thresholds(
		double minWhitespaceRatio,
		double maxWhitespaceRatio,
		double maxConsecutiveMotifRepeatRate,
		int minDistinctMotifs,
		double maxHeroRatio,
		int maxHeroesPerSection,
		double minEnergyDensityCorrelation,
		double minCameraHoldSeconds,
		double minOverallScore
	) {
		/** Baseline thresholds calibrated for Creator Alpha Showcase regression gating. */
		public static final Thresholds SHOWCASE_DEFAULT = new Thresholds(
			0.05,
			0.92,
			0.65,
			4,
			0.45,
			4,
			-0.25,
			1.5,
			60.0
		);
	}

	public record QualityReport(
		double totalDurationSeconds,
		int sectionCount,
		int phraseCount,
		int distinctMotifCount,
		double whitespaceRatio,
		double consecutiveMotifRepeatRate,
		int heroCount,
		double heroRatio,
		int maxHeroesInSingleSection,
		double energyDensityCorrelation,
		int cameraShotCount,
		double minCameraHoldSeconds,
		double avgCameraHoldSeconds,
		double overallScore
	) {
		public List<String> violations(Thresholds thresholds) {
			List<String> issues = new ArrayList<>();
			if (whitespaceRatio < thresholds.minWhitespaceRatio()) {
				issues.add(String.format(Locale.ROOT, "whitespaceRatio %.3f < min %.3f",
					whitespaceRatio, thresholds.minWhitespaceRatio()));
			}
			if (whitespaceRatio > thresholds.maxWhitespaceRatio()) {
				issues.add(String.format(Locale.ROOT, "whitespaceRatio %.3f > max %.3f",
					whitespaceRatio, thresholds.maxWhitespaceRatio()));
			}
			if (consecutiveMotifRepeatRate > thresholds.maxConsecutiveMotifRepeatRate()) {
				issues.add(String.format(Locale.ROOT, "consecutiveMotifRepeatRate %.3f > max %.3f",
					consecutiveMotifRepeatRate, thresholds.maxConsecutiveMotifRepeatRate()));
			}
			if (distinctMotifCount < thresholds.minDistinctMotifs()) {
				issues.add(String.format(Locale.ROOT, "distinctMotifCount %d < min %d",
					distinctMotifCount, thresholds.minDistinctMotifs()));
			}
			if (heroRatio > thresholds.maxHeroRatio()) {
				issues.add(String.format(Locale.ROOT, "heroRatio %.3f > max %.3f",
					heroRatio, thresholds.maxHeroRatio()));
			}
			if (maxHeroesInSingleSection > thresholds.maxHeroesPerSection()) {
				issues.add(String.format(Locale.ROOT, "maxHeroesInSingleSection %d > max %d",
					maxHeroesInSingleSection, thresholds.maxHeroesPerSection()));
			}
			if (sectionCount >= 2 && energyDensityCorrelation < thresholds.minEnergyDensityCorrelation()) {
				issues.add(String.format(Locale.ROOT, "energyDensityCorrelation %.3f < min %.3f",
					energyDensityCorrelation, thresholds.minEnergyDensityCorrelation()));
			}
			if (cameraShotCount >= 2 && minCameraHoldSeconds < thresholds.minCameraHoldSeconds()) {
				issues.add(String.format(Locale.ROOT, "minCameraHoldSeconds %.2fs < min %.2fs",
					minCameraHoldSeconds, thresholds.minCameraHoldSeconds()));
			}
			if (overallScore < thresholds.minOverallScore()) {
				issues.add(String.format(Locale.ROOT, "overallScore %.1f < min %.1f",
					overallScore, thresholds.minOverallScore()));
			}
			return List.copyOf(issues);
		}

		public boolean passes(Thresholds thresholds) {
			return violations(thresholds).isEmpty();
		}

		public String formatReport() {
			return String.format(
				Locale.ROOT,
				"ChoreographyQualityReport{duration=%.1fs, sections=%d, phrases=%d, motifs=%d, "
					+ "whitespace=%.1f%%, repeatRate=%.1f%%, heroes=%d (%.1f%%, maxPerSec=%d), "
					+ "energyCorr=%.2f, camShots=%d (minHold=%.2fs, avgHold=%.2fs), score=%.1f/100}",
				totalDurationSeconds,
				sectionCount,
				phraseCount,
				distinctMotifCount,
				whitespaceRatio * 100.0,
				consecutiveMotifRepeatRate * 100.0,
				heroCount,
				heroRatio * 100.0,
				maxHeroesInSingleSection,
				energyDensityCorrelation,
				cameraShotCount,
				minCameraHoldSeconds,
				avgCameraHoldSeconds,
				overallScore
			);
		}
	}

	private ChoreographyQualityEvaluator() {}

	public static QualityReport evaluate(@Nullable ChoreographyPlan plan, @Nullable Timeline timeline) {
		ChoreographyPlan safePlan = plan != null ? plan : ChoreographyPlan.empty();
		double totalDuration = resolveTotalDuration(safePlan, timeline);

		List<ChoreographyPhrase> phrases = new ArrayList<>(safePlan.choreographyPhrases());
		phrases.sort(Comparator.comparingInt(ChoreographyPhrase::sectionIndex));

		Set<SpatialMotifId> distinctMotifs = EnumSet.noneOf(SpatialMotifId.class);
		int repeatPairs = 0;
		int heroCount = 0;
		Map<Integer, Integer> heroesPerSection = new HashMap<>();
		SpatialMotifId prevMotif = null;

		for (ChoreographyPhrase phrase : phrases) {
			SpatialMotifId motif = phrase.spatial().resolvedPattern();
			if (motif != null) {
				distinctMotifs.add(motif);
				if (prevMotif == motif) {
					repeatPairs++;
				}
				prevMotif = motif;
			}
			if (phrase.isHero()) {
				heroCount++;
				heroesPerSection.merge(phrase.sectionIndex(), 1, Integer::sum);
			}
		}

		int phraseCount = phrases.size();
		double repeatRate = phraseCount > 1 ? (double) repeatPairs / (phraseCount - 1) : 0.0;
		double heroRatio = phraseCount > 0 ? (double) heroCount / phraseCount : 0.0;
		int maxHeroesInSection = 0;
		for (int count : heroesPerSection.values()) {
			if (count > maxHeroesInSection) {
				maxHeroesInSection = count;
			}
		}

		double whitespaceRatio = computeWhitespaceRatio(safePlan, timeline, totalDuration);
		double energyCorr = computeEnergyDensityCorrelation(safePlan, timeline);
		CameraHoldMetrics cameraMetrics = computeCameraHoldMetrics(safePlan, timeline);
		double score = computeOverallScore(
			whitespaceRatio,
			repeatRate,
			distinctMotifs.size(),
			heroRatio,
			energyCorr,
			cameraMetrics.shotCount(),
			cameraMetrics.minHoldSeconds(),
			safePlan.sections().size()
		);

		return new QualityReport(
			totalDuration,
			safePlan.sections().size(),
			phraseCount,
			distinctMotifs.size(),
			whitespaceRatio,
			repeatRate,
			heroCount,
			heroRatio,
			maxHeroesInSection,
			energyCorr,
			cameraMetrics.shotCount(),
			cameraMetrics.minHoldSeconds(),
			cameraMetrics.avgHoldSeconds(),
			score
		);
	}

	private static double resolveTotalDuration(ChoreographyPlan plan, @Nullable Timeline timeline) {
		double maxEnd = 0.0;
		for (ChoreographyPlan.SectionPlan section : plan.sections()) {
			maxEnd = Math.max(maxEnd, section.endSeconds());
		}
		for (ChoreographyPlan.MotionPhrase motion : plan.motionPhrases()) {
			maxEnd = Math.max(maxEnd, motion.timeSeconds() + motion.durationSeconds());
		}
		if (timeline != null && timeline.getDurationSeconds() > 0.0) {
			maxEnd = Math.max(maxEnd, timeline.getDurationSeconds());
		}
		return maxEnd;
	}

	private static double computeWhitespaceRatio(
		ChoreographyPlan plan,
		@Nullable Timeline timeline,
		double totalDuration
	) {
		if (totalDuration <= 0.0) {
			return 1.0;
		}
		int bucketCount = Math.max(1, (int) Math.ceil(totalDuration / WHITESPACE_BUCKET_SECONDS));
		boolean[] occupied = new boolean[bucketCount];
		boolean usedTimelineEvents = false;

		if (timeline != null) {
			List<TimelineAnimationEvent> events = timeline.getAutoAnimationEvents();
			if (!events.isEmpty()) {
				usedTimelineEvents = true;
				for (TimelineAnimationEvent ev : events) {
					markInterval(occupied, ev.getTimeSeconds(), ev.getTimeSeconds() + Math.max(0.1, ev.getDurationSeconds()));
				}
			}
		}

		if (!usedTimelineEvents) {
			for (ChoreographyPlan.MotionPhrase motion : plan.motionPhrases()) {
				markInterval(occupied, motion.timeSeconds(), motion.timeSeconds() + motion.durationSeconds());
			}
			List<ChoreographyPlan.SectionPlan> sections = plan.sections();
			for (ChoreographyPhrase phrase : plan.choreographyPhrases()) {
				int secIdx = phrase.sectionIndex();
				if (secIdx >= 0 && secIdx < sections.size()) {
					ChoreographyPlan.SectionPlan sec = sections.get(secIdx);
					double mid = (sec.startSeconds() + sec.endSeconds()) * 0.5;
					markInterval(occupied, sec.startSeconds(), Math.max(sec.startSeconds() + 0.5, mid));
				}
			}
		}

		int empty = 0;
		for (boolean b : occupied) {
			if (!b) empty++;
		}
		return (double) empty / bucketCount;
	}

	private static void markInterval(boolean[] occupied, double startSeconds, double endSeconds) {
		int startIdx = Math.max(0, (int) Math.floor(startSeconds / WHITESPACE_BUCKET_SECONDS));
		int endIdx = Math.min(occupied.length - 1, (int) Math.floor(Math.max(startSeconds, endSeconds) / WHITESPACE_BUCKET_SECONDS));
		for (int i = startIdx; i <= endIdx; i++) {
			occupied[i] = true;
		}
	}

	private static double computeEnergyDensityCorrelation(ChoreographyPlan plan, @Nullable Timeline timeline) {
		List<ChoreographyPlan.SectionPlan> sections = plan.sections();
		if (sections.size() < 2) {
			return 0.0;
		}
		double[] expectedEnergy = new double[sections.size()];
		double[] actualDensity = new double[sections.size()];

		List<TimelineAnimationEvent> compiledEvents = timeline != null ? timeline.getAutoAnimationEvents() : List.of();
		boolean useCompiled = !compiledEvents.isEmpty();

		for (int i = 0; i < sections.size(); i++) {
			ChoreographyPlan.SectionPlan section = sections.get(i);
			double dur = Math.max(0.5, section.durationSeconds());
			expectedEnergy[i] = sectionEnergyWeight(section.sectionType());

			double intensity = 0.0;
			if (useCompiled) {
				for (TimelineAnimationEvent ev : compiledEvents) {
					double t = ev.getTimeSeconds();
					if (t >= section.startSeconds() && t < section.endSeconds()) {
						intensity += Math.max(0.1, ev.getEnergy());
					}
				}
			} else {
				for (ChoreographyPlan.MotionPhrase motion : plan.motionPhrases()) {
					if (motion.timeSeconds() >= section.startSeconds() && motion.timeSeconds() < section.endSeconds()) {
						intensity += Math.max(0.1, motion.energy());
					}
				}
				for (ChoreographyPhrase phrase : plan.choreographyPhrases()) {
					if (phrase.sectionIndex() == i) {
						intensity += phrase.isHero() ? 2.5 : 1.5;
					}
				}
			}
			actualDensity[i] = intensity / dur;
		}

		return pearsonCorrelation(expectedEnergy, actualDensity);
	}

	private static double sectionEnergyWeight(SectionType type) {
		return switch (type) {
			case INTRO, OUTRO -> 0.25;
			case BREAK -> 0.30;
			case VERSE -> 0.50;
			case BRIDGE -> 0.60;
			case PRE_CHORUS -> 0.72;
			case BUILD -> 0.80;
			case CHORUS -> 0.92;
			case DROP -> 1.00;
			case UNKNOWN -> 0.40;
		};
	}

	private static double pearsonCorrelation(double[] xs, double[] ys) {
		int n = Math.min(xs.length, ys.length);
		if (n < 2) {
			return 0.0;
		}
		double meanX = 0.0;
		double meanY = 0.0;
		for (int i = 0; i < n; i++) {
			meanX += xs[i];
			meanY += ys[i];
		}
		meanX /= n;
		meanY /= n;

		double num = 0.0;
		double denX = 0.0;
		double denY = 0.0;
		for (int i = 0; i < n; i++) {
			double dx = xs[i] - meanX;
			double dy = ys[i] - meanY;
			num += dx * dy;
			denX += dx * dx;
			denY += dy * dy;
		}
		double den = Math.sqrt(denX * denY);
		if (den <= 1e-9) {
			return 0.0;
		}
		return Math.max(-1.0, Math.min(1.0, num / den));
	}

	private record CameraHoldMetrics(int shotCount, double minHoldSeconds, double avgHoldSeconds) {}

	private static CameraHoldMetrics computeCameraHoldMetrics(ChoreographyPlan plan, @Nullable Timeline timeline) {
		List<Double> holds = new ArrayList<>();

		if (timeline != null) {
			Track camTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
			if (camTrack != null && !camTrack.getClips().isEmpty()) {
				for (Clip clip : camTrack.getClips()) {
					double dur = clip.getEndTimeSeconds() - clip.getStartTimeSeconds();
					if (dur > 0.0) {
						holds.add(dur);
					}
				}
			}
		}

		if (holds.isEmpty() && !plan.cameraPhrases().isEmpty()) {
			List<ChoreographyPlan.CameraPhrase> sorted = new ArrayList<>(plan.cameraPhrases());
			sorted.sort(Comparator.comparingDouble(ChoreographyPlan.CameraPhrase::timeSeconds));
			for (int i = 0; i < sorted.size(); i++) {
				double dur = sorted.get(i).durationSeconds();
				if (i + 1 < sorted.size()) {
					double gap = sorted.get(i + 1).timeSeconds() - sorted.get(i).timeSeconds();
					if (gap > 0.0) {
						dur = Math.min(dur, gap);
					}
				}
				holds.add(Math.max(0.0, dur));
			}
		}

		if (holds.isEmpty()) {
			return new CameraHoldMetrics(0, 0.0, 0.0);
		}
		double min = Double.POSITIVE_INFINITY;
		double sum = 0.0;
		for (double h : holds) {
			if (h < min) min = h;
			sum += h;
		}
		return new CameraHoldMetrics(holds.size(), min, sum / holds.size());
	}

	private static double computeOverallScore(
		double whitespaceRatio,
		double repeatRate,
		int distinctMotifCount,
		double heroRatio,
		double energyCorr,
		int cameraShotCount,
		double minCameraHoldSeconds,
		int sectionCount
	) {
		// 5 equally weighted 20-point dimensions -> 0..100
		double whitespaceScore;
		if (whitespaceRatio >= 0.15 && whitespaceRatio <= 0.65) {
			whitespaceScore = 20.0;
		} else if (whitespaceRatio < 0.15) {
			whitespaceScore = 20.0 * (whitespaceRatio / 0.15);
		} else {
			whitespaceScore = 20.0 * Math.max(0.0, (1.0 - whitespaceRatio) / 0.35);
		}

		double varietyScore = Math.min(10.0, distinctMotifCount * 2.5)
			+ 10.0 * Math.max(0.0, 1.0 - repeatRate);

		double heroScore;
		if (heroRatio <= 0.0) {
			heroScore = 10.0;
		} else if (heroRatio <= 0.25) {
			heroScore = 20.0;
		} else {
			heroScore = 20.0 * Math.max(0.0, 1.0 - (heroRatio - 0.25) / 0.50);
		}

		double energyScore = sectionCount < 2
			? 14.0
			: 20.0 * Math.max(0.0, Math.min(1.0, (energyCorr + 0.2) / 1.0));

		double cameraScore = cameraShotCount == 0
			? 10.0
			: 20.0 * Math.max(0.0, Math.min(1.0, minCameraHoldSeconds / 2.5));

		return Math.max(0.0, Math.min(100.0, whitespaceScore + varietyScore + heroScore + energyScore + cameraScore));
	}
}
