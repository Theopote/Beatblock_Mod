package com.beatblock.automap.spatial;

import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import org.jspecify.annotations.Nullable;

/**
 * Compatibility map from existing Motif / Dispatch enums onto AE.3.1 propagation kinds.
 */
public final class SpatialMotifMapping {

	private SpatialMotifMapping() {}

	public static PropagationKind kindOf(@Nullable SpatialMotifId motifId) {
		if (motifId == null) return PropagationKind.LINEAR;
		return switch (motifId) {
			case CASCADE, WAVE, SWEEP, CHASE, ECHO -> PropagationKind.LINEAR;
			case CONVERGE, DIVERGE, RIPPLE, GATHER, EXPLODE -> PropagationKind.RADIAL;
			case ALTERNATE -> PropagationKind.ALTERNATE;
			case SPIRAL -> PropagationKind.RADIAL;
		};
	}

	public static PropagationMode modeOf(@Nullable SpatialMotifId motifId) {
		if (motifId == null) return PropagationMode.BY_ORDER;
		return switch (motifId) {
			case CASCADE, CHASE, ECHO, SPIRAL, ALTERNATE -> PropagationMode.BY_ORDER;
			case WAVE, SWEEP, RIPPLE, CONVERGE, DIVERGE, GATHER, EXPLODE -> PropagationMode.BY_DISTANCE;
		};
	}

	public static DistanceMetric distanceMetricOf(@Nullable SpatialMotifId motifId) {
		if (motifId == null) return DistanceMetric.HORIZONTAL;
		return switch (motifId) {
			case CONVERGE, DIVERGE, GATHER, EXPLODE -> DistanceMetric.WORLD3D;
			default -> DistanceMetric.HORIZONTAL;
		};
	}

	public static PropagationRequest fromMotif(
		SpatialMotifId motifId,
		@Nullable MotifAxis axis,
		double propagationDelaySeconds,
		boolean reverse
	) {
		PropagationKind kind = kindOf(motifId);
		PropagationMode mode = modeOf(motifId);
		MotifAxisKind axisKind = MotifAxisKind.fromMotifAxis(axis);
		DistanceMetric metric = distanceMetricOf(motifId);
		double step = Math.max(0.0, propagationDelaySeconds);
			// CONVERGE/GATHER default to outer→center; user reverse XOR flips to explode outward (BB-409).
			boolean inwardDefault = motifId == SpatialMotifId.CONVERGE || motifId == SpatialMotifId.GATHER;
			boolean effectiveReverse = inwardDefault ^ reverse;
		boolean preserve = motifId == SpatialMotifId.SPIRAL
			|| motifId == SpatialMotifId.CHASE
			|| motifId == SpatialMotifId.ECHO;
		if (mode == PropagationMode.BY_ORDER) {
			return new PropagationRequest(
				mode, kind, axisKind, metric, 0.0, step, effectiveReverse, ImpactAlign.FIRST, null, preserve);
		}
		// BY_DISTANCE legacy: step in stepSeconds, span filled by withParticipantCount.
		return new PropagationRequest(
			mode, kind, axisKind, metric, 0.0, step, effectiveReverse, ImpactAlign.FIRST, null, false);
	}

	/** Expand legacy Motif step×(N-1) into an explicit total span for BY_DISTANCE. */
	public static PropagationRequest withParticipantCount(PropagationRequest base, int participantCount) {
		if (base == null) {
			return PropagationRequest.byOrderStep(0.0, MotifAxisKind.X, false);
		}
		int n = Math.max(1, participantCount);
		if (base.needsLegacySpanExpand()) {
			double span = base.stepSeconds() * Math.max(1, n - 1);
			return new PropagationRequest(
				base.mode(), base.kind(), base.axis(), base.distanceMetric(),
				span, -1.0, base.reverse(), base.impactAlign(), base.explicitCenter(),
				base.preserveInputOrder());
		}
		if (base.mode() == PropagationMode.BY_ORDER && base.usesExplicitStep()) {
			double span = base.stepSeconds() * Math.max(0, n - 1);
			return new PropagationRequest(
				base.mode(), base.kind(), base.axis(), base.distanceMetric(),
				span, base.stepSeconds(), base.reverse(), base.impactAlign(), base.explicitCenter(),
				base.preserveInputOrder());
		}
		return base;
	}

