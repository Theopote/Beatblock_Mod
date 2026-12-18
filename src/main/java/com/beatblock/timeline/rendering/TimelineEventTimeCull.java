package com.beatblock.timeline.rendering;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.editor.TimelineViewState;

import java.util.List;

/**
 * Safe horizontal event filter. Render-only: it does not reorder or rewrite events.
 * Effective Timing can change display order, so callers must not {@code break} on authored time.
 */
public final class TimelineEventTimeCull {

	/** Covers min bar width, trim handles, badges, and point markers. */
	public static final float PIXEL_PAD = 24f;

	private TimelineEventTimeCull() {}

	public static TimelineVisibleTimeWindow window(TimelineViewState view, float contentWidthPx) {
		TimelineVisibleTimeWindow window = new TimelineVisibleTimeWindow();
		fill(window, view, contentWidthPx, PIXEL_PAD);
		return window;
	}

	public static void fill(
		TimelineVisibleTimeWindow window,
		TimelineViewState view,
		float contentWidthPx,
		float pixelPad
	) {
		if (window == null) {
			return;
		}
		window.fill(view, contentWidthPx, pixelPad);
	}

	public static boolean animationVisible(TimelineAnimationEvent event, TimelineVisibleTimeWindow window) {
		if (event == null || window == null) {
			return false;
		}
		EffectiveTiming.DisplayInterval interval = EffectiveTiming.displayInterval(event);
		return window.intersects(interval.startSeconds(), interval.endSeconds());
	}

	public static Counts countAnimation(List<TimelineAnimationEvent> events, TimelineVisibleTimeWindow window) {
		Counts counts = new Counts();
		if (events == null || window == null) {
			return counts;
		}
		counts.visited = events.size();
		for (TimelineAnimationEvent event : events) {
			if (animationVisible(event, window)) {
				counts.candidates++;
			}
		}
		counts.culled = Math.max(0, counts.visited - counts.candidates);
		counts.submitted = counts.candidates;
		return counts;
	}

	public static final class Counts {
		public int visited;
		public int candidates;
		public int culled;
		public int submitted;
	}
}
