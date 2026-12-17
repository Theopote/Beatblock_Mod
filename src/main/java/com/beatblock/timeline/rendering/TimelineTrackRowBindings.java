package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** EE.1: maps fixed UI row indices to document {@link Track} ids. */
public final class TimelineTrackRowBindings {

	private TimelineTrackRowBindings() {}

	public static @Nullable String trackIdForRow(
		int rowIndex,
		@Nullable Timeline timeline,
		@Nullable List<TrackDefinition> dynamicAnimationTracks
	) {
		if (timeline == null) return null;
		if (rowIndex == TimelineTrackMeta.ROW_ANIM_BLOCK) return Timeline.TRACK_ID_ANIMATION_BLOCK;
		if (rowIndex == TimelineTrackMeta.ROW_ANIM_AUTO) return Timeline.TRACK_ID_ANIMATION_AUTO;
		if (rowIndex == TimelineTrackMeta.ROW_CAMERA) return Timeline.TRACK_ID_CAMERA;
		if (rowIndex == TimelineTrackMeta.ROW_GLOBAL_EVENT) return Timeline.TRACK_ID_GLOBAL;
		if (rowIndex == TimelineTrackMeta.ROW_AUDIO_GROUP) return Timeline.TRACK_ID_AUDIO;
		if (TimelineTrackMeta.isDynamicAnimationSubRow(rowIndex) && dynamicAnimationTracks != null) {
			int slot = TimelineTrackMeta.dynamicAnimationSubRowSlot(rowIndex);
			if (slot >= 0 && slot < dynamicAnimationTracks.size()) {
				return dynamicAnimationTracks.get(slot).getKey();
			}
		}
		return null;
	}

	public static @Nullable Track trackForRow(
		int rowIndex,
		@Nullable Timeline timeline,
		@Nullable List<TrackDefinition> dynamicAnimationTracks
	) {
		String id = trackIdForRow(rowIndex, timeline, dynamicAnimationTracks);
		return id != null && timeline != null ? timeline.getTrack(id) : null;
	}

	public static List<TrackDefinition> buildDynamicAnimationTrackDefinitions(@Nullable Timeline timeline) {
		java.util.ArrayList<TrackDefinition> defs = new java.util.ArrayList<>();
		if (timeline == null) return defs;
		for (Track track : DynamicAnimationTrackSupport.listTracks(timeline)) {
			defs.add(new TrackDefinition(
				track.getId(),
				track.getName(),
				TrackDefinition.VisualType.ANIMATION_CLIP,
				TrackDefinition.GROUP_NONE,
				0xFF_66_AA_DD
			));
		}
		return defs;
	}

	public static boolean isDocumentBackedAnimationRow(int rowIndex) {
		return TimelineTrackMeta.isDynamicAnimationSubRow(rowIndex);
	}
}