package com.beatblock.ui.presenter;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.command.Command;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.command.UpdateAnimationEventCommand;
import com.beatblock.timeline.editing.AnimationEventFormInput;
import com.beatblock.timeline.editing.AnimationEventPropertiesEditor;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.AnimationTypeReplace;
import com.beatblock.timeline.editing.ImpactAnchorEventParamsEditor;
import com.beatblock.timeline.editing.MotionQualityEventParamsEditor;
import com.beatblock.timeline.editing.TimelineEventMovePolicy;
import com.beatblock.timeline.editing.WorldTrajectoryEventParamsEditor;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.payload.DispatchModel;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.payload.StageEventPayload;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.payload.StepParams;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesPresenter.BatchAnimationEditRequest;
import com.beatblock.ui.presenter.EventPropertiesPresenter.BatchEditOutcome;
import com.beatblock.ui.util.UiNumberFormatter;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Specialized presenter for Animation event properties, form snapshots, options, and batch edits.
 */
final class AnimationEventPropertiesPresenter {

	private final Predicate<String> stageObjectExists;
	private final Predicate<String> blockIdValid;
	private final Supplier<List<EventPropertiesOption>> animationOptionsSupplier;
	private final Supplier<List<EventPropertiesOption>> targetOptionsSupplier;
	private final EventPropertiesCommitter committer;

	AnimationEventPropertiesPresenter(
		Predicate<String> stageObjectExists,
		Predicate<String> blockIdValid,
		Supplier<List<EventPropertiesOption>> animationOptionsSupplier,
		Supplier<List<EventPropertiesOption>> targetOptionsSupplier,
		EventPropertiesCommitter committer
	) {
		this.stageObjectExists = stageObjectExists;
		this.blockIdValid = blockIdValid;
		this.animationOptionsSupplier = animationOptionsSupplier;
		this.targetOptionsSupplier = targetOptionsSupplier;
		this.committer = committer;
	}

	List<EventPropertiesOption> actionOptions() {
		List<EventPropertiesOption> options = new ArrayList<>();
		for (TimelineAnimationActionMode mode : TimelineAnimationActionMode.values()) {
			String label = switch (mode) {
				case ANIMATE -> BBTexts.get("beatblock.event.action.animate");
				case PLACE -> BBTexts.get("beatblock.event.action.place");
				case CLEAR -> BBTexts.get("beatblock.event.action.clear");
				case BUILD -> BBTexts.get("beatblock.event.action.build");
			};
			options.add(new EventPropertiesOption(mode.name(), label + " [" + mode.name() + "]"));
		}
		return options;
	}

	List<EventPropertiesOption> animationOptions() {
		return animationOptionsSupplier.get();
	}

	List<EventPropertiesOption> targetOptions() {
		return targetOptionsSupplier.get();
	}

