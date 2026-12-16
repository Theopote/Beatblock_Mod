package com.beatblock.audio.analysis.accent;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.structure.BarGridBuilder;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.audio.analysis.structure.StructureFeatureExtractor;
import com.beatblock.automap.engine.StructuralSection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Rule-based accent tagging from BeatGrid / bars / phrases / sections / energy (AE.2.2 / AE.2.3).
 * Does not re-analyze audio for playback — consumes existing analysis structures.
 * <p>
 * BB-390: BeatGrid is the only reliable Musical Beat source; DetectedBeat (onset) is not
 * promoted to DOWNBEAT/NORMAL_BEAT. Label merge keeps beat-anchor times stable for Impact.
 */
public final class MusicalAccentAnalyzer {

	private static final double BOUNDARY_TOLERANCE = 0.06;
	private static final double ACCENT_ENERGY_RATIO = 1.35;
	private static final double LOCAL_ENERGY_WINDOW = 2.0;
	private static final double ENERGY_NEAR_MAX = 0.12;

	private MusicalAccentAnalyzer() {}

	public static List<MusicalAccentEvent> analyze(
		@Nullable MusicStructure structure,
		@Nullable AudioFeatureTimeline timeline
	) {
		if (structure == null) return List.of();
		List<Double> structureBeats = structure.beatTimes();
		List<Double> beatTimes = structureBeats != null ? structureBeats : List.of();
		boolean fromBeatGrid = !beatTimes.isEmpty();
		if (beatTimes.isEmpty() && timeline != null) {
			var beatGrid = timeline.getBeatGrid();
			if (beatGrid != null) {
				List<Double> gridBeats = beatGrid.getBeatTimes();
				if (gridBeats != null && !gridBeats.isEmpty()) {
					beatTimes = gridBeats;
					fromBeatGrid = true;
				}
			}
		}
		// BB-390: do not treat DetectedBeat/onset as Musical Beat / DOWNBEAT evidence.

		List<Acc> scratch = new ArrayList<>();
		List<BarGridBuilder.BarSpan> structureBars = structure.bars();
		List<BarGridBuilder.BarSpan> bars = structureBars != null ? structureBars : List.of();
		if (fromBeatGrid) {
			for (double t : beatTimes) {
				EnumSet<MusicalAccentLabel> labels = EnumSet.of(MusicalAccentLabel.NORMAL_BEAT);
				double strength = 0.35;
				double confidence = 0.55;
				String source = "beat";
				if (isDownbeat(t, bars)) {
					labels.add(MusicalAccentLabel.DOWNBEAT);
					strength = Math.max(strength, 0.7);
					confidence = Math.max(confidence, 0.75);
					source = "downbeat";
				}
				scratch.add(new Acc(t, labels, strength, confidence, source, true));
			}
		}

		List<MusicStructure.PhraseSpan> structurePhrases = structure.phrases();
		List<MusicStructure.PhraseSpan> phrases =
			structurePhrases != null ? structurePhrases : List.of();
		for (MusicStructure.PhraseSpan phrase : phrases) {
			if (phrase == null) continue;
			scratch.add(new Acc(
				phrase.startSeconds(),
				EnumSet.of(MusicalAccentLabel.PHRASE_START),
				0.65, 0.7, "phrase", false));
			scratch.add(new Acc(
				phrase.endSeconds(),
				EnumSet.of(MusicalAccentLabel.PHRASE_END),
				0.55, 0.65, "phrase", false));
		}
		List<StructuralSection> structureSections = structure.sections();
		List<StructuralSection> sections =
			structureSections != null ? structureSections : List.of();
		for (StructuralSection section : sections) {
			if (section == null) continue;
			scratch.add(new Acc(
				section.getStartSeconds(),
				EnumSet.of(MusicalAccentLabel.SECTION_START),
				0.75, 0.7, "section", false));
			scratch.add(new Acc(
				section.getEndSeconds(),
				EnumSet.of(MusicalAccentLabel.SECTION_END),
				0.6, 0.65, "section", false));
		}

		double[] energyTimes = null;
		float[] energyValues = null;
		if (timeline != null && timeline.getEnergyFrames() != null && !timeline.getEnergyFrames().isEmpty()) {
			List<EnergyFrame> frames = timeline.getEnergyFrames();
			energyTimes = new double[frames.size()];
			energyValues = new float[frames.size()];
			for (int i = 0; i < frames.size(); i++) {
				EnergyFrame frame = frames.get(i);
				energyTimes[i] = frame != null ? frame.getTimeSeconds() : 0;
				energyValues[i] = frame != null ? frame.getEnergy() : 0f;
			}
			markEnergyAccentsLocal(scratch, energyTimes, energyValues);
		}

		scratch.sort(Comparator.comparingDouble(Acc::t));
		List<MusicalAccentEvent> out = new ArrayList<>();
		for (int i = 0; i < scratch.size(); ) {
			double clusterTime = scratch.get(i).t();
			EnumSet<MusicalAccentLabel> merged = EnumSet.noneOf(MusicalAccentLabel.class);
			double strength = 0;
			double confidence = 0;
			String source = scratch.get(i).source();
			// Prefer beat-grid anchor time so Impact stays on the musical beat (BB-390).
			Double beatAnchor = null;
			int j = i;
			while (j < scratch.size() && Math.abs(scratch.get(j).t() - clusterTime) <= BOUNDARY_TOLERANCE) {
				Acc acc = scratch.get(j);
				merged.addAll(acc.labels());
				strength = Math.max(strength, acc.strength());
				confidence = Math.max(confidence, acc.confidence());
				if (acc.beatAnchor()) {
					if (beatAnchor == null
						|| Math.abs(acc.t() - clusterTime) < Math.abs(beatAnchor - clusterTime)) {
						beatAnchor = acc.t();
					}
					source = acc.source();
				} else if (acc.labels().contains(MusicalAccentLabel.ACCENT)
					|| acc.labels().contains(MusicalAccentLabel.DOWNBEAT)) {
					source = acc.source();
				}
				j++;
			}
			double emitTime = beatAnchor != null ? beatAnchor : clusterTime;
			if (!merged.isEmpty()) {
				out.add(new MusicalAccentEvent(emitTime, merged, strength, source, confidence));
			}
			i = Math.max(j, i + 1);
		}
		return List.copyOf(out);
	}

