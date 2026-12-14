package com.beatblock.ui.presenter;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.GlobalEventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.AnimationEventFormInput;
import com.beatblock.timeline.editing.GlobalEventPropertiesEditor;
import com.beatblock.timeline.editing.ImpactAnchorEventParamsEditor;
import com.beatblock.timeline.editing.MotionQualityEventParamsEditor;
import com.beatblock.timeline.editing.WorldTrajectoryEventParamsEditor;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.generation.DistancePacing;
import com.beatblock.timeline.playback.GlobalEventPayload;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 事件属性面板统一门面：协调
 * {@link AnimationEventPropertiesPresenter}、{@link CameraEventPropertiesPresenter}、
 * {@link GlobalEventPropertiesPresenter} 与 {@link ClipTimingPropertiesPresenter}。
 */
public final class EventPropertiesPresenter {

	public sealed interface ApplyResult {
		record Ok() implements ApplyResult {}
		record Err(String message) implements ApplyResult {}
	}

	public record CameraViewSample(double x, double y, double z, float yaw, float pitch) {}

	public record BatchAnimationEditRequest(
		@Nullable Float energy,
		@Nullable String animationId,
		@Nullable Double timeOffsetSeconds,
		@Nullable TimelineAnimationActionMode actionMode,
		@Nullable Double durationScale,
		@Nullable Double fixedDurationSeconds,
		@Nullable Map<String, Object> customParameters,
		boolean replaceAnimationType
	) {
		/** Soft batch edit: merge fields without stripping animation-specific params. */
		public BatchAnimationEditRequest(
			@Nullable Float energy,
			@Nullable String animationId,
			@Nullable Double timeOffsetSeconds,
			@Nullable TimelineAnimationActionMode actionMode,
			@Nullable Double durationScale,
			@Nullable Double fixedDurationSeconds,
			@Nullable Map<String, Object> customParameters
		) {
			this(energy, animationId, timeOffsetSeconds, actionMode, durationScale, fixedDurationSeconds, customParameters, false);
		}

		/** Animation Library Apply: replace animation type and clear incompatible params. */
		public static BatchAnimationEditRequest replaceAnimation(String animationId, double fixedDurationSeconds) {
			return new BatchAnimationEditRequest(
				null, animationId, null, null, null, fixedDurationSeconds, null, true
			);
		}
	}

	public record BatchEditOutcome(int updatedCount, @Nullable String errorMessage) {
		public boolean success() {
			return errorMessage == null || errorMessage.isBlank();
		}
	}

	public record GlobalFormSnapshot(String time, String name, int typeIndex) {}

	public record AudioClipFormSnapshot(String label, String path, String start, String end) {}

	public record ClipTimingFormSnapshot(String start, String end) {}

	public record BuildLayerClipSummary(String trackLabel, @Nullable String layerName, int eventCount) {}

	@FunctionalInterface
	public interface CameraViewProvider {
		CameraViewSample currentView();
	}

	private final GlobalEventPropertiesPresenter globalPresenter;
	private final ClipTimingPropertiesPresenter clipTimingPresenter;
	private final CameraEventPropertiesPresenter cameraPresenter;
	private final AnimationEventPropertiesPresenter animationPresenter;

	public EventPropertiesPresenter(
		Predicate<String> stageObjectExists,
		Predicate<String> blockIdValid,
		Supplier<List<EventPropertiesOption>> animationOptionsSupplier,
		Supplier<List<EventPropertiesOption>> targetOptionsSupplier,
		CameraViewProvider cameraViewProvider
	) {
		this(stageObjectExists, blockIdValid, animationOptionsSupplier, targetOptionsSupplier, cameraViewProvider, null);
	}

