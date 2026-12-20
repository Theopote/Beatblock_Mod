package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;
import org.jspecify.annotations.Nullable;

/**
 * Animation clip split safety (EE.3.1 / NLE-4).
 * <p>
 * Single-owned stage-animation clips hold exactly one {@link EventType#ANIMATION} event sized to
 * the clip. Partitioning them at an interior time leaves one side without an animation event,
 * which looks like a valid rectangle but does not play. Multi-event animation clips may split
 * only when both resulting sides keep at least one stage-animation event.
 * <p>
 * Build-layer binding events also use {@link EventType#ANIMATION} with {@code layerBound=true};
 * those clips are excluded here so layer split/rebind keeps working.
 */
public final class AnimationClipSplitSupport {

	private AnimationClipSplitSupport() {}

	public static boolean appliesTo(@Nullable Clip clip) {
		// Build-layer clips (any layerBound event) keep ordinary SplitClipCommand partition + rebind.
		if (hasLayerBoundEvent(clip)) {
			return false;
		}
		return stageAnimationEventCount(clip) > 0;
	}

	public static boolean supportsSplit(@Nullable Clip clip, double splitTimeSeconds) {
		return refuseReason(clip, splitTimeSeconds) == null;
	}

	public static @Nullable String refuseReason(@Nullable Clip clip, double splitTimeSeconds) {
		if (clip == null) {
			return "missing clip";
		}
		int count = stageAnimationEventCount(clip);
		if (count <= 0) {
			return null;
		}
		if (count == 1 || isSingleOwnedStageAnimation(clip)) {
			return "single-owned animation clip cannot split";
		}
		int left = 0;
		int right = 0;
		for (TimelineEvent event : clip.getEvents()) {
			if (!isStageAnimationEvent(event)) {
				continue;
			}
			if (event.getTimeSeconds() >= splitTimeSeconds) {
				right++;
			} else {
				left++;
			}
		}
		if (left == 0 || right == 0) {
			return "animation split would leave one side without animation events";
		}
		return null;
	}

	private static boolean isSingleOwnedStageAnimation(@Nullable Clip clip) {
		if (clip == null) {
			return false;
		}
		int stage = 0;
		for (TimelineEvent event : clip.getEvents()) {
			if (event == null) {
				continue;
			}
			if (event.getType() != EventType.ANIMATION) {
				return false;
			}
			if (isLayerBoundFlag(event)) {
				return false;
			}
			stage++;
			if (stage > 1) {
				return false;
			}
		}
		return stage == 1;
	}

	private static int stageAnimationEventCount(@Nullable Clip clip) {
		if (clip == null) {
			return 0;
		}
		int count = 0;
		for (TimelineEvent event : clip.getEvents()) {
			if (isStageAnimationEvent(event)) {
				count++;
			}
		}
		return count;
	}

	private static boolean isStageAnimationEvent(@Nullable TimelineEvent event) {
		return event != null
			&& event.getType() == EventType.ANIMATION
			&& !isLayerBoundFlag(event);
	}

	private static boolean hasLayerBoundEvent(@Nullable Clip clip) {
		if (clip == null) {
			return false;
		}
		for (TimelineEvent event : clip.getEvents()) {
			if (isLayerBoundFlag(event)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isLayerBoundFlag(@Nullable TimelineEvent event) {
		if (event == null) {
			return false;
		}
		Object bound = event.getParameter("layerBound");
		return bound != null && "true".equalsIgnoreCase(String.valueOf(bound).trim());
	}
}
