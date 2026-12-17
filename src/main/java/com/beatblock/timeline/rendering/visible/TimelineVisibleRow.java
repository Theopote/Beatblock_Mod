package com.beatblock.timeline.rendering.visible;

import org.jspecify.annotations.Nullable;

/**
 * One logical timeline row in display order. {@code rowId} is stable for UI state; {@code trackId} is document authority when present.
 */
public final class TimelineVisibleRow {

	private final String rowId;
	private final @Nullable String trackId;
	private final TimelineVisibleRowKind kind;
	private final @Nullable String parentRowId;
	private final int depth;
	private final String displayName;
	private final String typeLabel;
	private final float rowHeightPx;
	private final boolean clipEditable;
	private final boolean renameable;
	/** Bridge to {@link com.beatblock.timeline.rendering.TimelineTrackMeta} index, or -1 when no fixed slot. */
	private final int legacyRowIndex;

	public TimelineVisibleRow(
		String rowId,
		@Nullable String trackId,
		TimelineVisibleRowKind kind,
		@Nullable String parentRowId,
		int depth,
		String displayName,
		String typeLabel,
		float rowHeightPx,
		boolean clipEditable,
		boolean renameable,
		int legacyRowIndex
	) {
		this.rowId = rowId;
		this.trackId = trackId;
		this.kind = kind;
		this.parentRowId = parentRowId;
		this.depth = depth;
		this.displayName = displayName != null ? displayName : "";
		this.typeLabel = typeLabel != null ? typeLabel : "";
		this.rowHeightPx = rowHeightPx;
		this.clipEditable = clipEditable;
		this.renameable = renameable;
		this.legacyRowIndex = legacyRowIndex;
	}

	public String rowId() { return rowId; }
	public @Nullable String trackId() { return trackId; }
	public TimelineVisibleRowKind kind() { return kind; }
	public @Nullable String parentRowId() { return parentRowId; }
	public int depth() { return depth; }
	public String displayName() { return displayName; }
	public String typeLabel() { return typeLabel; }
	public float rowHeightPx() { return rowHeightPx; }
	public boolean clipEditable() { return clipEditable; }
	public boolean renameable() { return renameable; }
	public int legacyRowIndex() { return legacyRowIndex; }

	public boolean hasLegacyRowIndex() {
		return legacyRowIndex >= 0;
	}
}