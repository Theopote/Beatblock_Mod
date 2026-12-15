package com.beatblock.audio.analysis;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 节拍网格：BPM + 细分拍时间点（1/4、1/8、1/16），用于时间线对齐与自动编排。
 * <p>
 * 优先使用真实检测的 musical beat times；无网格时按 BPM 合成均匀网格（兼容推导）。
 */
public final class BeatGrid {

	private final float bpm;
	private final double firstBeatTime;
	private final List<Double> beatTimes;
	private final boolean fromDetectedBeats;

	public BeatGrid(float bpm, double durationSeconds, double firstBeatTime) {
		this.bpm = Math.max(1f, bpm);
		this.firstBeatTime = firstBeatTime;
		this.beatTimes = new ArrayList<>();
		this.fromDetectedBeats = false;
		double beatDuration = 60.0 / this.bpm;
		for (double t = firstBeatTime; t <= durationSeconds + 0.001; t += beatDuration) {
			beatTimes.add(t);
		}
	}

	public BeatGrid(float bpm, double durationSeconds) {
		this(bpm, durationSeconds, 0);
	}

	/**
	 * Build a grid from explicit musical beat times (e.g. librosa beat_track).
	 * Falls back to a BPM-synthesized grid when {@code beatTimesSeconds} is empty.
	 */
	public static BeatGrid fromMusicalBeats(
		float bpm,
		double durationSeconds,
		@Nullable List<Double> beatTimesSeconds
	) {
		if (beatTimesSeconds == null || beatTimesSeconds.isEmpty()) {
			return new BeatGrid(bpm, durationSeconds);
		}
		return new BeatGrid(bpm, beatTimesSeconds, true);
	}

	private BeatGrid(float bpm, List<Double> explicitTimes, boolean fromDetected) {
		this.bpm = Math.max(1f, bpm);
		List<Double> cleaned = new ArrayList<>(explicitTimes.size());
		for (Double t : explicitTimes) {
			if (t != null && Double.isFinite(t) && t >= 0) {
				cleaned.add(t);
			}
		}
		cleaned.sort(Double::compareTo);
		this.beatTimes = cleaned;
		this.firstBeatTime = cleaned.isEmpty() ? 0 : cleaned.getFirst();
		this.fromDetectedBeats = fromDetected;
	}

	public float getBpm() { return bpm; }
	public double getFirstBeatTime() { return firstBeatTime; }
	public List<Double> getBeatTimes() { return List.copyOf(beatTimes); }

	/** True when times came from analyzer beat_track rather than BPM synthesis. */
	public boolean isFromDetectedBeats() { return fromDetectedBeats; }

	/** 1/4 拍间隔（秒） */
	public double getBeatDuration() { return 60.0 / bpm; }
	/** 1/8 拍间隔 */
	public double getEighthDuration() { return getBeatDuration() / 2; }
	/** 1/16 拍间隔 */
	public double getSixteenthDuration() { return getBeatDuration() / 4; }
}
