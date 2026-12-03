package com.beatblock.video;

import org.jspecify.annotations.Nullable;

/**
 * 视频导出进度快照（含可选实时吞吐 fps 与预计剩余时间 ETA）。
 */
public record VideoExportProgress(
	State state,
	@Nullable VideoExportSettings settings,
	int percent,
	String message,
	int currentFrame,
	int totalFrames,
	double renderFps,
	double etaSeconds
) {
	public enum State {
		STARTING,
		RUNNING,
		FINALIZING,
		SUCCEEDED,
		FAILED,
		CANCELLED
	}

	public VideoExportProgress(
		State state,
		@Nullable VideoExportSettings settings,
		int percent,
		String message,
		int currentFrame,
		int totalFrames
	) {
		this(state, settings, percent, message, currentFrame, totalFrames, 0.0, -1.0);
	}

	public static VideoExportProgress starting(VideoExportSettings settings) {
		return new VideoExportProgress(State.STARTING, settings, 0, "", 0, settings.totalFrames(), 0.0, -1.0);
	}

	public VideoExportProgress withState(State newState, String newMessage, int newPercent) {
		return new VideoExportProgress(newState, settings, newPercent, newMessage, currentFrame, totalFrames, renderFps, etaSeconds);
	}

	public VideoExportProgress withFrameProgress(int frame, String newMessage, int newPercent) {
		return new VideoExportProgress(State.RUNNING, settings, newPercent, newMessage, frame, totalFrames, renderFps, etaSeconds);
	}
}
