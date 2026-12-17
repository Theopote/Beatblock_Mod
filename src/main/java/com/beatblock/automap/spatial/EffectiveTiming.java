package com.beatblock.automap.spatial;

import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.payload.StageEventPayload;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * AE.3.1/3.2: shared effective interval keys for Seek / Export / conflict.
 * <p>
 * {@code T_effective = T_motion + max(Δt_i)}.
 * Group (intra-object) events bake {@code durationSeconds = T_effective} at compile time;
 * local motion curves still read {@link #KEY_MOTION_DURATION}.
 */
	public final class EffectiveTiming {

		public static final String KEY_MOTION_DURATION = "motionDurationSeconds";
		public static final String KEY_PROPAGATION_MAX_DELTA = "propagationMaxDeltaSeconds";
		public static final String KEY_EFFECTIVE_DURATION = "effectiveDurationSeconds";
		public static final String KEY_IMPACT_ALIGN = "impactAlign";

		/** Shared local-motion floor (bake / display / engine). Group effective floor stays {@link #MIN_EFFECTIVE_MOTION_SECONDS}. */
		public static final double MIN_LOCAL_MOTION_SECONDS = 0.01;
		/** Group effective-duration motion floor (BB-343 / Seek·Export windows). */
		public static final double MIN_EFFECTIVE_MOTION_SECONDS = 0.05;

		private EffectiveTiming() {}

		public static double effectiveDuration(double motionDurationSeconds, double maxDeltaSeconds) {
			return Math.max(MIN_EFFECTIVE_MOTION_SECONDS, motionDurationSeconds) + Math.max(0.0, maxDeltaSeconds);
		}

		public static void writeInto(
			Map<String, Object> params,
			double motionDurationSeconds,
			double maxDeltaSeconds,
			ImpactAlign align
		) {
			if (params == null) return;
			// BB-425: store local motion with the shared 0.01 floor; effectiveDuration still uses 0.05.
			params.put(KEY_MOTION_DURATION, Math.max(MIN_LOCAL_MOTION_SECONDS, motionDurationSeconds));
			params.put(KEY_PROPAGATION_MAX_DELTA, Math.max(0.0, maxDeltaSeconds));
			params.put(KEY_EFFECTIVE_DURATION, effectiveDuration(motionDurationSeconds, maxDeltaSeconds));
			if (align != null) {
				params.put(KEY_IMPACT_ALIGN, align.name());
			}
		}

			/**
			 * Local motion length. Does not raise short TRANSIENT durations to the 0.05 group floor —
			 * that floor applies only when baking {@link #effectiveDuration}.
			 */
			public static double motionDurationOf(@Nullable Map<String, Object> params, double fallback) {
				if (params != null && params.get(KEY_MOTION_DURATION) instanceof Number n) {
					return Math.max(0.0, n.doubleValue());
				}
				return Math.max(0.0, fallback);
			}

	public static double maxDeltaOf(@Nullable Map<String, Object> params) {
		if (params != null && params.get(KEY_PROPAGATION_MAX_DELTA) instanceof Number n) {
			return Math.max(0.0, n.doubleValue());
		}
		return 0.0;
	}

		public static double effectiveDurationOf(@Nullable Map<String, Object> params, double fallback) {
			if (params != null && params.get(KEY_EFFECTIVE_DURATION) instanceof Number n) {
				return Math.max(MIN_EFFECTIVE_MOTION_SECONDS, n.doubleValue());
			}
			return Math.max(MIN_EFFECTIVE_MOTION_SECONDS, fallback);
		}

			/**
			 * Seek / Export window end: prefer baked {@link #KEY_EFFECTIVE_DURATION} when present.
			 * Without a baked key, use the event's nominal duration as-is (do not clamp short
			 * TRANSIENT Impacts up to the 0.05 motion floor — that broke BB-343 export crossing).
			 */
			public static double endTimeSeconds(@Nullable TimelineAnimationEvent event) {
				if (event == null) return 0.0;
				Map<String, Object> params = event.getParameters();
				if (params != null && params.get(KEY_EFFECTIVE_DURATION) instanceof Number n) {
					return event.getTimeSeconds() + Math.max(MIN_EFFECTIVE_MOTION_SECONDS, n.doubleValue());
				}
				return event.getTimeSeconds() + Math.max(0.0, event.getDurationSeconds());
			}

	/**
	 * Bake effective duration into the timeline event when params already carry max-delta,
	 * keeping local motion in {@link #KEY_MOTION_DURATION}.
	 */
	public static TimelineAnimationEvent bakeEventDuration(@Nullable TimelineAnimationEvent event) {
		if (event == null) return null;
		Map<String, Object> params = event.getParameters();
		double effective = effectiveDurationOf(params, Double.NaN);
		if (!Double.isFinite(effective)) {
			return event;
		}
		if (Math.abs(effective - event.getDurationSeconds()) < 1e-9) {
			return event;
		}
		Map<String, Object> mutable = new HashMap<>(params);
		if (!(mutable.get(KEY_MOTION_DURATION) instanceof Number)) {
			mutable.put(KEY_MOTION_DURATION, event.getDurationSeconds());
		}
		mutable.put(KEY_EFFECTIVE_DURATION, effective);
		return new TimelineAnimationEvent(
			event.getEventId(),
			event.getTimeSeconds(),
			effective,
			event.getAnimationTypeId(),
			event.getTargetObjectId(),
			event.getEnergy(),
			mutable
		);
	}

	/**
	 * Bake from a computed offset table (group / motif expand).
	 */
	public static TimelineAnimationEvent bakeFromTable(
		@Nullable TimelineAnimationEvent event,
		@Nullable SpatialOffsetTable table,
		double motionDurationSeconds,
		ImpactAlign align
	) {
		if (event == null) return null;
		double motion = Math.max(MIN_LOCAL_MOTION_SECONDS, motionDurationSeconds);
		double maxDelta = table != null ? table.maxDeltaSeconds() : 0.0;
		double effective = effectiveDuration(motion, maxDelta);
		Map<String, Object> mutable = new HashMap<>(event.getParameters());
		writeInto(mutable, motion, maxDelta, align != null ? align : ImpactAlign.FIRST);
		return new TimelineAnimationEvent(
			event.getEventId(),
			event.getTimeSeconds(),
			effective,
			event.getAnimationTypeId(),
			event.getTargetObjectId(),
			event.getEnergy(),
			mutable
		);
	}

	/**
	 * AE.3.3 timeline / hit-test window for one authored (or compiled) event.
	 * Prefer baked Effective Start/End keys; else estimate from SpatialParams span + align.
	 */
	public record DisplayInterval(double startSeconds, double endSeconds, double musicImpactSeconds) {
		public double durationSeconds() {
			return Math.max(0.0, endSeconds - startSeconds);
		}
	}

	public static DisplayInterval displayInterval(@Nullable TimelineAnimationEvent event) {
		if (event == null) {
			return new DisplayInterval(0.0, 0.0, 0.0);
		}
		Map<String, Object> params = event.getParameters();
		if (params.get(IntraObjectSpatialBake.KEY_EFFECTIVE_START) instanceof Number startN
			&& params.get(KEY_EFFECTIVE_DURATION) instanceof Number durN) {
			double start = Math.max(0.0, startN.doubleValue());
			double dur = Math.max(0.0, durN.doubleValue());
			double impact = params.get(IntraObjectSpatialBake.KEY_MUSIC_IMPACT_TIME) instanceof Number n
				? n.doubleValue()
				: start + ImpactAnchorTiming.normalizedOffsetSeconds(params, motionDurationOf(params, dur));
			return new DisplayInterval(start, start + dur, impact);
		}

		SpatialParams spatial = resolveSpatial(event);
		double motion = motionDurationOf(params, event.getDurationSeconds());
		if (!(params.get(KEY_MOTION_DURATION) instanceof Number)
			&& params.containsKey(KEY_EFFECTIVE_DURATION)) {
			motion = Math.max(0.0, event.getDurationSeconds() - maxDeltaOf(params));
		}
		double maxDelta = spatial.hasExplicitSpan()
			? spatial.propagationSpanSeconds()
			: maxDeltaOf(params);
		double anticipation = ImpactAnchorTiming.normalizedOffsetSeconds(
			params, Math.max(MIN_LOCAL_MOTION_SECONDS, motion));
		double musicImpact = event.getTimeSeconds() + anticipation;
		// BB-425: estimate uses the same max-span contract as bake when near t=0.
		double available = musicImpact - anticipation;
		maxDelta = IntraObjectSpatialBake.allowedMaxDelta(spatial.impactAlign(), available, maxDelta);
		double alignDelta = switch (spatial.impactAlign()) {
			case FIRST -> 0.0;
			case MID -> maxDelta * 0.5;
			case LAST -> maxDelta;
		};
		double start = Math.max(0.0, musicImpact - anticipation - alignDelta);
		double end = start + Math.max(MIN_LOCAL_MOTION_SECONDS, motion) + Math.max(0.0, maxDelta);
		return new DisplayInterval(start, end, musicImpact);
	}

	private static SpatialParams resolveSpatial(TimelineAnimationEvent event) {
		if (event.getPayload() instanceof StageEventPayload.Animate animate) {
			return animate.spatial();
		}
		return SpatialParams.fromMap(event.getParameters());
	}
}
