package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.camera.CameraTrackFactory;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Camera clip split safety helpers (BB-191).
 * <p>
 * Procedural segment kinds cannot preserve path continuity under ordinary event partition,
 * so they refuse. PATH clips sample a boundary pose so left/right stay continuous at the cut.
 */
public final class CameraPathSplitSupport {

	private CameraPathSplitSupport() {}

	public static boolean supportsSplit(@Nullable Clip clip) {
		if (clip == null) return false;
		TimelineEvent head = CameraTrackFactory.findSegmentHeadEvent(clip);
		if (head == null) {
			// Legacy keyframe-only clip: partition + boundary pose is enough.
			return hasKeyframe(clip);
		}
		CameraSegmentKind kind = CameraSegmentKind.fromParam(head.getParameters().get("kind"));
		return kind == CameraSegmentKind.PATH;
	}

	public static @Nullable String refuseReason(@Nullable Clip clip) {
		if (clip == null) return "missing clip";
		TimelineEvent head = CameraTrackFactory.findSegmentHeadEvent(clip);
		if (head == null) {
			return hasKeyframe(clip) ? null : "camera clip has no path keyframes";
		}
		CameraSegmentKind kind = CameraSegmentKind.fromParam(head.getParameters().get("kind"));
		if (kind == CameraSegmentKind.PATH) {
			return null;
		}
		return "unsupported camera segment kind for split: " + kind.name();
	}

	/** Sample PATH pose at {@code timeSeconds} by blending surrounding keyframes. */
	public static Map<String, Object> sampleBoundaryPose(@Nullable Clip clip, double timeSeconds) {
		List<TimelineEvent> keyframes = keyframes(clip);
		if (keyframes.isEmpty()) {
			return CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "SMOOTH");
		}
		if (timeSeconds <= keyframes.getFirst().getTimeSeconds()) {
			return copyPose(keyframes.getFirst());
		}
		if (timeSeconds >= keyframes.getLast().getTimeSeconds()) {
			return copyPose(keyframes.getLast());
		}
		for (int i = 0; i < keyframes.size() - 1; i++) {
			TimelineEvent a = keyframes.get(i);
			TimelineEvent b = keyframes.get(i + 1);
			double ta = a.getTimeSeconds();
			double tb = b.getTimeSeconds();
			if (timeSeconds < ta || timeSeconds > tb) continue;
			double span = Math.max(1e-9, tb - ta);
			double w = (timeSeconds - ta) / span;
			return blendPose(a, b, w);
		}
		return copyPose(keyframes.getFirst());
	}

	private static boolean hasKeyframe(@Nullable Clip clip) {
		return !keyframes(clip).isEmpty();
	}

	private static List<TimelineEvent> keyframes(@Nullable Clip clip) {
		List<TimelineEvent> out = new ArrayList<>();
		if (clip == null) return out;
		for (TimelineEvent event : clip.getEvents()) {
			if (event != null && event.getType() == EventType.CAMERA_KEYFRAME) {
				out.add(event);
			}
		}
		out.sort(Comparator.comparingDouble(TimelineEvent::getTimeSeconds));
		return out;
	}

	private static Map<String, Object> copyPose(TimelineEvent event) {
		Map<String, Object> params = new HashMap<>(event.getParameters());
		params.putIfAbsent("ease", "SMOOTH");
		return params;
	}

	private static Map<String, Object> blendPose(TimelineEvent a, TimelineEvent b, double w) {
		w = Math.max(0.0, Math.min(1.0, w));
		double x = lerp(num(a, "x"), num(b, "x"), w);
		double y = lerp(num(a, "y"), num(b, "y"), w);
		double z = lerp(num(a, "z"), num(b, "z"), w);
		double yaw = lerp(num(a, "yawDeg"), num(b, "yawDeg"), w);
		double pitch = lerp(num(a, "pitchDeg"), num(b, "pitchDeg"), w);
		String ease = stringParam(a, "ease", "SMOOTH");
		return CameraTrackFactory.keyframeParams(x, y, z, yaw, pitch, ease);
	}

	private static double num(TimelineEvent event, String key) {
		Object raw = event.getParameters().get(key);
		if (raw instanceof Number n) return n.doubleValue();
		if (raw != null) {
			try {
				return Double.parseDouble(String.valueOf(raw).trim());
			} catch (NumberFormatException ignored) {
				return 0.0;
			}
		}
		return 0.0;
	}

	private static String stringParam(TimelineEvent event, String key, String def) {
		Object raw = event.getParameters().get(key);
		if (raw == null) return def;
		String s = String.valueOf(raw).trim();
		return s.isEmpty() ? def : s;
	}

	private static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}
}
