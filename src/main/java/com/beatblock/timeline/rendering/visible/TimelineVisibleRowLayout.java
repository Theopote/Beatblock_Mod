package com.beatblock.timeline.rendering.visible;

import org.jspecify.annotations.Nullable;

import java.util.List;

/** Prefix-sum Y layout for visible rows (collapse-aware). */
public final class TimelineVisibleRowLayout {

	private final float rowGapPx;
	private final int visibleRowCount;
	private final float totalHeightPx;
	private final int[] visibleLogicalIndex;
	private final float[] visibleTopY;
	private final float[] visibleHeights;

	private TimelineVisibleRowLayout(
		float rowGapPx,
		int visibleRowCount,
		float totalHeightPx,
		int[] visibleLogicalIndex,
		float[] visibleTopY,
		float[] visibleHeights
	) {
		this.rowGapPx = rowGapPx;
		this.visibleRowCount = visibleRowCount;
		this.totalHeightPx = totalHeightPx;
		this.visibleLogicalIndex = visibleLogicalIndex;
		this.visibleTopY = visibleTopY;
		this.visibleHeights = visibleHeights;
	}

	public static TimelineVisibleRowLayout empty(float rowGapPx) {
		return new TimelineVisibleRowLayout(rowGapPx, 0, 0f, new int[0], new float[0], new float[0]);
	}

	public static TimelineVisibleRowLayout compute(
		List<TimelineVisibleRow> rowsInOrder,
		java.util.function.IntPredicate isLogicalRowVisible,
		float rowGapPx
	) {
		if (rowsInOrder == null || rowsInOrder.isEmpty()) {
			return empty(rowGapPx);
		}
		int visible = 0;
		for (int i = 0; i < rowsInOrder.size(); i++) {
			if (isLogicalRowVisible.test(i)) {
				visible++;
			}
		}
		int[] logical = new int[visible];
		float[] tops = new float[visible];
		float[] heights = new float[visible];
		float cursor = 0f;
		int v = 0;
		for (int i = 0; i < rowsInOrder.size(); i++) {
			if (!isLogicalRowVisible.test(i)) {
				continue;
			}
			TimelineVisibleRow row = rowsInOrder.get(i);
			logical[v] = i;
			tops[v] = cursor;
			heights[v] = row.rowHeightPx();
			cursor += row.rowHeightPx() + rowGapPx;
			v++;
		}
		float total = visible > 0 ? Math.max(0f, cursor - rowGapPx) : 0f;
		return new TimelineVisibleRowLayout(rowGapPx, visible, total, logical, tops, heights);
	}

	public int visibleRowCount() {
		return visibleRowCount;
	}

	public float totalHeightPx() {
		return totalHeightPx;
	}

	public float rowGapPx() {
		return rowGapPx;
	}

	public float topYForVisibleIndex(int visibleIndex) {
		if (visibleIndex < 0 || visibleIndex >= visibleRowCount) {
			return -1f;
		}
		return visibleTopY[visibleIndex];
	}

	public float heightForVisibleIndex(int visibleIndex) {
		if (visibleIndex < 0 || visibleIndex >= visibleRowCount) {
			return 0f;
		}
		return visibleHeights[visibleIndex];
	}

	/** Bottom Y (exclusive) of a visible row band including trailing gap. */
	public float bandBottomYForVisibleIndex(int visibleIndex) {
		if (visibleIndex < 0 || visibleIndex >= visibleRowCount) {
			return -1f;
		}
		float bottom = visibleTopY[visibleIndex] + visibleHeights[visibleIndex];
		if (visibleIndex < visibleRowCount - 1) {
			return bottom + rowGapPx;
		}
		return bottom;
	}

	public int logicalIndexForVisible(int visibleIndex) {
		if (visibleIndex < 0 || visibleIndex >= visibleRowCount) {
			return -1;
		}
		return visibleLogicalIndex[visibleIndex];
	}