		public static PropagationRequest fromDispatchMode(
			@Nullable SpatialDispatchMode mode,
			@Nullable MotifAxisKind axis,
			double stepOrSpanSeconds,
			boolean reverse,
			boolean treatAsTotalSpan
		) {
			return fromDispatchMode(mode, axis, stepOrSpanSeconds, reverse, treatAsTotalSpan, ImpactAlign.FIRST);
		}

		public static PropagationRequest fromDispatchMode(
			@Nullable SpatialDispatchMode mode,
			@Nullable MotifAxisKind axis,
			double stepOrSpanSeconds,
			boolean reverse,
			boolean treatAsTotalSpan,
			@Nullable ImpactAlign impactAlign
		) {
			ImpactAlign align = impactAlign != null ? impactAlign : ImpactAlign.FIRST;
			SpatialDispatchMode resolved = mode != null ? mode : SpatialDispatchMode.SEQUENTIAL;
			double safe = Double.isFinite(stepOrSpanSeconds) ? Math.max(0.0, stepOrSpanSeconds) : 0.0;
			MotifAxisKind axisKind = axis != null ? axis : MotifAxisKind.X;
			return switch (resolved) {
				case ALL -> new PropagationRequest(
					PropagationMode.BY_ORDER, PropagationKind.SIMULTANEOUS,
					axisKind, DistanceMetric.HORIZONTAL,
					0.0, 0.0, reverse, align, null, false);
				case SEQUENTIAL -> treatAsTotalSpan
					? new PropagationRequest(
						PropagationMode.BY_DISTANCE, PropagationKind.LINEAR,
						axisKind, DistanceMetric.HORIZONTAL,
						safe, -1.0, reverse, align, null, false)
					: new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.LINEAR,
						axisKind, DistanceMetric.HORIZONTAL,
						0.0, safe, reverse, align, null, false);
				case RADIAL -> new PropagationRequest(
					PropagationMode.BY_DISTANCE, PropagationKind.RADIAL,
					MotifAxisKind.RADIAL, DistanceMetric.HORIZONTAL,
					safe, -1.0, reverse, align, null, false);
				// BB-417: treatAsTotalSpan uses span + rank-equalized steps; else stepwise delay.
				case SPIRAL -> treatAsTotalSpan
					? new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.LINEAR,
						MotifAxisKind.X, DistanceMetric.HORIZONTAL,
						safe, -1.0, reverse, align, null, true)
					: new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.LINEAR,
						MotifAxisKind.X, DistanceMetric.HORIZONTAL,
						0.0, safe, reverse, align, null, true);
				case RANDOM -> treatAsTotalSpan
					? new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.LINEAR,
						MotifAxisKind.X, DistanceMetric.HORIZONTAL,
						safe, -1.0, reverse, align, null, true)
					: new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.LINEAR,
						MotifAxisKind.X, DistanceMetric.HORIZONTAL,
						0.0, safe, reverse, align, null, true);
				case MIRROR -> treatAsTotalSpan
					? new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.MIRROR,
						axisKind, DistanceMetric.HORIZONTAL,
						safe, -1.0, reverse, align, null, false)
					: new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.MIRROR,
						axisKind, DistanceMetric.HORIZONTAL,
						0.0, safe, reverse, align, null, false);
				case ALTERNATE -> treatAsTotalSpan
					? new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.ALTERNATE,
						axisKind, DistanceMetric.HORIZONTAL,
						safe, -1.0, reverse, align, null, false)
					: new PropagationRequest(
						PropagationMode.BY_ORDER, PropagationKind.ALTERNATE,
						axisKind, DistanceMetric.HORIZONTAL,
						0.0, safe, reverse, align, null, false);
			};
		}
	}
