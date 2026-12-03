package com.beatblock.video;

/**
 * Creator-facing video export range selection modes (see {@code docs/video-export.md}).
 * The export engine itself still consumes resolved {@code [startSeconds, endSeconds)};
 * modes only compute those endpoints cleanly from Timeline / Loop / Marker state.
 */
public enum VideoExportRangeMode {
	ENTIRE_TIMELINE("beatblock.export.range_mode.entire"),
	CURRENT_LOOP("beatblock.export.range_mode.loop"),
	BETWEEN_MARKERS("beatblock.export.range_mode.markers"),
	CUSTOM("beatblock.export.range_mode.custom");

	private final String labelKey;

	VideoExportRangeMode(String labelKey) {
		this.labelKey = labelKey;
	}

	public String labelKey() {
		return labelKey;
	}

	public static VideoExportRangeMode fromIndex(int index) {
		VideoExportRangeMode[] values = values();
		if (index < 0 || index >= values.length) {
			return ENTIRE_TIMELINE;
		}
		return values[index];
	}
}
