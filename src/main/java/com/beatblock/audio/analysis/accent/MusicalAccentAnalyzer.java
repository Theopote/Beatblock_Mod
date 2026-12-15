package com.beatblock.audio.analysis.accent;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.structure.BarGridBuilder;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.engine.StructuralSection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Rule-based accent tagging from BeatGrid / bars / phrases / sections / energy (AE.2.2 Phase B).
 * Does not re-analyze audio for playback — consumes existing analysis structures.
 */
public final class MusicalAccentAnalyzer {

	private static final double BOUNDARY_TOLERANCE = 0.06;
	private static final double ACCENT_ENERGY_RATIO = 1.35;

	private MusicalAccentAnalyzer() {}

	public static List<MusicalAccentEvent> analyze(
		@Nullable MusicStructure structure,
		@Nullable AudioFeatureTimeline timeline
	) {
		if (structure == null) return List.of();
		List<Double> structureBeats = structure.beatTimes();
		List<Double> beatTimes = structureBeats != null ? structureBeats : List.of();
		if (beatTimes.isEmpty() && timeline != null) {
			var beatGrid = timeline.getBeatGrid();
			if (beatGrid != null) {
				List<Double> gridBeats = beatGrid.getBeatTimes();
				if (gridBeats != null && !gridBeats.isEmpty()) {
					beatTimes = gridBeats;
				}
			}
		}
		if (beatTimes.isEmpty() && timeline != null) {
			List<DetectedBeat> beats = timeline.getBeats();
			if (beats != null && !beats.isEmpty()) {
				List<Double> fromDetected = new ArrayList<>(beats.size());
				for (DetectedBeat beat : beats) {
					if (beat != null) {
						fromDetected.add(beat.getTimeSeconds());
					}
				}
				beatTimes = fromDetected;
			}
		}

		List<Acc> scratch = new ArrayList<>();
		List<BarGridBuilder.BarSpan> structureBars = structure.bars();
		List<BarGridBuilder.BarSpan> bars = structureBars != null ? structureBars : List.of();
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
			scratch.add(new Acc(t, labels, strength, confidence, source));
		}

		List<MusicStructure.PhraseSpan> structurePhrases = structure.phrases();
		List<MusicStructure.PhraseSpan> phrases =
			structurePhrases != null ? structurePhrases : List.of();
		for (MusicStructure.PhraseSpan phrase : phrases) {
			if (phrase == null) continue;
			scratch.add(new Acc(
				phrase.startSeconds(),
				EnumSet.of(MusicalAccentLabel.PHRASE_START),
				0.65, 0.7, "phrase"));
			scratch.add(new Acc(
				phrase.endSeconds(),
				EnumSet.of(MusicalAccentLabel.PHRASE_END),
				0.55, 0.65, "phrase"));
		}
		List<StructuralSection> structureSections = structure.sections();
		List<StructuralSection> sections =
			structureSections != null ? structureSections : List.of();
		for (StructuralSection section : sections) {
			if (section == null) continue;
			scratch.add(new Acc(
				section.getStartSeconds(),
				EnumSet.of(MusicalAccentLabel.SECTION_START),
				0.75, 0.7, "section"));
			scratch.add(new Acc(
				section.getEndSeconds(),
				EnumSet.of(MusicalAccentLabel.SECTION_END),
				0.6, 0.65, "section"));
		}

		if (timeline != null) {
			markEnergyAccents(scratch, timeline.getEnergyFrames());
		}

		scratch.sort(Comparator.comparingDouble(Acc::t));
		List<MusicalAccentEvent> out = new ArrayList<>();
		for (int i = 0; i < scratch.size(); ) {
			double t = scratch.get(i).t();
			EnumSet<MusicalAccentLabel> merged = EnumSet.noneOf(MusicalAccentLabel.class);
			double strength = 0;
			double confidence = 0;
			String source = scratch.get(i).source();
			int j = i;
			while (j < scratch.size() && Math.abs(scratch.get(j).t() - t) <= BOUNDARY_TOLERANCE) {
				merged.addAll(scratch.get(j).labels());
				strength = Math.max(strength, scratch.get(j).strength());
				confidence = Math.max(confidence, scratch.get(j).confidence());
				if (scratch.get(j).labels().contains(MusicalAccentLabel.ACCENT)
					|| scratch.get(j).labels().contains(MusicalAccentLabel.DOWNBEAT)) {
					source = scratch.get(j).source();
				}
				j++;
			}
			if (!merged.isEmpty()) {
				out.add(new MusicalAccentEvent(t, merged, strength, source, confidence));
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

	private static void markEnergyAccents(List<Acc> scratch, @Nullable List<EnergyFrame> energyFrames) {
		if (energyFrames == null || energyFrames.isEmpty() || scratch.isEmpty()) return;
		double mean = 0;
		int n = 0;
		for (EnergyFrame frame : energyFrames) {
			if (frame == null) continue;
			mean += frame.getEnergy();
			n++;
		}
		if (n == 0) return;
		mean /= n;
		double threshold = mean * ACCENT_ENERGY_RATIO;
		for (int i = 0; i < scratch.size(); i++) {
			Acc acc = scratch.get(i);
			if (!acc.labels().contains(MusicalAccentLabel.NORMAL_BEAT)
				&& !acc.labels().contains(MusicalAccentLabel.DOWNBEAT)) {
				continue;
			}
			float energy = energyNear(energyFrames, acc.t());
			if (energy >= threshold && energy > 0.15f) {
				EnumSet<MusicalAccentLabel> labels = EnumSet.copyOf(acc.labels());
				labels.add(MusicalAccentLabel.ACCENT);
				scratch.set(i, new Acc(acc.t(), labels, Math.max(acc.strength(), Math.min(1.0, energy)),
					Math.max(acc.confidence(), 0.6), "energy"));
			}
		}
	}

	private static float energyNear(List<EnergyFrame> frames, double timeSeconds) {
		float best = 0f;
		double bestDist = Double.POSITIVE_INFINITY;
		for (EnergyFrame frame : frames) {
			if (frame == null) continue;
			double d = Math.abs(frame.getTimeSeconds() - timeSeconds);
			if (d < bestDist) {
				bestDist = d;
				best = frame.getEnergy();
			}
		}
		return bestDist <= 0.12 ? best : 0f;
	}

	private record Acc(
		double t,
		EnumSet<MusicalAccentLabel> labels,
		double strength,
		double confidence,
		String source
	) {}
}
