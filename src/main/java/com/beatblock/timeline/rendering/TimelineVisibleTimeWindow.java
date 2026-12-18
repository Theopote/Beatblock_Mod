package com.beatblock.timeline.rendering;

import com.beatblock.timeline.editor.TimelineViewState;

/**
 * Horizontal visible-time window for the track content clip.
 * Uses content width, not the dock window, and converts a pixel pad through
 * {@link TimelineViewState#screenToTime(float)}.
 */
public final class TimelineVisibleTimeWindow {

	public double startSeconds;
	public double endSeconds;
	public float contentWidthPx;
	public float pixelPad;

	public void fill(TimelineViewState view, float contentWidthPx, float pixelPad) {
		this.contentWidthPx = contentWidthPx;
		this.pixelPad = Math.max(0f, pixelPad);
		if (view == null || view.getZoom() <= 0f) {
			startSeconds = 0.0;
			endSeconds = 0.0;
			return;
		}
		float width = Math.max(0f, contentWidthPx);
		startSeconds = view.screenToTime(-this.pixelPad);
		endSeconds = view.screenToTime(width + this.pixelPad);
		if (endSeconds < startSeconds) {
			double swap = startSeconds;
			startSeconds = endSeconds;
			endSeconds = swap;
		}
	}

	public boolean intersects(double start, double end) {
		double lo = Math.min(start, end);
		double hi = Math.max(start, end);
		return hi >= startSeconds && lo <= endSeconds;
	}

	public boolean containsPoint(double timeSeconds) {
		return timeSeconds >= startSeconds && timeSeconds <= endSeconds;
	}
}
