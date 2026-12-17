package com.beatblock.timeline.interaction;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.rendering.EventRenderer;

/**
 * Hit-testing animation duration bars (not just the start dot).
 * BB-359: adaptive edge budget — short bars keep body/marker reachable.
 * BB-365: below {@link #NARROW_BAR_BODY_PRIORITY_PX}, prefer whole-bar move (EVENT).
 */
public final class AnimationEventBarHitTest {

	static final float EDGE_HIT_MAX_PX = 6f;
	static final float EDGE_HIT_MIN_PX = 2f;
	static final float MIN_CENTER_RESERVE_PX = 4f;
	/** Narrow bars: selection + whole move only; Marker/Trim via zoom or properties. */
	static final float NARROW_BAR_BODY_PRIORITY_PX = 16f;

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
		float markerHitPx = EventRenderer.impactMarkerHitPx();
		HitResult best = HitResult.empty();
		double bestScore = Double.MAX_VALUE;

		for (Clip clip : track.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				if (event == null || event.getType() != EventType.ANIMATION) {
					continue;
				}
				AnimationEventParams params = AnimationEventParams.fromParameterMap(event.getParameters());
				TimelineAnimationEvent anim = new TimelineAnimationEvent(
					event.getId(),
					event.getTimeSeconds(),
					params.durationSeconds(),
					params.animationType(),
					params.targetObject(),
					params.energy(),
					event.getParameters()
				);
				EffectiveTiming.DisplayInterval interval = EffectiveTiming.displayInterval(anim);
				double start = interval.startSeconds();
				double duration = interval.durationSeconds();
				double end = interval.endSeconds();
				float x0 = viewState.timeToScreen(start);
				float x1 = viewState.timeToScreen(end);
				float barWidth = Math.max(0f, x1 - x0);
				if (localX < x0 - 2f || localX > x1 + 2f) {
					continue;
				}

				HitResult body = HitResult.event(trackId, clip.getId(), event.getId(), start);
				double bodyScore = distanceToSegment(localX, x0, x1) + 1000.0; // body lowest priority

				boolean musical = ImpactAnchorTiming.usesMusicalImpact(
					params.animationType(), event.getParameters());
				boolean spatialGroup = isSpatialGroupBar(event.getParameters(), params, interval);
				// BB-421: group Effective bars — whole-move only; Trim via property panel.
				if (spatialGroup) {
					HitResult candidate = body;
					double candidateScore = bodyScore;
					if (musical && barWidth >= NARROW_BAR_BODY_PRIORITY_PX) {
						double impact = interval.musicImpactSeconds();
						float xImpact = viewState.timeToScreen(impact);
						double markerDist = Math.abs(localX - xImpact);
						if (markerDist <= markerHitPx) {
							candidate = HitResult.impactMarker(
								trackId, clip.getId(), event.getId(), impact);
							candidateScore = markerDist;
						}
					}
					if (candidateScore < bestScore) {
						bestScore = candidateScore;
						best = candidate;
					}
					continue;
				}
				if (!musical) {
					if (bodyScore < bestScore) {
						bestScore = bodyScore;
						best = body;
					}
					continue;
				}

				// BB-365: extremely narrow bars — keep body move reachable.
				if (barWidth < NARROW_BAR_BODY_PRIORITY_PX) {
					if (bodyScore < bestScore) {
						bestScore = bodyScore;
						best = body;
					}
					continue;
				}

				double motion = EffectiveTiming.motionDurationOf(
					event.getParameters(), params.durationSeconds());
				double offset = ImpactAnchorTiming.normalizedOffsetSeconds(
					event.getParameters(), Math.max(0.01, motion));
				double impact = interval.musicImpactSeconds();
				float xImpact = viewState.timeToScreen(impact);
				double markerDist = Math.abs(localX - xImpact);
				boolean onMarker = markerDist <= markerHitPx;

				float edgeBudget = adaptiveEdgeBudget(barWidth, markerHitPx);
				HitResult candidate = body;
				double candidateScore = bodyScore;

				if (onMarker) {
					candidate = HitResult.impactMarker(trackId, clip.getId(), event.getId(), impact);
					candidateScore = markerDist;
				}

				if (edgeBudget > 0f) {
					double leftDist = Math.abs(localX - x0);
					double rightDist = Math.abs(localX - x1);
					boolean zeroAnticipation = offset <= 1e-9;

					if (leftDist <= edgeBudget) {
						// Zero Anticipation: marker owns the shared left edge when inside diamond.
						if (!(zeroAnticipation && onMarker)) {
							if (leftDist < candidateScore
								|| (candidate.getHitType() == HitType.EVENT && leftDist <= edgeBudget)) {
								candidate = HitResult.animationTrimLeft(
									trackId, clip.getId(), event.getId(), start);
								candidateScore = leftDist;
							}
						}
					}
					if (rightDist <= edgeBudget) {
						if (!(onMarker && markerDist < rightDist)) {
							if (rightDist < candidateScore
								|| (candidate.getHitType() == HitType.EVENT && rightDist <= edgeBudget)) {
								candidate = HitResult.animationTrimRight(
									trackId, clip.getId(), event.getId(), end);
								candidateScore = rightDist;
							}
						}
					}
				}

				// Priority when scores tie: edge < marker < body already via score bias.
				if (candidateScore < bestScore) {
					bestScore = candidateScore;
					best = candidate;
				}
			}
		}
		return best;
	}

	/**
	 * Adaptive edge hit budget. Returns 0 when the bar is too narrow for both edges + center.
	 */
	static float adaptiveEdgeBudget(float barWidthPx, float markerHitPx) {
		if (!(barWidthPx > 0f)) {
			return 0f;
		}
		float centerNeed = Math.max(MIN_CENTER_RESERVE_PX, markerHitPx);
		float maxBothEdges = (barWidthPx - centerNeed) * 0.5f;
		if (maxBothEdges < EDGE_HIT_MIN_PX) {
			return 0f;
		}
		float byFraction = barWidthPx * 0.25f;
		return Math.min(EDGE_HIT_MAX_PX, Math.max(EDGE_HIT_MIN_PX, Math.min(byFraction, maxBothEdges)));
	}

	private static double distanceToSegment(float x, float x0, float x1) {
		if (x < x0) return x0 - x;
		if (x > x1) return x - x1;
		return 0.0;
	}

	/** Explicit span or Effective window wider than local motion → group spatial bar. */
	static boolean isSpatialGroupBar(
		java.util.Map<String, Object> rawParams,
		AnimationEventParams params,
		EffectiveTiming.DisplayInterval interval
	) {
		if (interval == null || params == null) return false;
		if (rawParams != null && rawParams.containsKey("propagationSpanSeconds")) {
			Object span = rawParams.get("propagationSpanSeconds");
			if (span instanceof Number n && n.doubleValue() >= 0.0) {
				return true;
			}
		}
		if (rawParams != null
			&& rawParams.get(EffectiveTiming.KEY_PROPAGATION_MAX_DELTA) instanceof Number n
			&& n.doubleValue() > 1e-9) {
			return true;
		}
		return interval.durationSeconds() > params.durationSeconds() + 1e-6;
	}
}
