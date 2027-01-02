package com.beatblock.audio.analysis;

/**
 * 单帧能量：表示该时刻音乐强度，可用于映射动画高度/速度。
 * energy 可为 sum(samples^2) 或 RMS。
 */
public final class EnergyFrame {

	private final double timeSeconds;
	private final float energy;

	public EnergyFrame(double timeSeconds, float energy) {
		this.timeSeconds = Double.isFinite(timeSeconds) ? Math.max(0, timeSeconds) : 0.0;
		this.energy = Float.isFinite(energy) ? Math.max(0f, energy) : 0f;
	}

	public double getTimeSeconds() { return timeSeconds; }
	public float getEnergy() { return energy; }
}