	public EventPropertiesPresenter(
		Predicate<String> stageObjectExists,
		Predicate<String> blockIdValid,
		Supplier<List<EventPropertiesOption>> animationOptionsSupplier,
		Supplier<List<EventPropertiesOption>> targetOptionsSupplier,
		CameraViewProvider cameraViewProvider,
		@Nullable Runnable afterDocumentEdit
	) {
		EventPropertiesCommitter committer = new EventPropertiesCommitter(afterDocumentEdit);
		this.globalPresenter = new GlobalEventPropertiesPresenter(committer);
		this.clipTimingPresenter = new ClipTimingPropertiesPresenter(committer);
		this.cameraPresenter = new CameraEventPropertiesPresenter(cameraViewProvider, committer);
		this.animationPresenter = new AnimationEventPropertiesPresenter(
			stageObjectExists, blockIdValid, animationOptionsSupplier, targetOptionsSupplier, committer
		);
	}

	public EventPropertiesRef resolvePropertiesRef(Timeline timeline, SelectionState selectionState) {
		return clipTimingPresenter.resolvePropertiesRef(timeline, selectionState);
	}

	public GlobalFormSnapshot buildGlobalFormSnapshot(EventPropertiesRef ref) {
		return globalPresenter.buildGlobalFormSnapshot(ref);
	}

	public GlobalEventPropertiesEditor.PayloadFormSnapshot buildGlobalPayloadFormSnapshot(EventPropertiesRef ref) {
		return globalPresenter.buildGlobalPayloadFormSnapshot(ref);
	}

