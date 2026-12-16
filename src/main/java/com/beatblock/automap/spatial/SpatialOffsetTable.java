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
 */
public record SpatialOffsetTable(
	List<SpatialOffset> offsets,
	double maxDeltaSeconds,
	Vec3d center,
	PropagationRequest request
) {
	public SpatialOffsetTable {
		offsets = offsets != null ? List.copyOf(offsets) : List.of();
		maxDeltaSeconds = Math.max(0.0, maxDeltaSeconds);
		center = center != null ? center : Vec3d.ZERO;
		request = request != null
			? request
			: PropagationRequest.byOrderStep(0.0, MotifAxisKind.X, false);
	}

	public static SpatialOffsetTable empty(PropagationRequest request, Vec3d center) {
		return new SpatialOffsetTable(List.of(), 0.0, center, request);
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
	 * Shift so the aligned participant's Impact coincides with {@code musicImpactTime}.
	 * Returns start time for participant i: {@code musicImpact - anticipation + (delta_i - delta_align)}.
	 */
	public double startSeconds(
		String participantId,
		double musicImpactTime,
		double anticipationSeconds
	) {
		double alignDelta = alignDelta();
		double delta = deltaOf(participantId);
		double impact = musicImpactTime + (delta - alignDelta);
		return Math.max(0.0, impact - Math.max(0.0, anticipationSeconds));
	}

	public double alignDelta() {
		if (offsets.isEmpty()) return 0.0;
		ImpactAlign align = request.impactAlign();
		return switch (align) {
			case FIRST -> offsets.stream().mapToDouble(SpatialOffset::deltaSeconds).min().orElse(0.0);
			case LAST -> maxDeltaSeconds;
			case MID -> maxDeltaSeconds * 0.5;
		};
	}

	public @Nullable SpatialOffset first() {
		return offsets.isEmpty() ? null : offsets.getFirst();
	}
}
