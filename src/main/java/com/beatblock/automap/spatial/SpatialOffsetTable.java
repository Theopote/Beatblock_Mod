package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Result of {@link SpatialPropagator#compute}: offsets + effective timing helpers.
 * <p>
 * Effective duration contract: {@code T_effective = T_motion + maxDelta}.
 * BB-418: {@code alignDelta} is cached at construction; {@link #startSeconds} is O(1) per offset.
 */
public record SpatialOffsetTable(
	List<SpatialOffset> offsets,
	double maxDeltaSeconds,
	Vec3d center,
	PropagationRequest request,
	double alignDelta
) {
	public SpatialOffsetTable {
		offsets = offsets != null ? List.copyOf(offsets) : List.of();
		maxDeltaSeconds = Math.max(0.0, maxDeltaSeconds);
		center = center != null ? center : Vec3d.ZERO;
		request = request != null
			? request
			: PropagationRequest.byOrderStep(0.0, MotifAxisKind.X, false);
		if (!Double.isFinite(alignDelta)) {
			alignDelta = computeAlignDelta(offsets, maxDeltaSeconds, request.impactAlign());
		}
	}

	/** Convenience: compute and cache alignDelta from offsets + request. */
	public SpatialOffsetTable(
		List<SpatialOffset> offsets,
		double maxDeltaSeconds,
		Vec3d center,
		PropagationRequest request
	) {
		this(
			offsets,
			maxDeltaSeconds,
			center,
			request,
			computeAlignDelta(
				offsets != null ? offsets : List.of(),
				Math.max(0.0, maxDeltaSeconds),
				request != null ? request.impactAlign() : ImpactAlign.FIRST
			)
		);
	}

	public static SpatialOffsetTable empty(PropagationRequest request, Vec3d center) {
		return new SpatialOffsetTable(List.of(), 0.0, center, request, 0.0);
	}

	public double effectiveDurationSeconds(double motionDurationSeconds) {
		return Math.max(0.05, motionDurationSeconds) + maxDeltaSeconds;
	}

	public Map<String, Double> deltaById() {
		Map<String, Double> map = new LinkedHashMap<>();
		for (SpatialOffset offset : offsets) {
			map.put(offset.participantId(), offset.deltaSeconds());
		}
		return map;
	}

	public double deltaOf(String participantId) {
		if (participantId == null) return 0.0;
		for (SpatialOffset offset : offsets) {
			if (participantId.equals(offset.participantId())) {
				return offset.deltaSeconds();
			}
		}
		return 0.0;
	}

	/**
	 * O(1) start for a known offset row (BB-418). Prefer this in engine loops.
	 */
	public double startSeconds(
		SpatialOffset offset,
		double musicImpactTime,
		double anticipationSeconds
	) {
		if (offset == null) {
			return Math.max(0.0, musicImpactTime - Math.max(0.0, anticipationSeconds));
		}
		double impact = musicImpactTime + (offset.deltaSeconds() - alignDelta);
		return Math.max(0.0, impact - Math.max(0.0, anticipationSeconds));
	}

	/**
	 * Shift so the aligned participant's Impact coincides with {@code musicImpactTime}.
	 * Prefer {@link #startSeconds(SpatialOffset, double, double)} in hot loops.
	 */
	public double startSeconds(
		String participantId,
		double musicImpactTime,
		double anticipationSeconds
	) {
		double delta = deltaOf(participantId);
		double impact = musicImpactTime + (delta - alignDelta);
		return Math.max(0.0, impact - Math.max(0.0, anticipationSeconds));
	}

	public double alignDelta() {
		return alignDelta;
	}

	public @Nullable SpatialOffset first() {
		return offsets.isEmpty() ? null : offsets.getFirst();
	}

	private static double computeAlignDelta(
		List<SpatialOffset> offsets,
		double maxDeltaSeconds,
		ImpactAlign align
	) {
		if (offsets == null || offsets.isEmpty()) return 0.0;
		ImpactAlign a = align != null ? align : ImpactAlign.FIRST;
		return switch (a) {
			case FIRST -> {
				double min = Double.POSITIVE_INFINITY;
				for (SpatialOffset o : offsets) {
					min = Math.min(min, o.deltaSeconds());
				}
				yield Double.isFinite(min) ? min : 0.0;
			}
			case LAST -> maxDeltaSeconds;
			case MID -> maxDeltaSeconds * 0.5;
		};
	}
}
