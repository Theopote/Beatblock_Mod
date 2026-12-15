package com.beatblock.automap.engine;

import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.FrequencyBands;

import java.util.ArrayList;
import java.util.List;

/**
 * 节奏分类：将 DetectedBeat 与对应时刻的频段能量结合。
 * <p>
 * AE.2.1：支持多标签（同一时刻多个有效频带）；无频带 / 近零能量 → {@link RhythmType#UNKNOWN}，
 * 不得默认成真实 KICK。
 */
public final class RhythmClassifier {

	/** Absolute energy threshold for a band to contribute a multi-label event. */
	public static final float MULTI_BAND_THRESHOLD = 0.35f;
	private static final float NEAR_ZERO_SUM = 1e-6f;

	private RhythmClassifier() {}

	/**
	 * Dominant-band classification (compat wrapper). At most one event per beat;
	 * {@link RhythmType#UNKNOWN} when bands are missing or near-zero.
	 */
	public static List<RhythmEvent> classify(List<DetectedBeat> beats, List<FrequencyBands> bands) {
		List<RhythmEvent> multi = classifyMulti(beats, bands);
		List<RhythmEvent> out = new ArrayList<>();
		for (RhythmEvent event : multi) {
			if (out.isEmpty() || Math.abs(out.getLast().getTimeSeconds() - event.getTimeSeconds()) > 1e-9) {
				out.add(event);
				continue;
			}
			RhythmEvent prev = out.getLast();
			if (prev.getType() == RhythmType.UNKNOWN && event.getType() != RhythmType.UNKNOWN) {
				out.set(out.size() - 1, event);
			} else if (event.getType() != RhythmType.UNKNOWN && event.getEnergy() > prev.getEnergy()) {
				out.set(out.size() - 1, event);
			}
		}
		return out;
	}

	/**
	 * Multi-label classification: every band at/above {@link #MULTI_BAND_THRESHOLD} yields an event.
	 * Missing bands or all-near-zero → a single {@link RhythmType#UNKNOWN} (no fake KICK).
	 */
	public static List<RhythmEvent> classifyMulti(List<DetectedBeat> beats, List<FrequencyBands> bands) {
		List<RhythmEvent> out = new ArrayList<>();
		if (beats == null || beats.isEmpty()) return out;
		boolean hasBands = bands != null && !bands.isEmpty();
		for (DetectedBeat beat : beats) {
			double t = beat.getTimeSeconds();
			if (!hasBands) {
				out.add(new RhythmEvent(t, RhythmType.UNKNOWN, beat.getStrength()));
				continue;
			}
			FrequencyBands fb = findClosestBands(bands, t);
			if (fb == null) {
				out.add(new RhythmEvent(t, RhythmType.UNKNOWN, beat.getStrength()));
				continue;
			}
			float low = Math.max(0f, fb.getLow());
			float mid = Math.max(0f, fb.getMid());
			float high = Math.max(0f, fb.getHigh());
			float sum = low + mid + high;
			if (sum < NEAR_ZERO_SUM) {
				out.add(new RhythmEvent(t, RhythmType.UNKNOWN, beat.getStrength()));
				continue;
			}
			boolean any = false;
			if (low >= MULTI_BAND_THRESHOLD) {
				out.add(new RhythmEvent(t, RhythmType.KICK, Math.min(1f, low)));
				any = true;
			}
			if (mid >= MULTI_BAND_THRESHOLD) {
				out.add(new RhythmEvent(t, RhythmType.SNARE, Math.min(1f, mid)));
				any = true;
			}
			if (high >= MULTI_BAND_THRESHOLD) {
				out.add(new RhythmEvent(t, RhythmType.HIHAT, Math.min(1f, high)));
				any = true;
			}
			if (!any) {
				float nLow = low / sum;
				float nMid = mid / sum;
				float nHigh = high / sum;
				RhythmType type;
				float energy;
				if (nLow >= nMid && nLow >= nHigh) {
					type = RhythmType.KICK;
					energy = low;
				} else if (nMid >= nLow && nMid >= nHigh) {
					type = RhythmType.SNARE;
					energy = mid;
				} else {
					type = RhythmType.HIHAT;
					energy = high;
				}
				out.add(new RhythmEvent(t, type, Math.min(1f, Math.max(beat.getStrength(), energy))));
			}
		}
		return out;
	}

	private static @org.jspecify.annotations.Nullable FrequencyBands findClosestBands(
		List<FrequencyBands> bands,
		double time
	) {
		FrequencyBands best = null;
		double bestDiff = Double.POSITIVE_INFINITY;
		for (FrequencyBands b : bands) {
			double d = Math.abs(b.getTimeSeconds() - time);
			if (d < bestDiff) {
				bestDiff = d;
				best = b;
			}
		}
		return best;
	}
}
