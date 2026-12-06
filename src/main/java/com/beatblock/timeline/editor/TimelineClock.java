package com.beatblock.timeline.editor;

import com.beatblock.timeline.util.TimeUtils;

/**
 * 时间系统：播放、跳转、当前时间、播放速度。
 * 与 MusicPlayer 可同步或独立。
 * <p>
 * Invariant: {@code 0 ≤ currentTime ≤ duration}. Non-finite inputs are rejected
 * without mutating prior state.
 */
public class TimelineClock {

	private double currentTimeSeconds;
	private double durationSeconds;
	private boolean playing;
	private double playbackSpeed = 1.0;

	public double getCurrentTimeSeconds() {
		return currentTimeSeconds;
	}

	public void setCurrentTimeSeconds(double currentTimeSeconds) {
		this.currentTimeSeconds = TimeUtils.clampPlayhead(currentTimeSeconds, durationSeconds);
	}

	public double getDurationSeconds() {
		return durationSeconds;
	}

	public void setDurationSeconds(double durationSeconds) {
		TimeUtils.requireFinite(durationSeconds, "durationSeconds");
		this.durationSeconds = Math.max(0.0, durationSeconds);
		this.currentTimeSeconds = Math.min(this.currentTimeSeconds, this.durationSeconds);
	}

	public boolean isPlaying() {
		return playing;
	}

	public double getPlaybackSpeed() {
		return playbackSpeed;
	}

	public void setPlaybackSpeed(double playbackSpeed) {
		TimeUtils.requireFinite(playbackSpeed, "playbackSpeed");
		this.playbackSpeed = Math.max(0.1, Math.min(4.0, playbackSpeed));
	}

	public void play() {
		playing = true;
	}

	public void pause() {
		playing = false;
	}

	public void seek(double timeSeconds) {
		setCurrentTimeSeconds(timeSeconds);
	}

		/**
		 * 每帧调用：currentTime += delta * playbackSpeed。
		 * loop=true 时到达末尾自动回零继续播放（演出事务语义；溢出保留见 Phase 1.4）。
		 * Negative {@code deltaSeconds} is rejected before mutating the playhead.
		 */
		public void update(double deltaSeconds, boolean loop) {
			TimeUtils.requireFiniteNonNegative(deltaSeconds, "deltaSeconds");
			if (!playing || durationSeconds <= 0) return;
			currentTimeSeconds = Math.min(currentTimeSeconds + deltaSeconds * playbackSpeed, durationSeconds);
			if (currentTimeSeconds >= durationSeconds) {
				if (loop) {
					currentTimeSeconds = 0;
				} else {
					playing = false;
				}
			}
		}

	/** 每帧调用（不循环）。等同于 {@link #update(double, boolean) update(deltaSeconds, false)}。 */
	public void update(double deltaSeconds) {
		update(deltaSeconds, false);
	}
}
