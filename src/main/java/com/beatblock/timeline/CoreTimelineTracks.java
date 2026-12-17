package com.beatblock.timeline;

import org.jspecify.annotations.Nullable;

/**
 * EE.1: protected core tracks that must survive delete operations.
 */
public final class CoreTimelineTracks {

	private CoreTimelineTracks() {}

	public static boolean isProtectedFromDeletion(@Nullable String trackId) {
		if (trackId == null || trackId.isBlank()) return true;
		return Timeline.TRACK_ID_AUDIO.equals(trackId)
			|| Timeline.TRACK_ID_ANIMATION_BLOCK.equals(trackId)
			|| Timeline.TRACK_ID_ANIMATION_AUTO.equals(trackId)
			|| Timeline.TRACK_ID_CAMERA.equals(trackId)
			|| Timeline.TRACK_ID_GLOBAL.equals(trackId)
			|| Timeline.TRACK_ID_BUILD_REVERSE.equals(trackId);
	}
}