	private static boolean isDownbeat(double timeSeconds, List<BarGridBuilder.BarSpan> bars) {
		if (bars == null || bars.isEmpty()) {
			return false;
		}
		for (BarGridBuilder.BarSpan bar : bars) {
			if (Math.abs(bar.startSeconds() - timeSeconds) <= BOUNDARY_TOLERANCE) {
				return true;
			}
		}
		return false;
	}

	/** Local-window energy accent (BB-390); avoids whole-track mean. */
	private static void markEnergyAccentsLocal(
		List<Acc> scratch,
		double[] energyTimes,
		float[] energyValues
	) {
		if (energyTimes.length == 0 || scratch.isEmpty()) return;
		for (int i = 0; i < scratch.size(); i++) {
			Acc acc = scratch.get(i);
			if (!acc.labels().contains(MusicalAccentLabel.NORMAL_BEAT)
				&& !acc.labels().contains(MusicalAccentLabel.DOWNBEAT)) {
				continue;
			}
			float localMean = localEnergyMean(energyTimes, energyValues, acc.t(), LOCAL_ENERGY_WINDOW);
			if (localMean <= 1e-6f) continue;
			float energy = energyNearIndexed(energyTimes, energyValues, acc.t());
			double threshold = localMean * ACCENT_ENERGY_RATIO;
			if (energy >= threshold && energy > 0.15f) {
				EnumSet<MusicalAccentLabel> labels = EnumSet.copyOf(acc.labels());
				labels.add(MusicalAccentLabel.ACCENT);
				scratch.set(i, new Acc(acc.t(), labels, Math.max(acc.strength(), Math.min(1.0, energy)),
					Math.max(acc.confidence(), 0.6), "energy", acc.beatAnchor()));
			}
		}
	}

	static float energyNearIndexed(double[] times, float[] values, double timeSeconds) {
		int index = StructureFeatureExtractor.nearestIndex(times, timeSeconds, ENERGY_NEAR_MAX);
		if (index < 0) return 0f;
		return values[index];
	}

	private static float localEnergyMean(
		double[] times,
		float[] values,
		double center,
		double windowSeconds
	) {
		double sum = 0;
		int n = 0;
		for (int i = 0; i < times.length; i++) {
			if (Math.abs(times[i] - center) <= windowSeconds) {
				sum += values[i];
				n++;
			}
		}
		return n == 0 ? 0f : (float) (sum / n);
	}

	private record Acc(
		double t,
		EnumSet<MusicalAccentLabel> labels,
		double strength,
		double confidence,
		String source,
		boolean beatAnchor
	) {}
}
