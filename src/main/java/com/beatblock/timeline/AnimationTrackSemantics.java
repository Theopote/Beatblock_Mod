package com.beatblock.timeline;

import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import org.jspecify.annotations.Nullable;

/**
 * EE.1: resolves which {@link AnimationStageBucket} a document track contributes to.
 * Legacy core IDs map explicitly; new dynamic ANIMATION tracks default to BLOCK.
 */
public final class AnimationTrackSemantics {

	private AnimationTrackSemantics() {}

	public static @Nullable AnimationStageBucket bucketFor(@Nullable Track track) {
		if (track == null) return null;
		String id = track.getId();
		if (id == null || id.isBlank()) return null;
		if (BuildLayerTrackSupport.isBuildLayerTrack(track)
			|| Timeline.TRACK_ID_BUILD_REVERSE.equals(id)) {
			return AnimationStageBucket.BUILD;
		}
		if (Timeline.TRACK_ID_ANIMATION_AUTO.equals(id)) {
			return AnimationStageBucket.AUTO;
		}
		if (track.getType() != TrackType.ANIMATION) {
			return null;
		}
		if (Timeline.TRACK_ID_ANIMATION_BLOCK.equals(id)
			|| Timeline.isBlockAnimationFeatureTrackId(id)
			|| DynamicAnimationTrackSupport.isDynamicAnimationTrack(track)) {
			return AnimationStageBucket.BLOCK;
		}
		return null;
	}
}