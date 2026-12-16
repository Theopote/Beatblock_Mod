package com.beatblock.automap.engine;

import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.AutoMapGenerator;
import com.beatblock.automap.performance.PatternDensity;
import com.beatblock.automap.performance.PerformanceProfile;
import com.beatblock.automap.performance.SectionActivity;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 节奏模式生成：按全局复杂度 / 预设密度与<strong>段落活动度</strong>筛选节奏事件。
 * <p>
 * 过滤阶段按归一化频段（Kick→low、Snare→mid、HiHat→high）分别维护 lastTime，
 * 与 {@link com.beatblock.automap.AutoMapCandidateResolver} 的 per-feature minGap 策略一致。
 * 若提供 {@link MusicStructure}，则按
 * {@code effective = sectionActivity × phraseActivity} 缩放 gap 并抬高稀疏段能量门槛。
 */
public final class PatternGenerator {

	public static final double DEFAULT_LOW_GAP = 0.12;
	public static final double DEFAULT_MID_GAP = 0.08;
	public static final double DEFAULT_HIGH_GAP = 0.04;

	public record FeatureMinGaps(double low, double mid, double high) {}

	private PatternGenerator() {}

	/**
	 * 根据复杂度得到全局参考最小间隔（秒）。Low 更稀疏，Extreme 更密。
	 */
	public static double getMinGapSeconds(Complexity complexity) {
		if (complexity == null) return DEFAULT_LOW_GAP;
		return switch (complexity) {
			case LOW -> 0.25;
			case MEDIUM -> DEFAULT_LOW_GAP;
			case HIGH -> 0.06;
			case EXTREME -> DEFAULT_HIGH_GAP;
		};
	}

	/** 按频段与复杂度解析最小间隔（与 AutoMapRule 默认比例一致）。 */
	public static double getMinGapSeconds(Complexity complexity, RhythmType type) {
		return minGapForFeature(AutoMapGenerator.normalizedFeatureKey(type), featureMinGaps(complexity));
	}

	public static FeatureMinGaps featureMinGaps(Complexity complexity) {
		double scale = getMinGapSeconds(complexity) / getMinGapSeconds(Complexity.MEDIUM);
		return new FeatureMinGaps(
			DEFAULT_LOW_GAP * scale,
			DEFAULT_MID_GAP * scale,
			DEFAULT_HIGH_GAP * scale
		);
	}

	public static FeatureMinGaps featureMinGaps(AutoMapSettings settings) {
		if (settings == null) return featureMinGaps(Complexity.MEDIUM);
		FeatureMinGaps base = featureMinGaps(settings.getComplexity());
		return new FeatureMinGaps(
			settings.resolveMinGapLow(base.low()),
			settings.resolveMinGapMid(base.mid()),
			settings.resolveMinGapHigh(base.high())
		);
	}

	public static double minGapForFeature(String normalizedFeature, FeatureMinGaps gaps) {
		return switch (normalizedFeature) {
			case "low" -> gaps.low();
			case "mid" -> gaps.mid();
			case "high" -> gaps.high();
			default -> gaps.low();
		};
	}

	/**
	 * 根据复杂度得到能量阈值，低于则丢弃。Low 只保留强拍，Extreme 几乎全留。
	 */
	public static float getEnergyThreshold(Complexity complexity) {
		if (complexity == null) return 0.2f;
		return switch (complexity) {
			case LOW -> 0.5f;
			case MEDIUM -> 0.25f;
			case HIGH -> 0.15f;
			case EXTREME -> 0.05f;
		};
	}

	/** 按 per-feature 间隔与能量阈值过滤节奏事件（无结构时全曲均匀）。 */
	public static List<RhythmEvent> filter(List<RhythmEvent> events, Complexity complexity) {
		if (complexity == null) complexity = Complexity.MEDIUM;
		return filter(events, featureMinGaps(complexity), getEnergyThreshold(complexity), null);
	}

	/** 使用 Smart Auto Map 设置中的 per-feature minGap 过滤节奏事件（无结构）。 */
	public static List<RhythmEvent> filter(List<RhythmEvent> events, AutoMapSettings settings) {
		return filter(events, settings, null);
	}

	/**
	 * 结构感知过滤：全局 preset 密度 × 段落活动度 × 乐句活动度。
	 */
	public static List<RhythmEvent> filter(
		List<RhythmEvent> events,
		AutoMapSettings settings,
		@Nullable MusicStructure structure
	) {
		if (settings == null) return filter(events, Complexity.MEDIUM);
		float energyThreshold = getEnergyThreshold(settings.getComplexity());
		PerformanceProfile profile = settings.getPerformanceProfile();
		if (profile != null) {
			energyThreshold = PatternDensity
				.gapsFor(profile.density())
				.energyThreshold();
		}
		return filter(events, featureMinGaps(settings), energyThreshold, structure);
	}

