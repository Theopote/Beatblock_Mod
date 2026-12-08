package com.beatblock.timeline;

import java.util.Objects;

/**
 * 第 1 层 — 音频参考轨上的能量点（可手改，不进入播放器派发）。
 * <p>
 * Value equality on {@code (timeSeconds, energy)} so drag/merge snapshots compare by content (BB-171).
 */
public final class FeatureEvent {

	private final double timeSeconds;
	private final float  energy;

	public FeatureEvent(double timeSeconds, float energy) {
		this.timeSeconds = timeSeconds;
		this.energy      = Math.max(0f, Math.min(1f, energy));
	}

	public double getTimeSeconds() { return timeSeconds; }
	public float  getEnergy()      { return energy;      }

	@Override
	public boolean equals(Object obj) {
		if (this == obj) return true;
		if (!(obj instanceof FeatureEvent other)) return false;
		return Double.compare(timeSeconds, other.timeSeconds) == 0
			&& Float.compare(energy, other.energy) == 0;
	}

	@Override
	public int hashCode() {
		return Objects.hash(timeSeconds, energy);
	}
}
