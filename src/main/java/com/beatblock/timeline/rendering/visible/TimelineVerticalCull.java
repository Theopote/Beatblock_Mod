package com.beatblock.timeline.rendering.visible;

/**
 * Vertical viewport cull for the track child. Uses content-local Y from the
 * visible-row prefix sums. One extra row is kept on each side of the viewport.
 */
public final class TimelineVerticalCull {

	public static final int PADDING_ROWS = 1;

	private TimelineVerticalCull() {}

	public static void fill(
		TimelineVisibleRowLayout layout,
		VisibleRowRange out,
		float contentTopScreenY,
		float clipTopScreenY,
		float clipBottomScreenY
	) {
		if (out == null) {
			return;
		}
		if (layout == null) {
			out.clear();
			return;
		}
		float viewTop = clipTopScreenY - contentTopScreenY;
		float viewBottom = clipBottomScreenY - contentTopScreenY;
		layout.fillIntersecting(out, viewTop, viewBottom, PADDING_ROWS);
	}

	public static boolean screenBandIntersects(
		float rowScreenY,
		float rowHeight,
		float clipTopScreenY,
		float clipBottomScreenY,
		float padPx
	) {
		float pad = Math.max(0f, padPx);
		return rowScreenY + rowHeight >= clipTopScreenY - pad && rowScreenY <= clipBottomScreenY + pad;
	}
}
