package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

/**
 * One spatial propagation participant with a resolved world/local center.
 */
public record SpatialParticipant(
	String id,
	Vec3d center
) {
	public SpatialParticipant {
		id = id != null ? id.trim() : "";
		center = center != null ? center : Vec3d.ZERO;
	}

	public static SpatialParticipant of(String id, @Nullable Vec3d center) {
		return new SpatialParticipant(id, center);
	}
}
