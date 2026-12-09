package com.beatblock.ui.presenter;

import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DeleteEventCommand;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.CameraEventPropertiesEditor;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesPresenter.CameraViewProvider;
import com.beatblock.ui.presenter.EventPropertiesPresenter.CameraViewSample;
import com.beatblock.ui.util.UiNumberFormatter;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Specialized presenter for Camera clip, segment, and keyframe properties.
 */
final class CameraEventPropertiesPresenter {

	private final CameraViewProvider cameraViewProvider;
	private final EventPropertiesCommitter committer;

	CameraEventPropertiesPresenter(CameraViewProvider cameraViewProvider, EventPropertiesCommitter committer) {
		this.cameraViewProvider = cameraViewProvider;
		this.committer = committer;
	}

	ApplyResult applyCameraClipOnly(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		boolean pathVisible
	) {
		return applyCameraClipOnly(ref, timeline, commandManager, newStart, newEnd, pathVisible, null);
	}

	ApplyResult applyCameraClipOnly(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		boolean pathVisible,
		com.beatblock.timeline.editing.CameraPathTimingPolicy.@Nullable Mode explicitIntent
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.clip() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_camera_clip"));
		}
		double oldStart = ref.clip().getStartTimeSeconds();
		double oldEnd = ref.clip().getEndTimeSeconds();
		Map<String, Double> existingTimes = new HashMap<>();
		Map<String, EventType> existingTypes = new HashMap<>();
		for (TimelineEvent ev : ref.clip().getEvents()) {
			if (ev == null) continue;
			existingTimes.put(ev.getId(), ev.getTimeSeconds());
			existingTypes.put(ev.getId(), ev.getType());
		}
		var result = CameraEventPropertiesEditor.buildClipOnlySnapshot(
			oldStart, oldEnd, newStart, newEnd, pathVisible,
			existingTimes, existingTypes, timeline, ref.clip().getId(), explicitIntent
		);
		if (result instanceof CameraEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((CameraEventPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.captureClipOnly(ref.clip(), timeline, ref.clip().getId());
		return committer.commitClipEdit(ref, timeline, commandManager, before, after);
	}

	ApplyResult applyCameraKindChange(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		CameraSegmentKind newKind
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_segment_event"));
		}
		var result = CameraEventPropertiesEditor.buildKindChangeSnapshot(
			newKind,
			ref.event().getParameters(),
			defaultSegmentParams(newKind),
			ref.clip().getStartTimeSeconds(),
			ref.clip().getEndTimeSeconds()
		);
		if (result instanceof CameraEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((CameraEventPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(
			ref.event(), ref.clip(), timeline, ref.clip().getId()
		);
		return committer.commitEventEditResult(ref, timeline, commandManager, before, after);
	}

	ApplyResult applyCameraSegment(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double durationSeconds,
		boolean pathVisible,
		Map<String, String> rawParams
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null || ref.clip() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_segment_event"));
		}
		CameraSegmentKind currentKind = CameraSegmentKind.fromParam(ref.event().getParameters().get("kind"));
		var result = CameraEventPropertiesEditor.buildSegmentSnapshot(
			ref.clip().getStartTimeSeconds(),
			durationSeconds,
			pathVisible,
			currentKind,
			new HashMap<>(ref.event().getParameters()),
			rawParams != null ? rawParams : Map.of(),
			timeline,
			ref.clip().getId()
		);
		if (result instanceof CameraEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((CameraEventPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(
			ref.event(), ref.clip(), timeline, ref.clip().getId()
		);
		return committer.commitEventEditResult(ref, timeline, commandManager, before, after);
	}

	ApplyResult applyCameraKeyframe(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newTime,
		double x,
		double y,
		double z,
		double yaw,
		double pitch,
		String ease
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null || ref.clip() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_keyframe_event"));
		}
		var result = CameraEventPropertiesEditor.buildKeyframeSnapshot(
			ref.clip().getStartTimeSeconds(),
			ref.clip().getEndTimeSeconds(),
			newTime, x, y, z, yaw, pitch, ease,
			new HashMap<>(ref.event().getParameters())
		);
		if (result instanceof CameraEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((CameraEventPropertiesEditor.Result.Ok) result).snapshot();
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(ref.event(), ref.clip());
		return committer.commitEventEditResult(ref, timeline, commandManager, before, after);
	}

	ApplyResult deleteCameraKeyframe(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null || ref.clip() == null || ref.track() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_camera_keyframe"));
		}
		if (ref.event().getType() != EventType.CAMERA_KEYFRAME) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_camera_keyframe"));
		}
		commandManager.execute(new DeleteEventCommand(
			timeline,
			ref.track().getId(),
			ref.clip().getId(),
			ref.event()
		));
		return new ApplyResult.Ok();
	}

	Optional<Map<String, String>> captureSegmentViewParams(CameraSegmentKind kind) {
		CameraViewSample view = cameraViewProvider != null ? cameraViewProvider.currentView() : null;
		if (view == null) {
			return Optional.empty();
		}
		Map<String, String> params = new HashMap<>();
		switch (kind) {
			case DOLLY -> {
				putParam(params, "startX", view.x());
				putParam(params, "startY", view.y());
				putParam(params, "startZ", view.z());
				putParam(params, "baseYawDeg", view.yaw());
				putParam(params, "basePitchDeg", view.pitch());
			}
			case ORBIT -> {
				putParam(params, "targetX", view.x());
				putParam(params, "targetY", view.y());
				putParam(params, "targetZ", view.z());
			}
			case CRANE -> {
				putParam(params, "startX", view.x());
				putParam(params, "startY", view.y());
				putParam(params, "startZ", view.z());
				putParam(params, "yawDeg", view.yaw());
				putParam(params, "pitchDeg", view.pitch());
			}
			case SHAKE -> {
				putParam(params, "anchorX", view.x());
				putParam(params, "anchorY", view.y());
				putParam(params, "anchorZ", view.z());
				putParam(params, "yawDeg", view.yaw());
				putParam(params, "pitchDeg", view.pitch());
			}
			case PATH -> {}
		}
		return Optional.of(params);
	}

	Optional<CameraViewSample> currentCameraView() {
		if (cameraViewProvider == null) {
			return Optional.empty();
		}
		CameraViewSample view = cameraViewProvider.currentView();
		return view != null ? Optional.of(view) : Optional.empty();
	}

	Map<String, Object> defaultSegmentParams(CameraSegmentKind kind) {
		Map<String, Object> defaults = new HashMap<>();
		CameraViewSample view = cameraViewProvider != null ? cameraViewProvider.currentView() : null;
		double ex = view != null ? view.x() : 0;
		double ey = view != null ? view.y() : 64;
		double ez = view != null ? view.z() : 0;
		float yaw = view != null ? view.yaw() : 0f;
		float pitch = view != null ? view.pitch() : 0f;
		switch (kind) {
			case DOLLY -> {
				defaults.put("startX", ex);
				defaults.put("startY", ey);
				defaults.put("startZ", ez);
				defaults.put("endX", ex);
				defaults.put("endY", ey);
				defaults.put("endZ", ez);
				defaults.put("baseYawDeg", yaw);
				defaults.put("basePitchDeg", pitch);
			}
			case ORBIT -> {
				defaults.put("targetX", ex);
				defaults.put("targetY", ey);
				defaults.put("targetZ", ez);
				defaults.put("radius", 10.0);
				defaults.put("height", 4.0);
				defaults.put("yawStartDeg", 0.0);
				defaults.put("yawEndDeg", 270.0);
			}
			case CRANE -> {
				defaults.put("startX", ex);
				defaults.put("startY", ey);
				defaults.put("startZ", ez);
				defaults.put("endX", ex);
				defaults.put("endY", ey + 8.0);
				defaults.put("endZ", ez);
				defaults.put("yawDeg", yaw);
				defaults.put("pitchDeg", pitch);
			}
			case SHAKE -> {
				defaults.put("anchorX", ex);
				defaults.put("anchorY", ey);
				defaults.put("anchorZ", ez);
				defaults.put("yawDeg", yaw);
				defaults.put("pitchDeg", pitch);
				defaults.put("distance", 10.0);
				defaults.put("amplitude", 0.35);
				defaults.put("frequencyHz", 18.0);
				defaults.put("beatSync", 1.0);
				defaults.put("beatsPerPulse", 0.5);
			}
			case PATH -> {}
		}
		return defaults;
	}

	private static void putParam(Map<String, String> params, String key, double value) {
		params.put(key, UiNumberFormatter.format(value));
	}

	private static void putParam(Map<String, String> params, String key, float value) {
		params.put(key, UiNumberFormatter.format(value));
	}
}
