package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * Precomputed spatial statistics for one expand (O(N), shared by all participants).
 */
public record SpatialFieldStats(
	Vec3d center,
	double minProjection,
	double maxProjection,
	double minRadius,
	double maxRadius
) {
	public SpatialFieldStats {
		center = center != null ? center : Vec3d.ZERO;
	}

	public static SpatialFieldStats compute(
		List<SpatialParticipant> participants,
		PropagationRequest request
	) {
		if (participants == null || participants.isEmpty()) {
			return new SpatialFieldStats(Vec3d.ZERO, 0, 0, 0, 0);
		}
		Vec3d center = request.explicitCenter() != null
			? request.explicitCenter()
			: centroid(participants);
		double minProj = Double.POSITIVE_INFINITY;
		double maxProj = Double.NEGATIVE_INFINITY;
		double minR = Double.POSITIVE_INFINITY;
		double maxR = Double.NEGATIVE_INFINITY;
		for (SpatialParticipant p : participants) {
			double proj = projection(p.center(), center, request);
			double r = radius(p.center(), center, request.distanceMetric());
			minProj = Math.min(minProj, proj);
			maxProj = Math.max(maxProj, proj);
			minR = Math.min(minR, r);
			maxR = Math.max(maxR, r);
		}
		if (!Double.isFinite(minProj)) minProj = 0;
		if (!Double.isFinite(maxProj)) maxProj = 0;
		if (!Double.isFinite(minR)) minR = 0;
		if (!Double.isFinite(maxR)) maxR = 0;
		return new SpatialFieldStats(center, minProj, maxProj, minR, maxR);
	}

	public static Vec3d centroid(List<SpatialParticipant> participants) {
		double x = 0, y = 0, z = 0;
		int n = 0;
		for (SpatialParticipant p : participants) {
			if (p == null) continue;
			x += p.center().x;
			y += p.center().y;
			z += p.center().z;
			n++;
		}
		if (n == 0) return Vec3d.ZERO;
		return new Vec3d(x / n, y / n, z / n);
	}

	public static double projection(Vec3d point, Vec3d center, PropagationRequest request) {
		return switch (request.kind()) {
			case RADIAL -> radius(point, center, request.distanceMetric());
				case LINEAR, MIRROR, ALTERNATE, SIMULTANEOUS -> switch (request.axis()) {
					case X -> point.x;
					case Y -> point.y;
					case Z -> point.z;
					case RADIAL -> radius(point, center, request.distanceMetric());
				};
		};
	}

	public static double radius(Vec3d point, Vec3d center, DistanceMetric metric) {
		double dx = point.x - center.x;
		double dy = point.y - center.y;
		double dz = point.z - center.z;
		if (metric == DistanceMetric.HORIZONTAL) {
			return Math.sqrt(dx * dx + dz * dz);
		}
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	public double projectionSpan() {
		return Math.max(1e-9, maxProjection - minProjection);
	}

	public double radialSpan() {
		return Math.max(1e-9, maxRadius - minRadius);
	}
}
