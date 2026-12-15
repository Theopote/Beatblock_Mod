package com.beatblock.audio.analysis.accent;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.automap.engine.StructuralSection;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Conservative phrase development labels (AE.2.2 Phase C).
 * Defaults to {@link PhraseDevelopment#UNKNOWN} when evidence is weak;
 * never labels every loud hit as CLIMAX.
 */
public final class PhraseDevelopmentClassifier {

	private static final double MIN_ENERGY_SPAN = 0.12;
	private static final double BUILD_SLOPE = 0.08;
	private static final double RELEASE_SLOPE = -0.08;
	private static final double REST_MEAN = 0.12;
	private static final double CLIMAX_MEAN = 0.55;
	private static final double CLIMAX_PEAK = 0.72;

	private PhraseDevelopmentClassifier() {}

	public static PhraseDevelopment classify(
		MusicStructure.PhraseSpan phrase,
		@Nullable MusicStructure structure,
		@Nullable AudioFeatureTimeline timeline,
		@Nullable List<MusicalAccentEvent> accents
	) {
		if (phrase == null) return PhraseDevelopment.UNKNOWN;
		double start = phrase.startSeconds();
		double end = phrase.endSeconds();
		if (!(end > start)) return PhraseDevelopment.UNKNOWN;

		EnergyStats stats = energyStats(timeline, start, end);
		int accentCount = countAccents(accents, start, end);
		double accentDensity = accentCount / Math.max(0.5, end - start);

		StructuralSection section = sectionAt(structure, (start + end) * 0.5);
		SectionType sectionType = section != null ? section.getType() : null;

		if (stats.valid && stats.mean <= REST_MEAN && accentDensity < 0.35) {
			return PhraseDevelopment.REST;
		}

		boolean lateInSection = section != null
			&& (start - section.getStartSeconds())
			>= 0.55 * Math.max(0.1, section.getEndSeconds() - section.getStartSeconds());

		if (stats.valid
			&& stats.mean >= CLIMAX_MEAN
			&& stats.peak >= CLIMAX_PEAK
			&& accentDensity >= 0.8
			&& (sectionType == SectionType.CHORUS || sectionType == SectionType.DROP || lateInSection)) {
			return PhraseDevelopment.CLIMAX;
		}

		if (stats.valid && stats.span >= MIN_ENERGY_SPAN) {
			if (stats.slope >= BUILD_SLOPE && accentDensity >= 0.4) {
				return PhraseDevelopment.BUILD_UP;
			}
			if (stats.slope <= RELEASE_SLOPE) {
				return PhraseDevelopment.RELEASE;
			}
		}

		if (stats.valid && Math.abs(stats.slope) < BUILD_SLOPE && stats.span < 0.35) {
			return PhraseDevelopment.STEADY;
		}

		return PhraseDevelopment.UNKNOWN;
	}

	private static int countAccents(@Nullable List<MusicalAccentEvent> accents, double start, double end) {
		if (accents == null || accents.isEmpty()) return 0;
		int n = 0;
		for (MusicalAccentEvent event : accents) {
			if (event.timeSeconds() < start || event.timeSeconds() > end) continue;
			if (event.has(MusicalAccentLabel.ACCENT) || event.has(MusicalAccentLabel.DOWNBEAT)) {
				n++;
			}
		}
		return n;
	}

	private static @Nullable StructuralSection sectionAt(@Nullable MusicStructure structure, double time) {
		if (structure == null) return null;
		for (StructuralSection section : structure.sections()) {
			if (time >= section.getStartSeconds() && time <= section.getEndSeconds()) {
				return section;
			}
		}
		return null;
	}

	private static EnergyStats energyStats(@Nullable AudioFeatureTimeline timeline, double start, double end) {
		if (timeline == null || timeline.getEnergyFrames() == null || timeline.getEnergyFrames().isEmpty()) {
			return EnergyStats.invalid();
		}
		double sum = 0;
		double peak = 0;
		double first = Double.NaN;
		double last = Double.NaN;
		int n = 0;
		for (EnergyFrame frame : timeline.getEnergyFrames()) {
			if (frame == null) continue;
			double t = frame.getTimeSeconds();
			if (t < start || t > end) continue;
			float e = frame.getEnergy();
			sum += e;
			peak = Math.max(peak, e);
			if (!Double.isFinite(first)) first = e;
			last = e;
			n++;
		}
		if (n < 3 || !Double.isFinite(first) || !Double.isFinite(last)) {
			return EnergyStats.invalid();
		}
		double mean = sum / n;
		return new EnergyStats(true, mean, peak, Math.abs(peak - mean), last - first);
	}

	private record EnergyStats(boolean valid, double mean, double peak, double span, double slope) {
		static EnergyStats invalid() {
			return new EnergyStats(false, 0, 0, 0, 0);
		}
	}
}
