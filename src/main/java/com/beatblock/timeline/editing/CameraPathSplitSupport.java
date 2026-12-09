package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.camera.CameraPathInterpolation;
import com.beatblock.timeline.camera.CameraPathInterpolation.Pose;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.camera.CameraTrackFactory;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Camera clip split safety helpers (BB-191 / BB-192 / BB-193).
 * <p>
 * Procedural segment kinds cannot preserve path continuity under ordinary event partition,
 * so they refuse. PATH clips sample a boundary pose with the same easing + yaw math as formal
 * playback. Non-LINEAR keyframe spans refuse split because the data model cannot losslessly
 * rematerialize the original ease domain across two clips.
 */
public final class CameraPathSplitSupport {

	private CameraPathSplitSupport() {}

	public static boolean supportsSplit(@Nullable Clip clip) {
		return supportsSplit(clip, Double.NaN);
	}

	public static boolean supportsSplit(@Nullable Clip clip, double splitTimeSeconds) {
		return refuseReason(clip, splitTimeSeconds) == null;
	}

	public static @Nullable String refuseReason(@Nullable Clip clip) {
		return refuseReason(clip, Double.NaN);
	}

	public static @Nullable String refuseReason(@Nullable Clip clip, double splitTimeSeconds) {
		if (clip == null) return "missing clip";
		TimelineEvent head = CameraTrackFactory.findSegmentHeadEvent(clip);
		if (head != null) {
			CameraSegmentKind kind = CameraSegmentKind.fromParam(head.getParameters().get("kind"));
			if (kind != CameraSegmentKind.PATH) {
				return "unsupported camera segment kind for split: " + kind.name();
			}
		} else if (!hasKeyframe(clip)) {
			return "camera clip has no path keyframes";
		}
		if (!Double.isFinite(splitTimeSeconds)) {
			// Kind / keyframe gate only — timing-specific ease check deferred to timed overload.
			return null;
		}
		SpanningPair span = spanningPair(clip, splitTimeSeconds);
		if (span == null) {
			return null;
		}
		String ease = stringParam(span.left().getParameters(), "ease", "SMOOTH");
		if (!CameraPathInterpolation.isLosslessSplitEase(ease)) {
			return "camera PATH split would rematerialize non-LINEAR ease (" + ease + ")";
		}
		return null;
	}

	/**
	 * Sample PATH pose at {@code timeSeconds} using formal playback interpolation (BB-192):
	 * {@link com.beatblock.automap.camera.CameraEasing} + shortest-path yaw.
	 */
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
			double t = (timeSeconds - ta) / span;
			Pose blended = CameraPathInterpolation.blend(
				Pose.fromParameters(a.getParameters()),
				Pose.fromParameters(b.getParameters()),
				t
			);
			// Boundary keyframe inherits outbound ease from the left key so the right half
			// continues with the same declared ease mode (LINEAR-only splits).
			return blended.toKeyframeParams();
		}
		return copyPose(keyframes.getFirst());
	}

	private static @Nullable SpanningPair spanningPair(Clip clip, double timeSeconds) {
		List<TimelineEvent> keyframes = keyframes(clip);
		for (int i = 0; i < keyframes.size() - 1; i++) {
			TimelineEvent a = keyframes.get(i);
			TimelineEvent b = keyframes.get(i + 1);
			if (timeSeconds > a.getTimeSeconds() + 1e-9 && timeSeconds < b.getTimeSeconds() - 1e-9) {
				return new SpanningPair(a, b);
			}
		}
		return null;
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

	private static String stringParam(Map<String, Object> params, String key, String def) {
		Object raw = params.get(key);
		if (raw == null) return def;
		String s = String.valueOf(raw).trim();
		return s.isEmpty() ? def : s;
	}

	private record SpanningPair(TimelineEvent left, TimelineEvent right) {}
}
