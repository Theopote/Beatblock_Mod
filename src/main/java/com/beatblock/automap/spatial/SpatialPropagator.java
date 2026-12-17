package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AE.3.1 Spatial Field: compute per-participant Δt from order or distance,
 * with equal-key synchronization (same projection / radius → same delay).
 */
public final class SpatialPropagator {

	private static final double KEY_EPSILON = 1e-4;

	private SpatialPropagator() {}

	public static SpatialOffsetTable compute(
		List<SpatialParticipant> participants,
		PropagationRequest request
	) {
		if (participants == null || participants.isEmpty() || request == null) {
			return SpatialOffsetTable.empty(
				request != null ? request : PropagationRequest.byOrderStep(0.0, MotifAxisKind.X, false),
				Vec3d.ZERO);
		}
		List<SpatialParticipant> unique = dedupe(participants);
		if (unique.isEmpty()) {
			return SpatialOffsetTable.empty(request, Vec3d.ZERO);
		}
		if (request.kind() == PropagationKind.SIMULTANEOUS || unique.size() == 1) {
			List<SpatialOffset> offsets = new ArrayList<>(unique.size());
			for (int i = 0; i < unique.size(); i++) {
				offsets.add(new SpatialOffset(unique.get(i).id(), 0.0, 0.0, i));
			}
			Vec3d center = request.explicitCenter() != null
				? request.explicitCenter()
				: SpatialFieldStats.centroid(unique);
			return new SpatialOffsetTable(offsets, 0.0, center, request);
		}

		PropagationRequest scaled = SpatialMotifMapping.withParticipantCount(request, unique.size());
		SpatialFieldStats stats = SpatialFieldStats.compute(unique, scaled);

		return switch (scaled.mode()) {
			case BY_ORDER -> computeByOrder(unique, scaled, stats);
			case BY_DISTANCE -> computeByDistance(unique, scaled, stats);
		};
	}

	private static SpatialOffsetTable computeByOrder(
		List<SpatialParticipant> participants,
		PropagationRequest request,
		SpatialFieldStats stats
	) {
		List<SpatialParticipant> ordered = request.preserveInputOrder()
			? new ArrayList<>(participants)
			: sortForOrder(participants, request, stats);
		if (request.reverse()) {
			ordered = reversed(ordered);
		}

		List<SpatialOffset> offsets = new ArrayList<>(ordered.size());
		double maxDelta = 0.0;
		if (request.preserveInputOrder()) {
			double step = request.usesExplicitStep()
				? request.stepSeconds()
				: (ordered.size() <= 1 ? 0.0 : request.spanSeconds() / Math.max(1, ordered.size() - 1));
			for (int i = 0; i < ordered.size(); i++) {
				SpatialParticipant p = ordered.get(i);
				double delta = i * step;
				maxDelta = Math.max(maxDelta, delta);
				offsets.add(new SpatialOffset(p.id(), delta, i, i));
			}
			return new SpatialOffsetTable(offsets, maxDelta, stats.center(), request);
		}

		// Equal-key sync: same projection / mirror key shares rank bucket (column wavefront).
		Map<Long, Integer> keyToRank = new LinkedHashMap<>();
		int nextRank = 0;
		List<Long> keys = new ArrayList<>(ordered.size());
		List<Double> rawKeys = new ArrayList<>(ordered.size());
		for (SpatialParticipant p : ordered) {
			double key = orderKey(p, request, stats);
			long q = quantizeLong(key);
			keys.add(q);
			rawKeys.add(key);
			if (!keyToRank.containsKey(q)) {
				keyToRank.put(q, nextRank++);
			}
		}
			int rankCount = Math.max(1, keyToRank.size());
			// BB-409: span divides by effective rank buckets, not raw N.
			double step = request.usesExplicitStep()
				? request.stepSeconds()
				: (rankCount <= 1 ? 0.0 : request.spanSeconds() / Math.max(1, rankCount - 1));
			// BB-427: ALTERNATE is A/B two-wave — odd ranks get the full authored span, not step.
			double alternateGap = request.usesExplicitStep()
				? request.stepSeconds()
				: request.spanSeconds();

			for (int i = 0; i < ordered.size(); i++) {
				int rank = keyToRank.get(keys.get(i));
				double delta;
				if (request.kind() == PropagationKind.ALTERNATE) {
					// Alternate by spatial rank group (even groups first wave, odd delayed by full gap).
					delta = (rank & 1) == 0 ? 0.0 : alternateGap;
				} else {
					delta = rank * step;
				}
				maxDelta = Math.max(maxDelta, delta);
				offsets.add(new SpatialOffset(ordered.get(i).id(), delta, rawKeys.get(i), i));
			}
		return new SpatialOffsetTable(offsets, maxDelta, stats.center(), request);
	}