	public ApplyResult applyGlobalPayloadEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double timeSeconds,
		GlobalEventPayload payload
	) {
		return globalPresenter.applyGlobalPayloadEvent(ref, timeline, commandManager, timeSeconds, payload);
	}

	public ApplyResult applyGlobalEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double timeSeconds,
		GlobalEventType type,
		String name
	) {
		return globalPresenter.applyGlobalEvent(ref, timeline, commandManager, timeSeconds, type, name);
	}

	public AudioClipFormSnapshot buildAudioClipFormSnapshot(EventPropertiesRef ref, Timeline timeline) {
		return clipTimingPresenter.buildAudioClipFormSnapshot(ref, timeline);
	}

	public ClipTimingFormSnapshot buildClipTimingFormSnapshot(EventPropertiesRef ref, Timeline timeline) {
		return clipTimingPresenter.buildClipTimingFormSnapshot(ref);
	}

	public BuildLayerClipSummary buildBuildLayerClipSummary(
		EventPropertiesRef ref,
		Timeline timeline,
		@Nullable BuildLayerManager layerManager
	) {
		return clipTimingPresenter.buildBuildLayerClipSummary(ref, layerManager);
	}

	public ApplyResult applyAudioClipProperties(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		@Nullable String label
	) {
		return clipTimingPresenter.applyAudioClipProperties(ref, timeline, commandManager, newStart, newEnd, label);
	}

	public ApplyResult applyClipTiming(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		@Nullable Map<String, String> metadataUpdates
	) {
		return clipTimingPresenter.applyClipTiming(ref, timeline, commandManager, newStart, newEnd, metadataUpdates);
	}

	public boolean isTrackLocked(Timeline timeline, TimelineEditor editor, String trackId) {
		return clipTimingPresenter.isTrackLocked(timeline, editor, trackId);
	}

	public List<EventPropertiesOption> actionOptions() {
		return animationPresenter.actionOptions();
	}

	public List<EventPropertiesOption> animationOptions() {
		return animationPresenter.animationOptions();
	}

	public List<EventPropertiesOption> targetOptions() {
		return animationPresenter.targetOptions();
	}

	public ApplyResult applyAnimationEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventFormInput input
	) {
		return animationPresenter.applyAnimationEvent(ref, timeline, commandManager, input, null);
	}

	public ApplyResult applyAnimationEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventFormInput input,
		WorldTrajectoryEventParamsEditor.FormInput trajectoryInput
	) {
		return animationPresenter.applyAnimationEvent(ref, timeline, commandManager, input, trajectoryInput);
	}

	public ApplyResult applyAnimationEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventFormInput input,
		WorldTrajectoryEventParamsEditor.@Nullable FormInput trajectoryInput,
		ImpactAnchorEventParamsEditor.@Nullable FormInput impactInput,
		MotionQualityEventParamsEditor.@Nullable FormInput motionInput
	) {
		return animationPresenter.applyAnimationEvent(
			ref, timeline, commandManager, input, trajectoryInput, impactInput, motionInput);
	}

	public ApplyResult applyCameraClipOnly(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		boolean pathVisible
	) {
		return applyCameraClipOnly(ref, timeline, commandManager, newStart, newEnd, pathVisible, null);
	}

	public ApplyResult applyCameraClipOnly(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double newStart,
		double newEnd,
		boolean pathVisible,
		com.beatblock.timeline.editing.CameraPathTimingPolicy.@Nullable Mode explicitIntent
	) {
		return cameraPresenter.applyCameraClipOnly(
			ref, timeline, commandManager, newStart, newEnd, pathVisible, explicitIntent);
	}

	public ApplyResult applyCameraKindChange(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		CameraSegmentKind newKind
	) {
		return cameraPresenter.applyCameraKindChange(ref, timeline, commandManager, newKind);
	}

	public ApplyResult applyCameraSegment(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		double durationSeconds,
		boolean pathVisible,
		Map<String, String> rawParams
	) {
		return cameraPresenter.applyCameraSegment(ref, timeline, commandManager, durationSeconds, pathVisible, rawParams);
	}

	public ApplyResult applyCameraKeyframe(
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
		return cameraPresenter.applyCameraKeyframe(ref, timeline, commandManager, newTime, x, y, z, yaw, pitch, ease);
	}

	public ApplyResult deleteCameraKeyframe(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager
	) {
		return cameraPresenter.deleteCameraKeyframe(ref, timeline, commandManager);
	}

	public Optional<Map<String, String>> captureSegmentViewParams(CameraSegmentKind kind) {
		return cameraPresenter.captureSegmentViewParams(kind);
	}

	public Optional<CameraViewSample> currentCameraView() {
		return cameraPresenter.currentCameraView();
	}

	public Map<String, Object> defaultSegmentParams(CameraSegmentKind kind) {
		return cameraPresenter.defaultSegmentParams(kind);
	}

	public static boolean isPathVisible(Timeline timeline, String clipId) {
		return CameraPathMetadata.isPathVisible(timeline, clipId);
	}

	public static double defaultDistancePaceSeconds() {
		return DistancePacing.DEFAULT_SECONDS_PER_BLOCK_UNIT;
	}

	public static double defaultDistancePaceMinGap() {
		return DistancePacing.DEFAULT_MIN_GAP_SECONDS;
	}

	public EventPropertiesFormSnapshot buildFormSnapshot(EventPropertiesRef ref, Timeline timeline) {
		return animationPresenter.buildFormSnapshot(ref, timeline);
	}

	public AnimationEditorViewState readAnimationEditorState(Map<String, Object> params) {
		return animationPresenter.readAnimationEditorState(params);
	}

	public static List<EventPropertiesOption> collectAnimationOptions(
		Supplier<Map<String, AnimationDefinition>> librarySupplier
	) {
		return AnimationEventPropertiesPresenter.collectAnimationOptions(librarySupplier);
	}

	public static List<EventPropertiesOption> collectTargetOptions(Supplier<List<RuntimeStageObject>> objectsSupplier) {
		return AnimationEventPropertiesPresenter.collectTargetOptions(objectsSupplier);
	}

	public int countSelectedAnimationEvents(Timeline timeline, SelectionState selectionState) {
		return animationPresenter.countSelectedAnimationEvents(timeline, selectionState);
	}

		public BatchEditOutcome applyBatchAnimationEdit(
			Timeline timeline,
			SelectionState selectionState,
			CommandManager commandManager,
			BatchAnimationEditRequest request
		) {
			return animationPresenter.applyBatchAnimationEdit(timeline, selectionState, commandManager, request, null);
		}

		public BatchEditOutcome applyBatchAnimationEdit(
			Timeline timeline,
			SelectionState selectionState,
			CommandManager commandManager,
			BatchAnimationEditRequest request,
			@Nullable TimelineEditor editor
		) {
			return animationPresenter.applyBatchAnimationEdit(
				timeline, selectionState, commandManager, request, editor);
		}
	}
