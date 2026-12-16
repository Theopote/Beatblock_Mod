package com.beatblock.audio.analysis.structure;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatGrid;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;

import java.util.ArrayList;
import java.util.List;

/**
 * 从 {@link AudioFeatureTimeline} 提取 beat/bar 对齐的结构特征序列。
 * <p>
 * AE.2.1：稀疏 Onset/Energy 最近邻带最大有效距离；统一 hop，避免高 BPM 绕过最小步长；
 * 长曲有采样上限以控制自相似矩阵内存。
 */
public final class StructureFeatureExtractor {

	public static final double DEFAULT_HOP_SECONDS = 0.25;
	/** Minimum structure hop even at high BPM (beat/4 can otherwise go below this). */
	public static final double MIN_HOP_SECONDS = 0.125;
	/** Soft cap on structure sample count for long/high-BPM tracks (~5 min @ 120 BPM × 4). */
	public static final int MAX_STRUCTURE_SAMPLES = 2400;
	/**
	 * Max distance for sparse nearest-neighbor contribution.
	 * Beyond this, treat as no observation (0) — do not stretch a prior hit across silence.
	 */
	public static final double MAX_SPARSE_SAMPLE_DISTANCE_SECONDS = 0.35;

	private StructureFeatureExtractor() {}

	public static List<StructureFeatureFrame> extract(AudioFeatureTimeline timeline) {
		if (timeline == null || timeline.getDurationSeconds() <= 0) return List.of();
		if (timeline.getEnergyFrames().isEmpty() && timeline.getBands().isEmpty()) {
			return List.of();
		}

		double hop = resolveHopSeconds(timeline);
		double duration = timeline.getDurationSeconds();
		List<Double> sampleTimes = buildSampleTimes(duration, hop, timeline.getBeatGrid());

		float maxEnergy = 1f;
		for (EnergyFrame frame : timeline.getEnergyFrames()) {
			maxEnergy = Math.max(maxEnergy, frame.getEnergy());
		}
		if (maxEnergy < 1e-6f) maxEnergy = 1f;

		double[] energyTimes = timesOfEnergy(timeline.getEnergyFrames());
		double[] bandTimes = timesOfBands(timeline.getBands());

		List<StructureFeatureFrame> out = new ArrayList<>(sampleTimes.size());
		StructureFeatureFrame prev = null;
		for (double time : sampleTimes) {
			float energy = sampleEnergy(timeline.getEnergyFrames(), energyTimes, time) / maxEnergy;
			float[] bands = sampleBands(timeline.getBands(), bandTimes, time);
			float onset = sampleOnsetDensity(timeline.getBeats(), time, hop * 2);
			float flux = prev == null ? 0f : bandFlux(prev, bands);
			StructureFeatureFrame frame = new StructureFeatureFrame(
				time, energy, bands[0], bands[1], bands[2], onset, flux);
			out.add(frame);
			prev = frame;
		}
		return out;
	}

	static double resolveHopSeconds(AudioFeatureTimeline timeline) {
		BeatGrid grid = timeline.getBeatGrid();
		if (grid != null && grid.getBpm() > 0) {
			return Math.max(MIN_HOP_SECONDS, grid.getBeatDuration() / 4.0);
		}
		return DEFAULT_HOP_SECONDS;
	}

	static List<Double> buildSampleTimes(double duration, double hop, @org.jspecify.annotations.Nullable BeatGrid grid) {
		double step = hop;
		if (grid != null && grid.getBpm() > 0) {
			// Use the same clamped hop as resolveHopSeconds — do not bypass MIN_HOP with beat/4 alone.
			step = Math.max(MIN_HOP_SECONDS, grid.getBeatDuration() / 4.0);
		}
		if (step <= 0) step = DEFAULT_HOP_SECONDS;

		int estimated = (int) Math.ceil(duration / step) + 1;
		if (estimated > MAX_STRUCTURE_SAMPLES) {
			step = duration / Math.max(1, MAX_STRUCTURE_SAMPLES - 1);
		}

		List<Double> times = new ArrayList<>();
		for (double t = 0; t <= duration + 1e-6; t += step) {
			times.add(t);
			if (times.size() >= MAX_STRUCTURE_SAMPLES) break;
		}
		if (times.isEmpty()) times.add(0.0);
		return times;
	}

	private static double[] timesOfEnergy(List<EnergyFrame> frames) {
		double[] times = new double[frames.size()];
		for (int i = 0; i < frames.size(); i++) {
			times[i] = frames.get(i).getTimeSeconds();
		}
		return times;
	}

	private static double[] timesOfBands(List<FrequencyBands> bands) {
		double[] times = new double[bands.size()];
		for (int i = 0; i < bands.size(); i++) {
			times[i] = bands.get(i).getTimeSeconds();
		}
		return times;
	}

	/**
	 * Sparse nearest-neighbor with max distance. Returns 0 when no observation is in range
	 * (missing measurement — not sustained energy).
	 */
	static float sampleEnergy(List<EnergyFrame> frames, double time) {
		return sampleEnergy(frames, timesOfEnergy(frames), time);
	}

	private static float sampleEnergy(List<EnergyFrame> frames, double[] times, double time) {
		int index = nearestIndex(times, time, MAX_SPARSE_SAMPLE_DISTANCE_SECONDS);
		if (index < 0) return 0f;
		return frames.get(index).getEnergy();
	}

	static float[] sampleBands(List<FrequencyBands> bands, double time) {
		return sampleBands(bands, timesOfBands(bands), time);
	}

	private static float[] sampleBands(List<FrequencyBands> bands, double[] times, double time) {
		int index = nearestIndex(times, time, MAX_SPARSE_SAMPLE_DISTANCE_SECONDS);
		if (index < 0) return new float[] { 0f, 0f, 0f };
		FrequencyBands nearest = bands.get(index);
		float sum = nearest.getLow() + nearest.getMid() + nearest.getHigh();
		if (sum < 1e-6f) return new float[] { 0f, 0f, 0f };
		return new float[] {
			nearest.getLow() / sum,
			nearest.getMid() / sum,
			nearest.getHigh() / sum
		};
	}

	/**
	 * Binary-search nearest index within {@code maxDistance}; −1 if none.
	 * Assumes {@code times} is sorted ascending. Public for accent / pattern reuse (BB-392).
	 */
	public static int nearestIndex(double[] times, double time, double maxDistance) {
		if (times == null || times.length == 0 || maxDistance < 0) return -1;
		int lo = 0;
		int hi = times.length - 1;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (times[mid] < time) lo = mid + 1;
			else hi = mid;
		}
		int best = lo;
		double bestDist = Math.abs(times[lo] - time);
		if (lo > 0) {
			double leftDist = Math.abs(times[lo - 1] - time);
			if (leftDist < bestDist) {
				best = lo - 1;
				bestDist = leftDist;
			}
		}
		if (bestDist > maxDistance) return -1;
		return best;
	}

	private static float sampleOnsetDensity(List<DetectedBeat> beats, double time, double windowSeconds) {
		if (beats.isEmpty() || windowSeconds <= 0) return 0f;
		int count = 0;
		for (DetectedBeat beat : beats) {
			if (Math.abs(beat.getTimeSeconds() - time) <= windowSeconds) count++;
		}
		return (float) (count / Math.max(1.0, windowSeconds * 4.0));
	}

	private static float bandFlux(StructureFeatureFrame prev, float[] bands) {
		float delta = Math.abs(bands[0] - prev.lowBand())
			+ Math.abs(bands[1] - prev.midBand())
			+ Math.abs(bands[2] - prev.highBand());
		return Math.min(1f, delta);
	}
}
