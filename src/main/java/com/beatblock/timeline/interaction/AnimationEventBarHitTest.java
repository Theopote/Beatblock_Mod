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
 */
public final class AnimationEventBarHitTest {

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

				if (ImpactAnchorTiming.usesMusicalImpact(params.animationType(), event.getParameters())) {
					double offset = ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), duration);
					double impact = start + offset;
					float xImpact = viewState.timeToScreen(impact);
					double dist = Math.abs(localX - xImpact);
					if (dist <= hitPx && dist < bestMarkerDist) {
						bestMarkerDist = dist;
						bestMarker = HitResult.impactMarker(trackId, clip.getId(), event.getId(), impact);
					}
				}
			}
		}
		if (!bestMarker.isEmpty()) {
			return bestMarker;
		}
		return bestBar;
	}
}