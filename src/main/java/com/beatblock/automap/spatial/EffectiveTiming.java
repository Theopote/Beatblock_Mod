package com.beatblock.automap.spatial;

import com.beatblock.timeline.TimelineAnimationEvent;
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

	private EffectiveTiming() {}

	public static double effectiveDuration(double motionDurationSeconds, double maxDeltaSeconds) {
		return Math.max(0.05, motionDurationSeconds) + Math.max(0.0, maxDeltaSeconds);
	}

	public static void writeInto(
		Map<String, Object> params,
		double motionDurationSeconds,
		double maxDeltaSeconds,
		ImpactAlign align
	) {
		if (params == null) return;
		params.put(KEY_MOTION_DURATION, Math.max(0.05, motionDurationSeconds));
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
			return Math.max(0.05, n.doubleValue());
		}
		return Math.max(0.05, fallback);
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
				return event.getTimeSeconds() + Math.max(0.05, n.doubleValue());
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
		double motion = Math.max(0.05, motionDurationSeconds);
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
}