	public int visibleIndexForLogical(int logicalIndex) {
		for (int v = 0; v < visibleRowCount; v++) {
			if (visibleLogicalIndex[v] == logicalIndex) {
				return v;
			}
		}
		return -1;
	}

	/**
	 * Rows whose pixel band touches {@code [viewTopY, viewBottomY]} in content-local Y.
	 * {@code paddingRows} expands one extra row on each side. No allocation.
	 */
	public void fillIntersecting(VisibleRowRange out, float viewTopY, float viewBottomY, int paddingRows) {
		if (out == null) {
			return;
		}
		out.viewTopY = viewTopY;
		out.viewBottomY = viewBottomY;
		if (visibleRowCount <= 0 || viewBottomY < viewTopY) {
			out.strictFirst = 0;
			out.strictLast = 0;
			out.firstInclusive = 0;
			out.lastExclusive = 0;
			return;
		}
		int first = lowerBoundBottomAtOrAfter(viewTopY);
		int last = upperBoundTopAtOrBefore(viewBottomY);
		if (first > last) {
			first = last;
		}
		out.strictFirst = first;
		out.strictLast = last;
		int pad = Math.max(0, paddingRows);
		if (first >= last) {
			out.firstInclusive = first;
			out.lastExclusive = last;
			if (pad > 0 && visibleRowCount > 0) {
				if (last == 0 && viewBottomY >= -visibleHeights[0] - rowGapPx) {
					out.firstInclusive = 0;
					out.lastExclusive = Math.min(visibleRowCount, pad);
				} else if (first == visibleRowCount) {
					float lastBottom = visibleTopY[visibleRowCount - 1] + visibleHeights[visibleRowCount - 1];
					if (viewTopY <= lastBottom + visibleHeights[visibleRowCount - 1] + rowGapPx) {
						out.firstInclusive = Math.max(0, visibleRowCount - pad);
						out.lastExclusive = visibleRowCount;
					}
				}
			}
			return;
		}
		out.firstInclusive = Math.max(0, first - pad);
		out.lastExclusive = Math.min(visibleRowCount, last + pad);
	}

	private int lowerBoundBottomAtOrAfter(float viewTopY) {
		int lo = 0;
		int hi = visibleRowCount;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			float bottom = visibleTopY[mid] + visibleHeights[mid];
			if (bottom < viewTopY) {
				lo = mid + 1;
			} else {
				hi = mid;
			}
		}
		return lo;
	}

	private int upperBoundTopAtOrBefore(float viewBottomY) {
		int lo = 0;
		int hi = visibleRowCount;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (visibleTopY[mid] > viewBottomY) {
				hi = mid;
			} else {
				lo = mid + 1;
			}
		}
		return lo;
	}

	/** Hit-test in content-local Y; returns visible index or -1 (gaps between rows miss). */
	public int findVisibleRowAtY(float contentY) {
		if (visibleRowCount <= 0 || contentY < 0f) {
			return -1;
		}
		if (contentY > totalHeightPx + 0.001f) {
			return -1;
		}
		int lo = 0;
		int hi = visibleRowCount - 1;
		while (lo <= hi) {
			int mid = (lo + hi) >>> 1;
			float top = visibleTopY[mid];
			float bottom = top + visibleHeights[mid];
			if (contentY < top) {
				hi = mid - 1;
			} else if (contentY > bottom) {
				lo = mid + 1;
			} else {
				return mid;
			}
		}
		return -1;
	}

	public @Nullable TimelineVisibleRow rowAtContentY(float contentY, List<TimelineVisibleRow> rowsInOrder) {
		int v = findVisibleRowAtY(contentY);
		if (v < 0 || rowsInOrder == null) {
			return null;
		}
		int logical = logicalIndexForVisible(v);
		if (logical < 0 || logical >= rowsInOrder.size()) {
			return null;
		}
		return rowsInOrder.get(logical);
	}
}