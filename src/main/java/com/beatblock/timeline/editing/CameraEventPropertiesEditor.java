package com.beatblock.timeline.editing;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.camera.CameraSegmentParamSchema;
import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 摄像机片段 / 关键帧 / 纯片段编辑（无 ImGui 依赖）。
 * Kind 切换走 {@link CameraSegmentParamSchema#remintForKind}，避免旧 kind 参数污染。
 */
public final class CameraEventPropertiesEditor {

	private CameraEventPropertiesEditor() {}

	public sealed interface Result {
		record Ok(AnimationEventSnapshot snapshot) implements Result {}
		record Err(String message) implements Result {}
	}

	/** @see CameraSegmentParamSchema#geometryKeys(CameraSegmentKind) */
	public static List<String> paramKeysForKind(CameraSegmentKind kind) {
		return CameraSegmentParamSchema.geometryKeys(kind);
	}

	public static Result buildSegmentSnapshot(
		double clipStartSeconds,
		double durationSeconds,
		boolean pathVisible,
		CameraSegmentKind kind,
		Map<String, Object> existingParameters,
		Map<String, String> paramRawValues,
		Timeline timeline,
		String clipId
	) {
		if (!Double.isFinite(clipStartSeconds) || !Double.isFinite(durationSeconds)) {
			return new Result.Err(BBTexts.get("beatblock.camera.invalid_duration"));
		}
		durationSeconds = Math.max(0.05, durationSeconds);
			double clipEnd = clipStartSeconds + durationSeconds;
			Map<String, Object> parameters = CameraSegmentParamSchema.sanitizeForKind(existingParameters, kind);
			for (String key : CameraSegmentParamSchema.geometryKeys(kind)) {
				String raw = paramRawValues != null ? paramRawValues.get(key) : null;
				if (raw == null || raw.isBlank()) continue;
				try {
					double value = Double.parseDouble(raw.trim());
					if (!Double.isFinite(value)) {
						return new Result.Err(BBTexts.get("beatblock.camera.invalid_coords"));
					}
					parameters.put(key, value);
				} catch (NumberFormatException ex) {
					return new Result.Err(BBTexts.get("beatblock.camera.invalid_coords"));
				}
			}
		double timelineDuration = timeline != null
			? Math.max(timeline.getDurationSeconds(), clipEnd)
			: clipEnd;
		Map<String, String> metadata = clipId != null && !clipId.isBlank()
			? Map.of(CameraPathMetadata.metadataKey(clipId), CameraPathMetadata.metadataValue(pathVisible))
			: Map.of();
		return new Result.Ok(new AnimationEventSnapshot(
			clipStartSeconds,
			parameters,
			clipStartSeconds,
			clipEnd,
			Map.of(),
			metadata,
			timelineDuration
		));
	}

	public static Result buildKindChangeSnapshot(
		CameraSegmentKind newKind,
		Map<String, Object> existingParameters,
		Map<String, Object> defaultValues,
		double clipStartSeconds,
		double clipEndSeconds
	) {
		Map<String, Object> parameters = CameraSegmentParamSchema.remintForKind(
			existingParameters, newKind, defaultValues);
		return new Result.Ok(new AnimationEventSnapshot(
			clipStartSeconds,
			parameters,
			clipStartSeconds,
			clipEndSeconds
		));
	}

	public static Result buildKeyframeSnapshot(
		double clipStartSeconds,
		double clipEndSeconds,
		double timeSeconds,
		double x,
		double y,
		double z,
		double yawDeg,
		double pitchDeg,
		String ease,
		Map<String, Object> existingParameters
	) {
		if (!Double.isFinite(clipStartSeconds) || !Double.isFinite(clipEndSeconds)
			|| !Double.isFinite(timeSeconds)
			|| !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
			|| !Double.isFinite(yawDeg) || !Double.isFinite(pitchDeg)) {
			return new Result.Err(BBTexts.get("beatblock.camera.invalid_coords"));
		}
			double clampedTime = TimelineEventMovePolicy.clipRange(clipStartSeconds, clipEndSeconds).clamp(timeSeconds);
			String resolvedEase = resolveEase(ease);
			if (resolvedEase == null) {
				return new Result.Err(BBTexts.get("beatblock.camera.invalid_coords"));
			}
			Map<String, Object> parameters = new HashMap<>(
				existingParameters != null ? existingParameters : Map.of()
			);
			parameters.put("x", x);
			parameters.put("y", y);
			parameters.put("z", z);
			parameters.put("yawDeg", yawDeg);
			parameters.put("pitchDeg", pitchDeg);
			parameters.put("ease", resolvedEase);
			return new Result.Ok(new AnimationEventSnapshot(
				clampedTime,
				parameters,
				clipStartSeconds,
				clipEndSeconds
			));
		}

		private static @org.jspecify.annotations.Nullable String resolveEase(String ease) {
			String resolved = ease == null || ease.isBlank() ? "SMOOTH" : ease.trim().toUpperCase();
			return switch (resolved) {
				case "SMOOTH", "LINEAR", "EASE_IN", "EASE_OUT" -> resolved;
				default -> null;
			};
		}

	public static Result buildClipOnlySnapshot(
		double oldClipStart,
		double oldClipEnd,
		double newStart,
		double newEnd,
		boolean pathVisible,
		Map<String, Double> existingEventTimes,
		Map<String, com.beatblock.timeline.EventType> eventTypesById,
		Timeline timeline,
		String clipId
	) {
		return buildClipOnlySnapshot(
			oldClipStart, oldClipEnd, newStart, newEnd, pathVisible,
			existingEventTimes, eventTypesById, timeline, clipId, null);
	}

	/**
	 * @param explicitIntent BB-195 optional Move/Trim/Stretch intent; {@code null} uses
	 *                       {@link CameraPathTimingPolicy#classify}.
	 */
	public static Result buildClipOnlySnapshot(
		double oldClipStart,
		double oldClipEnd,
		double newStart,
		double newEnd,
		boolean pathVisible,
		Map<String, Double> existingEventTimes,
		Map<String, com.beatblock.timeline.EventType> eventTypesById,
		Timeline timeline,
		String clipId,
		CameraPathTimingPolicy.@Nullable Mode explicitIntent
	) {
		if (newEnd <= newStart) {
			return new Result.Err(BBTexts.get("beatblock.camera.end_must_be_after_start"));
		}
		CameraPathTimingPolicy.Mode mode = CameraPathTimingPolicy.resolve(
			explicitIntent, oldClipStart, oldClipEnd, newStart, newEnd);
		Map<String, Double> remappedTimes = existingEventTimes != null
			? CameraPathTimingPolicy.remapEventTimes(
				mode, existingEventTimes, eventTypesById, oldClipStart, oldClipEnd, newStart, newEnd)
			: Map.of();
		double timelineDuration = timeline != null
			? Math.max(timeline.getDurationSeconds(), newEnd)
			: newEnd;
		Map<String, String> metadata = clipId != null && !clipId.isBlank()
			? Map.of(CameraPathMetadata.metadataKey(clipId), CameraPathMetadata.metadataValue(pathVisible))
			: Map.of();
		double primaryTime = remappedTimes.isEmpty() ? newStart : remappedTimes.values().iterator().next();
		return new Result.Ok(new AnimationEventSnapshot(
			primaryTime,
			Map.of(),
			newStart,
			newEnd,
			remappedTimes,
			metadata,
			timelineDuration
		));
	}

	/** @deprecated Prefer {@link #buildClipOnlySnapshot(double, double, double, double, boolean, Map, Map, Timeline, String)}. */
	@Deprecated
	public static Result buildClipOnlySnapshot(
		double oldClipStart,
		double newStart,
		double newEnd,
		boolean pathVisible,
		Map<String, Double> existingEventTimes,
		Timeline timeline,
		String clipId
	) {
		double oldEnd = newEnd;
		if (existingEventTimes != null && !existingEventTimes.isEmpty()) {
			double maxEvent = existingEventTimes.values().stream().mapToDouble(Double::doubleValue).max().orElse(newEnd);
			oldEnd = Math.max(oldClipStart + (newEnd - newStart), maxEvent);
		}
		return buildClipOnlySnapshot(
			oldClipStart, oldEnd, newStart, newEnd, pathVisible, existingEventTimes, Map.of(), timeline, clipId);
	}

	/**
	 * Legacy Move+clamp helper for non-camera clip timing ({@link ClipTimingPropertiesEditor}).
	 * Camera clip timing must use {@link CameraPathTimingPolicy}.
	 */
	public static Map<String, Double> shiftClipEventTimes(
		Iterable<Map.Entry<String, Double>> eventTimes,
		double oldClipStart,
		double newClipStart,
		double newClipEnd
	) {
		double delta = newClipStart - oldClipStart;
		Map<String, Double> shifted = new HashMap<>();
		for (Map.Entry<String, Double> entry : eventTimes) {
			if (entry == null || entry.getKey() == null || entry.getValue() == null) continue;
			double nt = entry.getValue() + delta;
			shifted.put(entry.getKey(), Math.max(newClipStart, Math.min(newClipEnd, nt)));
		}
		return shifted;
	}
}
