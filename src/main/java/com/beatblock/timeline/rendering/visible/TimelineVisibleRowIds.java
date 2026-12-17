package com.beatblock.timeline.rendering.visible;

import com.beatblock.timeline.rendering.TimelineTrackMeta;
import org.jspecify.annotations.Nullable;

/** EE-201: stable row identity (independent of legacy slot index). */
public final class TimelineVisibleRowIds {

	private TimelineVisibleRowIds() {}

	public static String documentTrack(String trackId) {
		return "doc:" + trackId;
	}

	public static String audioFeature(String featureKey) {
		return "feature:audio:" + featureKey;
	}

	public static String animationControl(String featureKey) {
		return "feature:anim_ctrl:" + featureKey;
	}

	public static String groupForLegacyRow(int legacyGroupRow) {
		if (legacyGroupRow == TimelineTrackMeta.ROW_AUDIO_GROUP) {
			return "group:audio";
		}
		if (legacyGroupRow == TimelineTrackMeta.ROW_ANIMATION_GROUP) {
			return "group:animation";
		}
		if (legacyGroupRow == TimelineTrackMeta.ROW_ACTION_GROUP) {
			return "group:action";
		}
		return "group:legacy:" + legacyGroupRow;
	}

	/** @deprecated transition only — prefer {@link #documentTrack} / feature ids */
	@Deprecated
	public static String legacyRow(int legacyRowIndex) {
		return "legacy:" + legacyRowIndex;
	}

	public static boolean isDocumentRowId(@Nullable String rowId) {
		return rowId != null && rowId.startsWith("doc:");
	}
}