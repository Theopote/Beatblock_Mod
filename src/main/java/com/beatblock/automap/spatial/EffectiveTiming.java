package com.beatblock.automap.spatial;

import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.payload.StageEventPayload;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * AE.3.1/3.2 / AE.3.4.2 BB-432: shared timing contract for bake / display / Seek / Export.
 * <p>
 * Three distinct lengths (do not conflate):
 * <ul>
 *   <li><b>Local motion</b> — visual curve length; floor {@link #MIN_LOCAL_MOTION_SECONDS} (0.01).</li>
 *   <li><b>Event effective interval</b> — {@code T_motion + max(Δt_i)}; stored as
 *       {@link #KEY_EFFECTIVE_DURATION} and event {@code durationSeconds}. Short Pulses are
 *       <em>not</em> raised to 0.05.</li>
 *   <li><b>Runtime retention window</b> — Seek/Export hold floor {@link #MIN_EFFECTIVE_MOTION_SECONDS}
 *       (0.05); applied only via {@link #retentionWindowDuration} / {@link #endTimeSeconds}.</li>
 * </ul>
 */
public final class EffectiveTiming {

	public static final String KEY_MOTION_DURATION = "motionDurationSeconds";
	public static final String KEY_PROPAGATION_MAX_DELTA = "propagationMaxDeltaSeconds";
	public static final String KEY_EFFECTIVE_DURATION = "effectiveDurationSeconds";
	public static final String KEY_IMPACT_ALIGN = "impactAlign";

	/** Shared local-motion floor (bake / display / engine). */
	public static final double MIN_LOCAL_MOTION_SECONDS = 0.01;
	/** Runtime retention floor for Seek·Export windows only (BB-343 / BB-432). */
	public static final double MIN_EFFECTIVE_MOTION_SECONDS = 0.05;

	private EffectiveTiming() {}

	/**
	 * Authoritative event effective interval: floored local motion + propagation span.
	 * Does not apply the 0.05 retention floor (BB-432).
	 */
	public static double effectiveDuration(double motionDurationSeconds, double maxDeltaSeconds) {
		return eventIntervalDuration(motionDurationSeconds, maxDeltaSeconds);
	}

	/** Same as {@link #effectiveDuration}; named for call sites that want the BB-432 vocabulary. */
	public static double eventIntervalDuration(double motionDurationSeconds, double maxDeltaSeconds) {
		return Math.max(MIN_LOCAL_MOTION_SECONDS, motionDurationSeconds) + Math.max(0.0, maxDeltaSeconds);
	}

	/**
	 * Seek / Export retention hold: at least {@link #MIN_EFFECTIVE_MOTION_SECONDS}, without rewriting
	 * the authored or baked event interval.
	 */
	public static double retentionWindowDuration(double eventIntervalSeconds) {
		return Math.max(MIN_EFFECTIVE_MOTION_SECONDS, Math.max(0.0, eventIntervalSeconds));
	}

	public static void writeInto(
		Map<String, Object> params,
		double motionDurationSeconds,
		double maxDeltaSeconds,
		ImpactAlign align
	) {
		if (params == null) return;
		double motion = Math.max(MIN_LOCAL_MOTION_SECONDS, motionDurationSeconds);
		params.put(KEY_MOTION_DURATION, motion);
		params.put(KEY_PROPAGATION_MAX_DELTA, Math.max(0.0, maxDeltaSeconds));
		params.put(KEY_EFFECTIVE_DURATION, eventIntervalDuration(motion, maxDeltaSeconds));
		if (align != null) {
			params.put(KEY_IMPACT_ALIGN, align.name());
		}
	}

	/**
	 * Local motion length. Does not raise short TRANSIENT durations to the 0.05 retention floor.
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

	/**
	 * Read stored / fallback event interval. Does not apply retention floor (BB-432).
	 */
	public static double effectiveDurationOf(@Nullable Map<String, Object> params, double fallback) {
		if (params != null && params.get(KEY_EFFECTIVE_DURATION) instanceof Number n) {
			return Math.max(0.0, n.doubleValue());
		}
		return Math.max(0.0, fallback);
	}

	/**
	 * Seek / Export window end: prefer baked {@link #KEY_EFFECTIVE_DURATION} with retention floor.
	 * Without a baked key, use the event's nominal duration as-is (do not clamp short
	 * TRANSIENT Impacts up to the 0.05 motion floor — that broke BB-343 export crossing).
	 */
	public static double endTimeSeconds(@Nullable TimelineAnimationEvent event) {
		if (event == null) return 0.0;
		Map<String, Object> params = event.getParameters();
		if (params != null && params.get(KEY_EFFECTIVE_DURATION) instanceof Number n) {
			return event.getTimeSeconds() + retentionWindowDuration(n.doubleValue());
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
		double effective = eventIntervalDuration(motion, maxDelta);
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
		double end = start + eventIntervalDuration(motion, maxDelta);
		return new DisplayInterval(start, end, musicImpact);
	}

	private static SpatialParams resolveSpatial(TimelineAnimationEvent event) {
		if (event.getPayload() instanceof StageEventPayload.Animate animate) {
			return animate.spatial();
		}
		return SpatialParams.fromMap(event.getParameters());
	}
}