	ApplyResult applyAnimationEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventFormInput input,
		WorldTrajectoryEventParamsEditor.FormInput trajectoryInput
	) {
		return applyAnimationEvent(ref, timeline, commandManager, input, trajectoryInput, null, null);
	}

	ApplyResult applyAnimationEvent(
		EventPropertiesRef ref,
		Timeline timeline,
		CommandManager commandManager,
		AnimationEventFormInput input,
		WorldTrajectoryEventParamsEditor.@Nullable FormInput trajectoryInput,
		ImpactAnchorEventParamsEditor.@Nullable FormInput impactInput,
		MotionQualityEventParamsEditor.@Nullable FormInput motionInput
	) {
		if (commandManager == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
		}
		if (ref == null || ref.event() == null) {
			return new ApplyResult.Err(BBTexts.get("beatblock.message.no_animation_event"));
		}
		var result = AnimationEventPropertiesEditor.buildUpdatedSnapshot(
			input,
			new HashMap<>(ref.event().getParameters()),
			stageObjectExists,
			blockIdValid
		);
		if (result instanceof AnimationEventPropertiesEditor.Result.Err(String message)) {
			return new ApplyResult.Err(message);
		}
		AnimationEventSnapshot after = ((AnimationEventPropertiesEditor.Result.Ok) result).snapshot();
		Map<String, Object> merged = new HashMap<>(after.parameters());
		if (WorldTrajectoryEventParamsEditor.supports(input.animationId())) {
			if (trajectoryInput != null) {
				var trajectoryResult = WorldTrajectoryEventParamsEditor.merge(merged, input.animationId(), trajectoryInput);
				if (trajectoryResult instanceof WorldTrajectoryEventParamsEditor.MergeResult.Err(String message)) {
					return new ApplyResult.Err(message);
				}
				merged = new HashMap<>(((WorldTrajectoryEventParamsEditor.MergeResult.Ok) trajectoryResult).parameters());
			}
		} else {
			WorldTrajectoryEventParamsEditor.clear(merged);
		}

		// clearManagedParameters strips Impact keys — rewrite after Apply (AE.1.3 / R1).
		double startSeconds = after.timeSeconds();
		double durationSeconds = Math.max(0.01, after.clipEndSeconds() - after.clipStartSeconds());
		double documentStart = ref.event().getTimeSeconds();
		double documentDuration = resolveDocumentDurationSeconds(ref);
		var impactIntent = impactInput != null
			? impactInput.intent()
			: ImpactAnchorEventParamsEditor.EditIntent.NONE;
		boolean impactSupported = ImpactAnchorEventParamsEditor.supports(input.animationId());
		boolean musicalAuthoring = impactSupported && (
			ImpactAnchorTiming.modeOf(ref.event().getParameters()) == ImpactAnchorMode.MUSICAL_IMPACT
				|| (impactInput != null
				&& ImpactAnchorEventParamsEditor.parseMode(impactInput.modeRaw()) == ImpactAnchorMode.MUSICAL_IMPACT)
		);

		if (impactSupported) {
			// clearManagedParameters strips Impact keys — restore document SoT before merge (BB-351).
			restoreImpactKeysFromDocument(merged, ref.event().getParameters());
			// Musical path: ignore basic Start/Duration overwrite unless Impact intent drives timing.
			if (musicalAuthoring) {
				startSeconds = documentStart;
				durationSeconds = documentDuration;
			}
			if (impactInput != null) {
				java.util.List<ImpactAnchorEventParamsEditor.EditIntent> sequence = impactInput.intents();
				if (sequence.isEmpty()) {
					sequence = java.util.List.of(ImpactAnchorEventParamsEditor.EditIntent.NONE);
				}
				// BB-361: apply every changed intent in order — no silent drop.
				for (ImpactAnchorEventParamsEditor.EditIntent stepIntent : sequence) {
					var stepInput = new ImpactAnchorEventParamsEditor.FormInput(
						impactInput.modeRaw(),
						impactInput.impactTimeRaw(),
						impactInput.anticipationRaw(),
						impactInput.releaseRaw(),
						stepIntent
					);
					var impactResult = ImpactAnchorEventParamsEditor.merge(
						merged, input.animationId(), startSeconds, durationSeconds, stepInput);
					if (impactResult instanceof ImpactAnchorEventParamsEditor.MergeResult.Err(String message)) {
						return new ApplyResult.Err(message);
					}
					ImpactAnchorEventParamsEditor.MergeResult.Ok ok =
						(ImpactAnchorEventParamsEditor.MergeResult.Ok) impactResult;
					merged = new HashMap<>(ok.parameters());
					startSeconds = ok.timeSeconds();
					durationSeconds = ok.durationSeconds();
				}
			} else if (musicalAuthoring && impactIntent == ImpactAnchorEventParamsEditor.EditIntent.NONE) {
				startSeconds = documentStart;
				durationSeconds = documentDuration;
			}
		} else {
			merged.remove(ImpactAnchorTiming.KEY_MODE);
			merged.remove(ImpactAnchorTiming.KEY_OFFSET);
		}

		if (MotionQualityEventParamsEditor.supports(input.animationId())) {
			if (motionInput != null) {
				var motionResult = MotionQualityEventParamsEditor.merge(merged, input.animationId(), motionInput);
				if (motionResult instanceof MotionQualityEventParamsEditor.MergeResult.Err(String message)) {
					return new ApplyResult.Err(message);
				}
				merged = new HashMap<>(((MotionQualityEventParamsEditor.MergeResult.Ok) motionResult).parameters());
			}
		}

		// BB-352: payload durationSeconds is SoT for cache/compiler — keep in same command.
		merged.put("durationSeconds", durationSeconds);

		after = new AnimationEventSnapshot(
			startSeconds,
			merged,
			startSeconds,
			startSeconds + durationSeconds
		);
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(ref.event(), ref.clip());
		return committer.commitEventEditResult(ref, timeline, commandManager, before, after);
	}

	EventPropertiesFormSnapshot buildFormSnapshot(EventPropertiesRef ref, Timeline timeline) {
		String refKey = EventPropertiesRef.refKey(ref);
		if (ref == null || ref.clip() == null) {
			return emptyFormSnapshot(refKey);
		}
		if (ref.event() == null) {
			return new EventPropertiesFormSnapshot(
				refKey,
				UiNumberFormatter.format(ref.clip().getStartTimeSeconds()),
				UiNumberFormatter.format(ref.clip().getEndTimeSeconds()),
				CameraPathMetadata.isPathVisible(timeline, ref.clip().getId()),
				"", "", "", "", "", "", "", "", "", "", "", "", "", "", "",
				"", false, Map.of(),
				"", "", "", "", "", "",
				"", "", "", "", "", "",
				"", false, "FIRST"
			);
		}

		TimelineEvent event = ref.event();
		Map<String, Object> params = event.getParameters();
		StageEventPayload payload = StageEventPayloadCodec.decode(params);
		String animationId = payload.animationType();
		WorldTrajectoryEventParamsEditor.FormInput trajectory = WorldTrajectoryEventParamsEditor.readForm(params, animationId);

		String placeBlock = payload.resolvePlaceBlockId().orElse("minecraft:diamond_block");
		String flashBlock = "minecraft:gold_block";
		SpatialParams spatial = SpatialParams.DEFAULT;
		StepParams step = StepParams.DEFAULT;
		if (payload instanceof StageEventPayload.Animate animate) {
			if (animate.flashBlockId() != null && !animate.flashBlockId().isBlank()) {
				flashBlock = animate.flashBlockId();
			}
			spatial = animate.spatial();
			step = animate.step();
		}

		String camSegDuration = "";
		boolean camSegPathVisible = false;
		Map<String, String> camSegParams = Map.of();
		if (event.getType() == EventType.CAMERA_SEGMENT) {
			camSegDuration = UiNumberFormatter.format(ref.clip().getDurationSeconds());
			camSegPathVisible = CameraPathMetadata.isPathVisible(timeline, ref.clip().getId());
			Map<String, String> segParams = new HashMap<>();
			for (Map.Entry<String, Object> entry : params.entrySet()) {
				String key = entry.getKey();
				if ("kind".equals(key)) continue;
				segParams.put(key, UiNumberFormatter.formatParamValue(entry.getValue()));
			}
			camSegParams = Map.copyOf(segParams);
		}

		String camX = "", camY = "", camZ = "", camYaw = "", camPitch = "", camEase = "";
		if (event.getType() == EventType.CAMERA_KEYFRAME) {
			camX = UiNumberFormatter.format(EventParameterReaders.numericParam(params, "x", 0));
			camY = UiNumberFormatter.format(EventParameterReaders.numericParam(params, "y", 0));
			camZ = UiNumberFormatter.format(EventParameterReaders.numericParam(params, "z", 0));
			camYaw = UiNumberFormatter.format(EventParameterReaders.numericParam(params, "yawDeg", 0));
			camPitch = UiNumberFormatter.format(EventParameterReaders.numericParam(params, "pitchDeg", 0));
			camEase = EventParameterReaders.stringParam(params, "ease", "SMOOTH");
		}

		double durationDisplay = params.containsKey("durationSeconds") ? payload.durationSeconds() : 0.25;
		double energyDisplay = params.containsKey("energy") ? payload.energy() : 1.0;
		double energyThresholdDisplay = params.containsKey("energyThreshold") ? payload.energyThreshold() : 0.15;
		double sequentialDelay = spatial.hasExplicitDelay() ? spatial.sequentialDelaySeconds() : 0.0;
		String spanDisplay = spatial.hasExplicitSpan()
			? UiNumberFormatter.format(spatial.propagationSpanSeconds())
			: "";

		return new EventPropertiesFormSnapshot(
			refKey, "", "", false,
			UiNumberFormatter.format(event.getTimeSeconds()),
			UiNumberFormatter.format(durationDisplay),
			UiNumberFormatter.format(energyDisplay),
			UiNumberFormatter.format(energyThresholdDisplay),
			UiNumberFormatter.format(sequentialDelay),
			String.valueOf(Math.max(1, step.blocksPerBeat())),
			UiNumberFormatter.format(step.distancePaceSecondsPerBlock()),
			UiNumberFormatter.format(step.distancePaceMinGapSeconds()),
			UiNumberFormatter.format(step.cameraNearDistance()),
			UiNumberFormatter.format(step.cameraFarDistance()),
			UiNumberFormatter.format(step.cameraNearScale()),
			UiNumberFormatter.format(step.cameraFarScale()),
			UiNumberFormatter.format(step.cameraEdgePriority()),
			placeBlock, flashBlock,
			camSegDuration, camSegPathVisible, camSegParams,
			camX, camY, camZ, camYaw, camPitch, camEase,
			trajectory.singleBlockX(), trajectory.singleBlockY(), trajectory.singleBlockZ(),
			trajectory.meteorHeight(), trajectory.meteorScatter(), trajectory.impactThreshold(),
			spanDisplay,
			spatial.reverse(),
			spatial.impactAlign().name()
		);
	}

	AnimationEditorViewState readAnimationEditorState(Map<String, Object> params) {
		Map<String, Object> safeParams = params != null ? params : Map.of();
		StageEventPayload payload = StageEventPayloadCodec.decode(safeParams);

		boolean inheritGroupSpatial = true;
		boolean stepDispatch = false;
		boolean cameraAdaptiveStep = false;
		boolean cameraFrustumGating = false;
		boolean usePhaseAnimation = false;
		boolean vfxEnabled = true;
		String stepStartMode = StepParams.DEFAULT.stepStartMode();
		String stepCompletionMode = StepParams.DEFAULT.stepCompletionMode();
		String pacingMode = StepParams.DEFAULT.pacingMode();
		String spatialMode = SpatialParams.DEFAULT.mode().name();

		boolean spatialReverse = false;
		String impactAlign = "FIRST";
		if (payload instanceof StageEventPayload.Animate animate) {
			inheritGroupSpatial = animate.spatial().inheritGroupSpatial();
			stepDispatch = animate.dispatchModel() == DispatchModel.STEP;
			StepParams step = animate.step();
			cameraAdaptiveStep = step.cameraAdaptiveStep();
			cameraFrustumGating = step.cameraFrustumGating();
			usePhaseAnimation = step.usePhaseAnimation();
			vfxEnabled = animate.vfxEnabled();
			stepStartMode = step.stepStartMode();
			stepCompletionMode = step.stepCompletionMode();
			pacingMode = step.pacingMode();
			spatialMode = animate.spatial().mode().name();
			spatialReverse = animate.spatial().reverse();
			impactAlign = animate.spatial().impactAlign().name();
		}

		Map<String, Object> ext = payload.extensions();
		return new AnimationEditorViewState(
			payload.animationType(),
			payload.targetObject(),
			payload.actionMode().name(),
			inheritGroupSpatial,
			stepDispatch,
			cameraAdaptiveStep,
			cameraFrustumGating,
			usePhaseAnimation,
			vfxEnabled,
			stepStartMode,
			stepCompletionMode,
			pacingMode,
			spatialMode,
			stringExt(ext, "mappingProfile", "manual"),
			stringExt(ext, "sourceStem", "-"),
			stringExt(ext, "sourceFeature", ""),
			stringExt(ext, "generatedBy", ""),
			spatialReverse,
			impactAlign
		);
	}

	int countSelectedAnimationEvents(Timeline timeline, SelectionState selectionState) {
		if (timeline == null || selectionState == null) return 0;
		int count = 0;
		for (String eventId : selectionState.getSelectedEvents()) {
			if (findAnimationEventRef(timeline, eventId) != null) {
				count++;
			}
		}
		return count;
	}

		BatchEditOutcome applyBatchAnimationEdit(
			Timeline timeline,
			SelectionState selectionState,
			CommandManager commandManager,
			BatchAnimationEditRequest request
		) {
			return applyBatchAnimationEdit(timeline, selectionState, commandManager, request, null);
		}

		BatchEditOutcome applyBatchAnimationEdit(
			Timeline timeline,
			SelectionState selectionState,
			CommandManager commandManager,
			BatchAnimationEditRequest request,
			@Nullable TimelineEditor editor
		) {
			if (commandManager == null) {
				return new BatchEditOutcome(0, BBTexts.get("beatblock.common.timeline_editor_not_initialized"));
			}
			if (timeline == null || selectionState == null || request == null) {
				return new BatchEditOutcome(0, BBTexts.get("beatblock.event.batch.none"));
			}
			boolean hasChange = request.energy() != null
				|| (request.animationId() != null && !request.animationId().isBlank())
				|| request.timeOffsetSeconds() != null
				|| request.actionMode() != null
				|| request.durationScale() != null
				|| request.fixedDurationSeconds() != null
				|| (request.customParameters() != null && !request.customParameters().isEmpty());
			if (!hasChange) {
				return new BatchEditOutcome(0, BBTexts.get("beatblock.event.batch.no_changes"));
			}

			record PendingBatchEdit(
				EventPropertiesRef ref,
				AnimationEventSnapshot before,
				AnimationEventParams updatedParams
			) {}

			List<PendingBatchEdit> pending = new ArrayList<>();
			for (String eventId : selectionState.getSelectedEvents()) {
				EventPropertiesRef ref = findAnimationEventRef(timeline, eventId);
				if (ref == null) continue;
				if (ref.track() == null || ref.clip() == null || ref.event() == null) {
					return new BatchEditOutcome(0, BBTexts.get("beatblock.message.event_edit_failed"));
				}
				if (editor != null && isTrackLocked(timeline, editor, ref.track().getId())) {
					continue;
				}
				try {
					AnimationEventSnapshot captured = AnimationEventSnapshot.capture(
						ref.event(), ref.clip(), timeline, ref.clip().getId()
					);
					AnimationEventSnapshot before = withSingleEventTime(captured, ref.event().getId());
					AnimationEventParams parsed = AnimationEventParams.fromParameterMap(before.parameters());
					AnimationEventParams updatedParams = getAnimationEventParams(request, parsed);
					if (request.customParameters() != null && !request.customParameters().isEmpty()) {
						updatedParams = updatedParams.withMergedExtensions(request.customParameters());
					}
					pending.add(new PendingBatchEdit(ref, before, updatedParams));
				} catch (RuntimeException ex) {
					return new BatchEditOutcome(
						0,
						ex.getMessage() != null && !ex.getMessage().isBlank()
							? ex.getMessage()
							: BBTexts.get("beatblock.message.event_edit_failed")
					);
				}
			}
			if (pending.isEmpty()) {
				return new BatchEditOutcome(0, BBTexts.get("beatblock.event.batch.none"));
			}

			double sharedDelta = 0.0;
			if (request.timeOffsetSeconds() != null) {
				List<TimelineEventMovePolicy.TimedMember> members = new ArrayList<>();
				for (PendingBatchEdit edit : pending) {
					TimelineEventMovePolicy.TimedMember timed = TimelineEventMovePolicy.TimedMember.of(
						edit.ref().clip(),
						edit.ref().event(),
						edit.before().timeSeconds()
					);
					if (timed != null) {
						members.add(timed);
					}
				}
				sharedDelta = TimelineEventMovePolicy.limitSharedDelta(
					request.timeOffsetSeconds(), members);
			}

			List<Command> parts = new ArrayList<>();
			for (PendingBatchEdit edit : pending) {
				EventPropertiesRef ref = edit.ref();
				AnimationEventSnapshot before = edit.before();
				Map<String, Object> params = edit.updatedParams().toParameterMap();
				double newTime = before.timeSeconds();
				if (request.timeOffsetSeconds() != null) {
					TimelineEventMovePolicy.MoveBounds bounds = TimelineEventMovePolicy.boundsFor(
						ref.clip(), ref.event());
					if (!bounds.isFixed()) {
						newTime = before.timeSeconds() + sharedDelta;
					}
				}
				AnimationEventSnapshot after = new AnimationEventSnapshot(
					newTime,
					params,
					before.clipStartSeconds(),
					before.clipEndSeconds(),
					Map.of(ref.event().getId(), newTime),
					before.timelineMetadata(),
					before.timelineDurationSeconds()
				);
				if (before.equals(after)) {
					continue;
				}
				parts.add(new UpdateAnimationEventCommand(
					timeline, ref.track().getId(), ref.clip().getId(), ref.event().getId(), before, after
				));
			}
			if (parts.isEmpty()) {
				return new BatchEditOutcome(0, BBTexts.get("beatblock.event.batch.none"));
			}

			CompositeCommand composite = new CompositeCommand(parts);
			if (!commandManager.execute(composite)) {
				return new BatchEditOutcome(0, BBTexts.get("beatblock.message.event_edit_failed"));
			}
			timeline.sortAll();
			return new BatchEditOutcome(parts.size(), null);
	}

	static List<EventPropertiesOption> collectAnimationOptions(
		Supplier<Map<String, AnimationDefinition>> librarySupplier
	) {
		List<EventPropertiesOption> options = new ArrayList<>();
		options.add(new EventPropertiesOption("", BBTexts.get("beatblock.common.unbound")));
		Map<String, AnimationDefinition> library = librarySupplier != null ? librarySupplier.get() : null;
		if (library == null || library.isEmpty()) return options;
		List<AnimationDefinition> defs = new ArrayList<>(library.values());
		defs.sort(Comparator.comparing(AnimationDefinition::getName, String.CASE_INSENSITIVE_ORDER));
		for (AnimationDefinition def : defs) {
			options.add(new EventPropertiesOption(def.getId(), def.getName() + " [" + def.getId() + "]"));
		}
		return options;
	}

	static List<EventPropertiesOption> collectTargetOptions(Supplier<List<RuntimeStageObject>> objectsSupplier) {
		List<EventPropertiesOption> options = new ArrayList<>();
		options.add(new EventPropertiesOption("", BBTexts.get("beatblock.common.unbound")));
		List<RuntimeStageObject> objects = objectsSupplier != null ? objectsSupplier.get() : null;
		if (objects == null || objects.isEmpty()) return options;
		List<RuntimeStageObject> sorted = new ArrayList<>(objects);
		sorted.sort(Comparator.comparing(RuntimeStageObject::getName, String.CASE_INSENSITIVE_ORDER));
		for (RuntimeStageObject object : sorted) {
			options.add(new EventPropertiesOption(object.getId(), object.getName() + " [" + object.getId() + "]"));
		}
		return options;
	}

	private static @NotNull AnimationEventParams getAnimationEventParams(
		BatchAnimationEditRequest request,
		AnimationEventParams parsed
	) {
		if (request.replaceAnimationType() && request.animationId() != null && !request.animationId().isBlank()) {
			double duration = request.fixedDurationSeconds() != null
				? request.fixedDurationSeconds()
				: parsed.durationSeconds();
			if (request.durationScale() != null) duration *= request.durationScale();
			return AnimationTypeReplace.apply(parsed, request.animationId(), duration);
		}
		float energy = request.energy() != null ? request.energy() : parsed.energy();
		String animationType = request.animationId() != null && !request.animationId().isBlank()
			? request.animationId() : parsed.animationType();
		TimelineAnimationActionMode actionMode = request.actionMode() != null
			? request.actionMode() : parsed.actionMode();
		double duration = parsed.durationSeconds();
		if (request.durationScale() != null) duration *= request.durationScale();
		if (request.fixedDurationSeconds() != null) duration = request.fixedDurationSeconds();
		return new AnimationEventParams(
			actionMode, animationType, parsed.targetObject(), energy, duration, parsed.eventOrigin(), parsed.extensions()
		);
	}

	private static AnimationEventSnapshot withSingleEventTime(AnimationEventSnapshot snapshot, String eventId) {
		if (snapshot == null || eventId == null || eventId.isBlank()) return snapshot;
		double time = snapshot.clipEventTimesById().getOrDefault(eventId, snapshot.timeSeconds());
		return new AnimationEventSnapshot(
			snapshot.timeSeconds(),
			snapshot.parameters(),
			snapshot.clipStartSeconds(),
			snapshot.clipEndSeconds(),
			Map.of(eventId, time),
			snapshot.timelineMetadata(),
			snapshot.timelineDurationSeconds()
		);
	}

		private static EventPropertiesRef findAnimationEventRef(Timeline timeline, String eventId) {
			if (timeline == null || eventId == null || eventId.isBlank()) return null;
			for (Track track : timeline.getTracks()) {
				for (Clip clip : track.getClips()) {
					TimelineEvent event = clip.getEvent(eventId);
					if (event != null && event.getType() == EventType.ANIMATION) {
						return new EventPropertiesRef(track, clip, event);
					}
				}
			}
			return null;
		}

		private static boolean isTrackLocked(
			Timeline timeline,
			@Nullable TimelineEditor editor,
			@Nullable String trackId
		) {
			if (editor == null || trackId == null || trackId.isBlank()) {
				return false;
			}
			return TimelineInteractiveTrackSlots.isTrackLocked(
				timeline, editor.getTrackListState(), trackId);
		}

	private static double resolveDocumentDurationSeconds(EventPropertiesRef ref) {
		Map<String, Object> params = ref.event().getParameters();
		Object durationRaw = params.get("durationSeconds");
		if (durationRaw instanceof Number number && Double.isFinite(number.doubleValue())) {
			return Math.max(0.01, number.doubleValue());
		}
		if (ref.clip() != null) {
			return Math.max(0.01, ref.clip().getEndTimeSeconds() - ref.clip().getStartTimeSeconds());
		}
		return 0.35;
	}

	private static void restoreImpactKeysFromDocument(
		Map<String, Object> merged,
		Map<String, Object> documentParams
	) {
		if (merged == null || documentParams == null) {
			return;
		}
		if (documentParams.containsKey(ImpactAnchorTiming.KEY_MODE)) {
			merged.put(ImpactAnchorTiming.KEY_MODE, documentParams.get(ImpactAnchorTiming.KEY_MODE));
		}
		if (documentParams.containsKey(ImpactAnchorTiming.KEY_OFFSET)) {
			merged.put(ImpactAnchorTiming.KEY_OFFSET, documentParams.get(ImpactAnchorTiming.KEY_OFFSET));
		}
	}

	private static String stringExt(Map<String, Object> ext, String key, String fallback) {
		if (ext == null || !ext.containsKey(key) || ext.get(key) == null) return fallback;
		return String.valueOf(ext.get(key));
	}

	private static EventPropertiesFormSnapshot emptyFormSnapshot(String refKey) {
		return new EventPropertiesFormSnapshot(
			refKey, "", "", false,
			"", "", "", "", "", "", "", "", "", "", "", "", "", "", "",
			"", false, Map.of(),
			"", "", "", "", "", "",
			"", "", "", "", "", "",
			"", false, "FIRST"
		);
	}
}
