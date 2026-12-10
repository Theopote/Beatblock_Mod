package com.beatblock.client.camera;

import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

/**
 * Camera evaluation anchor captured once at formal drive / export start (BB-260).
 * Seek / Loop / export reconstruction reuse this snapshot so evaluation does not
 * silently retarget to the live player eye when the player moves or Follow fails.
 */
public record FrozenCameraAnchor(Vec3d position, float yawDeg, float pitchDeg) {
	public FrozenCameraAnchor {
		position = position != null ? position : Vec3d.ZERO;
	}

	public static FrozenCameraAnchor origin() {
		return new FrozenCameraAnchor(Vec3d.ZERO, 0f, 0f);
	}

	public static FrozenCameraAnchor of(@Nullable Vec3d position, float yawDeg, float pitchDeg) {
		return new FrozenCameraAnchor(position != null ? position : Vec3d.ZERO, yawDeg, pitchDeg);
	}
}
