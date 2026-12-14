package com.beatblock.timeline.interaction;

import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.rendering.EventRenderer;

/**
 * Hit-testing animation duration bars (not just the start dot).
 * BB-354 priority on Musical bars: edge → marker → body.
 */
public final class AnimationEventBarHitTest {

	static final float EDGE_HIT_PX = 6f;

	private AnimationEventBarHitTest() {
	}

	public static HitResult hit(
		Timeline timeline,
		String trackId,
		float localX,
		TimelineViewState viewState
	) {
		if (timeline == null || trackId == null || viewState == null) {
			return HitResult.empty();
		}
		if (!Timeline.isAnimationEventsTrackId(trackId)) {
			return HitResult.empty();
		}
		Track track = timeline.getTrack(trackId);
		if (track == null) {
			return HitResult.empty();
		}
		float hitPx = EventRenderer.impactMarkerHitPx();
		HitResult bestEdge = HitResult.empty();
		double bestEdgeDist = Double.MAX_VALUE;
		HitResult bestMarker = HitResult.empty();
		double bestMarkerDist = Double.MAX_VALUE;
		HitResult bestBar = HitResult.empty();

		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.ANIMATION) {
					continue;
				}
				AnimationEventParams params = AnimationEventParams.fromParameterMap(event.getParameters());
				double start = event.getTimeSeconds();
				double duration = params.durationSeconds();
				double end = start + duration;
				float x0 = viewState.timeToScreen(start);
				float x1 = viewState.timeToScreen(end);
				if (localX < x0 - 2f || localX > x1 + 2f) {
					continue;
				}
				HitResult bar = HitResult.event(trackId, clip.getId(), event.getId(), start);
				bestBar = bar;

				boolean musical = ImpactAnchorTiming.usesMusicalImpact(
					params.animationType(), event.getParameters());
				if (musical) {
					double leftDist = Math.abs(localX - x0);
					if (leftDist <= EDGE_HIT_PX && leftDist < bestEdgeDist) {
						bestEdgeDist = leftDist;
						bestEdge = HitResult.animationTrimLeft(
							trackId, clip.getId(), event.getId(), start);
					}
					double rightDist = Math.abs(localX - x1);
					if (rightDist <= EDGE_HIT_PX && rightDist < bestEdgeDist) {
						bestEdgeDist = rightDist;
						bestEdge = HitResult.animationTrimRight(
							trackId, clip.getId(), event.getId(), end);
					}

					double offset = ImpactAnchorTiming.normalizedOffsetSeconds(
						event.getParameters(), duration);
					double impact = start + offset;
					float xImpact = viewState.timeToScreen(impact);
					double dist = Math.abs(localX - xImpact);
					if (dist <= hitPx && dist < bestMarkerDist) {
						bestMarkerDist = dist;
						bestMarker = HitResult.impactMarker(
							trackId, clip.getId(), event.getId(), impact);
					}
				}
			}
		}
		if (!bestEdge.isEmpty()) {
			return bestEdge;
		}
		if (!bestMarker.isEmpty()) {
			return bestMarker;
		}
		return bestBar;
	}
}
