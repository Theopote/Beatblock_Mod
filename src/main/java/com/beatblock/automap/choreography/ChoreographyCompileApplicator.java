package com.beatblock.automap.choreography;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.generation.ContentReplacePolicy;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import org.jspecify.annotations.Nullable;

/** 将 {@link ContentReplacePolicy} 应用到 Timeline 轨道清理。 */
public final class ChoreographyCompileApplicator {

	private ChoreographyCompileApplicator() {}

	static void applyAnimation(Timeline timeline, ContentReplacePolicy policy) {
		applyAnimation(timeline, policy, null);
	}

	static void applyAnimation(
		Timeline timeline,
		ContentReplacePolicy policy,
		@Nullable TimelineTrackListState trackListState
	) {
		if (timeline == null || policy == null) return;
		if (isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_ANIMATION_AUTO)
			&& isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_ANIMATION_BLOCK)) {
			return;
		}
		if (policy instanceof ContentReplacePolicy.Append) return;
		if (policy instanceof ContentReplacePolicy.ReplaceAll) {
			if (!isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_ANIMATION_AUTO)) {
				timeline.clearAutoAnimationEvents();
			}
			if (!isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_ANIMATION_BLOCK)) {
				timeline.clearBlockAnimationEvents();
			}
			return;
		}
		if (!isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_ANIMATION_AUTO)) {
			timeline.applyContentReplacePolicy(Timeline.TRACK_ID_ANIMATION_AUTO, policy);
		}
	}

	static void applyCamera(Timeline timeline, ContentReplacePolicy policy) {
		applyCamera(timeline, policy, null);
	}

	static void applyCamera(
		Timeline timeline,
		ContentReplacePolicy policy,
		@Nullable TimelineTrackListState trackListState
	) {
		if (timeline == null || policy == null) return;
		if (isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_CAMERA)) {
			return;
		}
		if (policy instanceof ContentReplacePolicy.Append) return;
		if (policy instanceof ContentReplacePolicy.ReplaceAll) {
			timeline.clearCameraKeyframes();
			return;
		}
		timeline.applyContentReplacePolicy(Timeline.TRACK_ID_CAMERA, policy);
	}

	static void applyVfx(Timeline timeline, ContentReplacePolicy policy) {
		applyVfx(timeline, policy, null);
	}

	static void applyVfx(
		Timeline timeline,
		ContentReplacePolicy policy,
		@Nullable TimelineTrackListState trackListState
	) {
		if (timeline == null || policy == null) return;
		if (isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_GLOBAL)) {
			return;
		}
		if (policy instanceof ContentReplacePolicy.Append) return;
		if (policy instanceof ContentReplacePolicy.ReplaceAll) {
			timeline.clearGlobalEvents();
			return;
		}
		timeline.applyContentReplacePolicy(Timeline.TRACK_ID_GLOBAL, policy);
	}

	/** Visible to Smart Auto-Map engine for locked-track guards (BB-223). */
	public static boolean isTrackLocked(
		@Nullable Timeline timeline,
		@Nullable TimelineTrackListState trackListState,
		@Nullable String trackId
	) {
		return TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, trackId);
	}
}