	private static SpatialOffsetTable computeByDistance(
		List<SpatialParticipant> participants,
		PropagationRequest request,
		SpatialFieldStats stats
	) {
		double span = request.spanSeconds();
		List<Scored> scored = new ArrayList<>(participants.size());
		for (SpatialParticipant p : participants) {
			double raw = SpatialFieldStats.projection(p.center(), stats.center(), request);
			double rawSpan = request.kind() == PropagationKind.RADIAL
				? (stats.maxRadius() - stats.minRadius())
				: (stats.maxProjection() - stats.minProjection());
			double normalized;
			if (rawSpan <= 1e-9) {
				// Equal-radius / collapsed axis: stay at 0 so reverse does not shift to full span (BB-409).
				normalized = 0.0;
			} else if (request.kind() == PropagationKind.RADIAL) {
				normalized = (raw - stats.minRadius()) / rawSpan;
			} else {
				normalized = (raw - stats.minProjection()) / rawSpan;
			}
			if (request.kind() == PropagationKind.MIRROR && rawSpan > 1e-9) {
				normalized = Math.abs(normalized * 2.0 - 1.0);
			}
			if (request.reverse() && rawSpan > 1e-9) {
				normalized = 1.0 - normalized;
			}
			normalized = clamp01(normalized);
			scored.add(new Scored(p, raw, normalized));
		}
		scored.sort(Comparator
			.comparingDouble(Scored::normalized)
			.thenComparing(s -> s.participant().id()));

			Map<Long, Double> keyToDelta = new LinkedHashMap<>();
			int nextGroup = 0;
			List<SpatialOffset> offsets = new ArrayList<>(scored.size());
			double maxDelta = 0.0;
			int order = 0;
			for (Scored s : scored) {
				long q = quantizeLong(s.raw());
				Double delta = keyToDelta.get(q);
				if (delta == null) {
					if (request.kind() == PropagationKind.ALTERNATE) {
						int group = nextGroup++;
						delta = (group & 1) == 0 ? 0.0 : span;
					} else {
						delta = s.normalized() * span;
					}
					keyToDelta.put(q, delta);
				}
			maxDelta = Math.max(maxDelta, delta);
			offsets.add(new SpatialOffset(s.participant().id(), delta, s.raw(), order++));
		}
		return new SpatialOffsetTable(offsets, maxDelta, stats.center(), request);
	}

	private static double orderKey(SpatialParticipant p, PropagationRequest request, SpatialFieldStats stats) {
		double proj = SpatialFieldStats.projection(p.center(), stats.center(), request);
		if (request.kind() == PropagationKind.MIRROR) {
			double mid = (stats.minProjection() + stats.maxProjection()) * 0.5;
			return Math.abs(proj - mid);
		}
		if (request.kind() == PropagationKind.RADIAL) {
			return SpatialFieldStats.radius(p.center(), stats.center(), request.distanceMetric());
		}
		return proj;
	}

	private static List<SpatialParticipant> sortForOrder(
		List<SpatialParticipant> participants,
		PropagationRequest request,
		SpatialFieldStats stats
	) {
		List<SpatialParticipant> copy = new ArrayList<>(participants);
		Comparator<SpatialParticipant> cmp = switch (request.kind()) {
			case RADIAL -> Comparator
				.comparingDouble((SpatialParticipant p) ->
					SpatialFieldStats.radius(p.center(), stats.center(), request.distanceMetric()))
				.thenComparing(SpatialParticipant::id);
			case MIRROR -> Comparator
				.comparingDouble((SpatialParticipant p) -> orderKey(p, request, stats))
				.thenComparing(SpatialParticipant::id);
			case LINEAR, ALTERNATE, SIMULTANEOUS -> Comparator
				.comparingDouble((SpatialParticipant p) ->
					SpatialFieldStats.projection(p.center(), stats.center(), request))
				.thenComparing(SpatialParticipant::id);
		};
		copy.sort(cmp);
		return copy;
	}

	private static List<SpatialParticipant> dedupe(List<SpatialParticipant> participants) {
		Map<String, SpatialParticipant> unique = new LinkedHashMap<>();
		for (SpatialParticipant p : participants) {
			if (p == null || p.id().isBlank()) continue;
			unique.putIfAbsent(p.id(), p);
		}
		return new ArrayList<>(unique.values());
	}

	private static List<SpatialParticipant> reversed(List<SpatialParticipant> list) {
		List<SpatialParticipant> out = new ArrayList<>(list.size());
		for (int i = list.size() - 1; i >= 0; i--) {
			out.add(list.get(i));
		}
		return out;
	}

	private static double quantize(double value) {
		return Math.rint(value / KEY_EPSILON) * KEY_EPSILON;
	}

	private static long quantizeLong(double value) {
		return Math.round(value / KEY_EPSILON);
	}

	private static double clamp01(double v) {
		if (v <= 0.0) return 0.0;
		if (v >= 1.0) return 1.0;
		return v;
	}

	private record Scored(SpatialParticipant participant, double raw, double normalized) {}
}
