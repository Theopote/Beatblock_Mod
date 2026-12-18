package com.beatblock.timeline.rendering.visible;

/**
 * Reusable vertical cull window. Indices are into the visible-row model.
 * {@code strict*} is the unpadded intersection; {@code firstInclusive}/{@code lastExclusive}
 * include the one-row safety buffer used for drawing.
 */
public final class VisibleRowRange {

	public int strictFirst;
	public int strictLast;
	public int firstInclusive;
	public int lastExclusive;
	public float viewTopY;
	public float viewBottomY;

	public int candidateCount() {
		return Math.max(0, strictLast - strictFirst);
	}

	public int submittedCount() {
		return Math.max(0, lastExclusive - firstInclusive);
	}

	public boolean contains(int visibleIndex) {
		return visibleIndex >= firstInclusive && visibleIndex < lastExclusive;
	}

	public void clear() {
		strictFirst = 0;
		strictLast = 0;
		firstInclusive = 0;
		lastExclusive = 0;
		viewTopY = 0f;
		viewBottomY = 0f;
	}
}
