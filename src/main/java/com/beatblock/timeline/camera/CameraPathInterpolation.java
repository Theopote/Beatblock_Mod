package com.beatblock.timeline.camera;

import com.beatblock.automap.camera.CameraEasing;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Shared PATH keyframe interpolation used by formal playback and editor split sampling (BB-192).
 * <p>
 * Applies {@link CameraEasing} on the outbound keyframe's {@code ease}, and uses shortest-path
 * yaw interpolation so split boundary poses match {@code TimelineCameraEvaluator}.
 */
public final class CameraPathInterpolation {

	private CameraPathInterpolation() {}

	public record Pose(
		double x,
		double y,
		double z,
		double yawDeg,
		double pitchDeg,
		@Nullable String ease
	) {
		public Map<String, Object> toKeyframeParams() {
			return CameraTrackFactory.keyframeParams(x, y, z, yawDeg, pitchDeg, ease);
		}

		public static Pose fromParameters(@Nullable Map<String, Object> params) {
			Map<String, Object> p = params != null ? params : Map.of();
			return new Pose(
				num(p, "x", 0.0),
				num(p, "y", 0.0),
				num(p, "z", 0.0),
				num(p, "yawDeg", 0.0),
				num(p, "pitchDeg", 0.0),
				stringParam(p, "ease", "SMOOTH")
			);
		}
	}

	/**
	 * Blend from {@code a} toward {@code b} at linear progress {@code t} in {@code [0, 1]},
	 * using the outbound ease stored on {@code a}.
	 */
	public static Pose blend(Pose a, Pose b, double t) {
		Objects.requireNonNull(a, "a");
		Objects.requireNonNull(b, "b");
		double u = Math.max(0.0, Math.min(1.0, t));
		String easeRaw = a.ease();
		String ease = easeRaw != null && !easeRaw.isBlank() ? easeRaw : "SMOOTH";
		double w = CameraEasing.apply(u, ease);
		return new Pose(
			lerp(a.x(), b.x(), w),
			lerp(a.y(), b.y(), w),
			lerp(a.z(), b.z(), w),
			lerpAngleDeg(a.yawDeg(), b.yawDeg(), w),
			lerp(a.pitchDeg(), b.pitchDeg(), w),
			ease
		);
	}

	/** True when easing can be split without remapping the original ease domain (BB-193). */
	public static boolean isLosslessSplitEase(@Nullable String easeName) {
		String name = easeName != null ? easeName.trim().toUpperCase(Locale.ROOT) : "SMOOTH";
		return "LINEAR".equals(name);
	}

	/** Shortest-path yaw interpolation; result normalized to {@code [-180, 180)}. */
	public static double lerpAngleDeg(double a, double b, double t) {
		double diff = ((b - a) % 360.0 + 540.0) % 360.0 - 180.0;
		return normalizeAngleDeg(a + diff * t);
	}

	public static double normalizeAngleDeg(double deg) {
		double wrapped = ((deg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
		return wrapped == -0.0 ? 0.0 : wrapped;
	}

	public static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}

	private static double num(Map<String, Object> p, String key, double def) {
		Object o = p.get(key);
		if (o instanceof Number n) return n.doubleValue();
		if (o != null) {
			try {
				return Double.parseDouble(String.valueOf(o).trim());
			} catch (NumberFormatException ignored) {
				return def;
			}
		}
		return def;
	}

	private static String stringParam(Map<String, Object> p, String key, String def) {
		Object o = p.get(key);
		if (o == null) return def;
		String s = String.valueOf(o).trim();
		return s.isEmpty() ? def : s;
	}
}
