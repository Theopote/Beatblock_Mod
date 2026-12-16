package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

/**
 * Deterministic spatial propagation request (AE.3.1).
 * <p>
 * {@code spanSeconds} is the total first→last trigger span. When {@code stepSeconds >= 0}
 * and mode is {@link PropagationMode#BY_ORDER}, step is the per-rank delay.
 * When {@code preserveInputOrder}, BY_ORDER uses list order (CHASE / SPIRAL pre-sort).
 * For BY_DISTANCE from Motif legacy: {@code spanSeconds==0 && stepSeconds>=0} means
 * expand span to {@code step*(N-1)} in {@link SpatialMotifMapping#withParticipantCount}.
 */
public record PropagationRequest(
	PropagationMode mode,
	PropagationKind kind,
	MotifAxisKind axis,
	DistanceMetric distanceMetric,
	double spanSeconds,
	double stepSeconds,
	boolean reverse,
	ImpactAlign impactAlign,
	@Nullable Vec3d explicitCenter,
	boolean preserveInputOrder
) {
	public PropagationRequest {
		mode = mode != null ? mode : PropagationMode.BY_ORDER;
		kind = kind != null ? kind : PropagationKind.LINEAR;
		axis = axis != null ? axis : MotifAxisKind.X;
		distanceMetric = distanceMetric != null ? distanceMetric : DistanceMetric.HORIZONTAL;
		spanSeconds = Math.max(0.0, spanSeconds);
		impactAlign = impactAlign != null ? impactAlign : ImpactAlign.FIRST;
	}

	/** Back-compat 9-arg form. */
	public PropagationRequest(
		PropagationMode mode,
		PropagationKind kind,
		MotifAxisKind axis,
		DistanceMetric distanceMetric,
		double spanSeconds,
		double stepSeconds,
		boolean reverse,
		ImpactAlign impactAlign,
		@Nullable Vec3d explicitCenter
	) {
		this(mode, kind, axis, distanceMetric, spanSeconds, stepSeconds, reverse, impactAlign, explicitCenter, false);
	}

	public static PropagationRequest byOrderStep(double stepSeconds, MotifAxisKind axis, boolean reverse) {
		return new PropagationRequest(
			PropagationMode.BY_ORDER, PropagationKind.LINEAR, axis, DistanceMetric.HORIZONTAL,
			0.0, Math.max(0.0, stepSeconds), reverse, ImpactAlign.FIRST, null, false);
	}

	public static PropagationRequest byOrderPreserving(double stepSeconds, boolean reverse) {
		return new PropagationRequest(
			PropagationMode.BY_ORDER, PropagationKind.LINEAR, MotifAxisKind.X, DistanceMetric.HORIZONTAL,
			0.0, Math.max(0.0, stepSeconds), reverse, ImpactAlign.FIRST, null, true);
	}

	public static PropagationRequest byDistanceSpan(
		PropagationKind kind,
		MotifAxisKind axis,
		DistanceMetric metric,
		double spanSeconds,
		boolean reverse
	) {
		return new PropagationRequest(
			PropagationMode.BY_DISTANCE, kind, axis, metric,
			Math.max(0.0, spanSeconds), -1.0, reverse, ImpactAlign.FIRST, null, false);
	}

	public boolean usesExplicitStep() {
		return mode == PropagationMode.BY_ORDER && stepSeconds >= 0.0;
	}

	/** Legacy Motif delay stored as step pending N-based span expand. */
	public boolean needsLegacySpanExpand() {
		return mode == PropagationMode.BY_DISTANCE && spanSeconds <= 1e-12 && stepSeconds >= 0.0;
	}
}