	/**
	 * 结构感知过滤（仅 Complexity，无 AutoMapSettings）。
	 */
	public static List<RhythmEvent> filter(
		List<RhythmEvent> events,
		Complexity complexity,
		@Nullable MusicStructure structure
	) {
		if (complexity == null) complexity = Complexity.MEDIUM;
		return filter(events, featureMinGaps(complexity), getEnergyThreshold(complexity), structure);
	}

	private static List<RhythmEvent> filter(
		List<RhythmEvent> events,
		FeatureMinGaps gaps,
		float minEnergy,
		@Nullable MusicStructure structure
	) {
		return filter(events, gaps, minEnergy, structure, null);
	}

	/**
	 * AE.2.2 Phase E: optional accent keep-boost for DOWNBEAT / ACCENT (plumbing only).
	 */
	public static List<RhythmEvent> filter(
		List<RhythmEvent> events,
		AutoMapSettings settings,
		@Nullable MusicStructure structure,
		@Nullable List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> accents
	) {
		if (settings == null) return filter(events, Complexity.MEDIUM);
		float energyThreshold = getEnergyThreshold(settings.getComplexity());
		PerformanceProfile profile = settings.getPerformanceProfile();
		if (profile != null) {
			energyThreshold = PatternDensity
				.gapsFor(profile.density())
				.energyThreshold();
		}
		return filter(events, featureMinGaps(settings), energyThreshold, structure, accents);
	}

	private static List<RhythmEvent> filter(
		List<RhythmEvent> events,
		FeatureMinGaps gaps,
		float minEnergy,
		@Nullable MusicStructure structure,
		@Nullable List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> accents
	) {
		if (events == null) return List.of();
		List<RhythmEvent> sorted = new ArrayList<>(events);
		sorted.sort(Comparator.comparingDouble(RhythmEvent::getTimeSeconds));

			boolean sectionAware = structure != null && !structure.sections().isEmpty();
			AccentIndex accentIndex = AccentIndex.build(accents);
			Map<String, Double> lastTimeByFeature = new HashMap<>();
			List<RhythmEvent> out = new ArrayList<>(sorted.size());
			for (RhythmEvent event : sorted) {
				if (event.getType() == RhythmType.UNKNOWN) continue;
				double activity = 1.0;
				float energyFloor = minEnergy;
				if (sectionAware) {
					double sectionAct = SectionActivity.sectionActivityAt(structure, event.getTimeSeconds());
					activity = SectionActivity.effectiveAt(structure, event.getTimeSeconds());
					energyFloor = minEnergy + SectionActivity.energyLift(sectionAct);
				}
				boolean accentBoost = accentIndex.isDownbeatOrAccent(event.getTimeSeconds());
				if (accentBoost) {
					energyFloor *= 0.85f;
					activity = Math.max(activity, 1.15);
				}
			if (event.getEnergy() < energyFloor) continue;
			String feature = AutoMapGenerator.normalizedFeatureKey(event.getType());
			double baseGap = minGapForFeature(feature, gaps);
			double minGap = baseGap / activity;
			if (accentBoost) {
				minGap *= 0.85;
			}
			double lastTime = lastTimeByFeature.getOrDefault(feature, -minGap - 1);
			if (event.getTimeSeconds() < lastTime + minGap) continue;
			out.add(event);
			lastTimeByFeature.put(feature, event.getTimeSeconds());
		}
		return out;
	}

	/** Sorted accent times for O(log n) lookup (BB-392). */
	private record AccentIndex(double[] times, boolean[] boost) {
		static AccentIndex build(
			@Nullable List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> accents
		) {
			if (accents == null || accents.isEmpty()) {
				return new AccentIndex(new double[0], new boolean[0]);
			}
			List<com.beatblock.audio.analysis.accent.MusicalAccentEvent> sorted = new ArrayList<>(accents);
			sorted.sort(Comparator.comparingDouble(
				com.beatblock.audio.analysis.accent.MusicalAccentEvent::timeSeconds));
			double[] times = new double[sorted.size()];
			boolean[] boost = new boolean[sorted.size()];
			for (int i = 0; i < sorted.size(); i++) {
				var accent = sorted.get(i);
				times[i] = accent.timeSeconds();
				boost[i] = accent.has(com.beatblock.audio.analysis.accent.MusicalAccentLabel.DOWNBEAT)
					|| accent.has(com.beatblock.audio.analysis.accent.MusicalAccentLabel.ACCENT);
			}
			return new AccentIndex(times, boost);
		}

		boolean isDownbeatOrAccent(double timeSeconds) {
			if (times.length == 0) return false;
			int index = com.beatblock.audio.analysis.structure.StructureFeatureExtractor.nearestIndex(
				times, timeSeconds, 0.05);
			return index >= 0 && boost[index];
		}
	}
}
