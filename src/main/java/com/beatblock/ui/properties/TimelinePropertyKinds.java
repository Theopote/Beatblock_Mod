package com.beatblock.ui.properties;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.ui.presenter.EventPropertiesRef;

/**
 * 时间线选中目标与属性适配器之间的类型判定。
 */
public final class TimelinePropertyKinds {

	private TimelinePropertyKinds() {
	}

	public static boolean isAnimationRef(@org.jspecify.annotations.Nullable EventPropertiesRef ref) {
		return ref != null && ref.event() != null && ref.event().getType() == EventType.ANIMATION;
	}

	public static boolean isGlobalRef(@org.jspecify.annotations.Nullable EventPropertiesRef ref) {
		return ref != null && ref.event() != null && ref.event().getType() == EventType.GLOBAL;
	}

	public static boolean isCameraRef(@org.jspecify.annotations.Nullable EventPropertiesRef ref) {
		if (ref == null) {
			return false;
		}
		if (ref.event() == null) {
			return isCameraTrack(ref.track());
		}
		EventType type = ref.event().getType();
		return type == EventType.CAMERA_SEGMENT || type == EventType.CAMERA_KEYFRAME;
	}

	public static boolean isAudioClipRef(@org.jspecify.annotations.Nullable EventPropertiesRef ref) {
		return ref != null && ref.event() == null && isAudioTrack(ref.track());
	}

	public static boolean isBuildLayerClipRef(@org.jspecify.annotations.Nullable EventPropertiesRef ref) {
		return ref != null
			&& ref.event() == null
			&& ref.clip() != null
			&& BuildLayerTrackSupport.isBuildLayerTrack(ref.track());
	}

	public static boolean isAudioTrack(@org.jspecify.annotations.Nullable Track track) {
		return track != null && Timeline.TRACK_ID_AUDIO.equals(track.getId());
	}

	public static boolean isCameraTrack(@org.jspecify.annotations.Nullable Track track) {
		return track != null && Timeline.TRACK_ID_CAMERA.equals(track.getId());
	}

	public static boolean isGlobalTrack(@org.jspecify.annotations.Nullable Track track) {
		return track != null && Timeline.TRACK_ID_GLOBAL.equals(track.getId());
	}
}
