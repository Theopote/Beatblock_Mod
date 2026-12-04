package com.beatblock.ui.presenter;

import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.creator.CreationPreset;
import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.selection.BeatBlockSelectionManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.binding.AnimationBindingEngine;
import com.beatblock.timeline.command.CreateQuickStartPerformanceCommand;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.QuickStartWizardPresenter.DoneSummary;
import com.beatblock.ui.presenter.QuickStartWizardPresenter.GenerateOutcome;
import com.beatblock.ui.presenter.QuickStartWizardPresenter.GenerationPhase;
import com.beatblock.ui.presenter.QuickStartWizardPresenter.GenerationProgress;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.function.Supplier;

/**
 * Multi-frame Quick Start generation pipeline executor:
 * manages stage-object/layer creation, choreography/binding/drop generation,
 * transactional rollback on failure/abort, and Undo command registration.
 */
final class QuickStartGenerationExecutor {

	record TickResult(boolean finished, boolean succeeded, String statusMessage, @Nullable GenerateOutcome outcome) {}

	private final AutoMapSettingsPanelPresenter autoMapPresenter;
	private final TimelineBindingEditorPresenter bindingPresenter;
	private final ToolPanelPresenter toolPanelPresenter;
	private final BuildLayersPresenter buildLayersPresenter;
	private final RhythmDropPanelPresenter rhythmDropPresenter;
	private final Supplier<BeatBlockSelectionManager> selectionManager;
	private final Supplier<Timeline> timeline;
	private final Supplier<TimelineEditor> timelineEditor;

	private GenerationPhase phase = GenerationPhase.IDLE;
	private String message = "";
	private float fraction;
	private @Nullable QuickStartGenerationTransaction activeTx;
	private @Nullable CreationPreset activePreset;
	private @Nullable String pendingObjectId;
	private @Nullable String pendingLayerId;
	private @Nullable String pendingObjectName;
	private SmartAutoMapEngine.@Nullable AutoMapResult pendingAutoMapResult;
	private boolean pendingCamera;
	private boolean pendingVfx;
	private @Nullable GenerateOutcome lastOutcome;

	QuickStartGenerationExecutor(
		AutoMapSettingsPanelPresenter autoMapPresenter,
		ToolPanelPresenter toolPanelPresenter,
		BuildLayersPresenter buildLayersPresenter,
		RhythmDropPanelPresenter rhythmDropPresenter,
		TimelineBindingEditorPresenter bindingPresenter,
		Supplier<BeatBlockSelectionManager> selectionManager,
		Supplier<Timeline> timeline,
		Supplier<TimelineEditor> timelineEditor
	) {
		this.autoMapPresenter = autoMapPresenter;
		this.toolPanelPresenter = toolPanelPresenter;
		this.buildLayersPresenter = buildLayersPresenter;
		this.rhythmDropPresenter = rhythmDropPresenter;
		this.bindingPresenter = bindingPresenter;
		this.selectionManager = selectionManager;
		this.timeline = timeline;
		this.timelineEditor = timelineEditor;
	}

	GenerationProgress progress(boolean generating) {
		if (!generating) {
			return GenerationProgress.idle();
		}
		return new GenerationProgress(phase, message, fraction, true);
	}

	@Nullable GenerateOutcome lastOutcome() {
		return lastOutcome;
	}

	void failBeforeStart(String errorMessage) {
		lastOutcome = new GenerateOutcome(PresenterResult.failure(errorMessage), null, null);
		clearState();
	}

	void begin(CreationPreset preset, String objectName) {
		lastOutcome = null;
		activePreset = preset;
		pendingObjectName = objectName;
		pendingObjectId = null;
		pendingLayerId = null;
		pendingAutoMapResult = null;
		pendingCamera = preset.wantsCamera();
		pendingVfx = preset.wantsVfx();
		activeTx = QuickStartGenerationTransaction.begin(timeline.get());
		setProgress(GenerationPhase.CREATE_STAGE_OBJECT, 0.05f);
	}

	TickResult tick() {
		try {
			return switch (phase) {
				case CREATE_STAGE_OBJECT -> runCreateStageObjectPhase();
				case CREATE_CHOREOGRAPHY -> runChoreographyPhase();
				case CREATE_CAMERA -> runCameraPhase();
				case CREATE_VFX -> runVfxPhase();
				case CREATE_DROP_IMPACT -> runDropImpactPhase();
				case FINALIZE -> runFinalizePhase();
				case IDLE -> new TickResult(true, false, "", lastOutcome);
			};
		} catch (RuntimeException ex) {
			return failGeneration(
				PresenterResult.failure(ex.getMessage() != null ? ex.getMessage() : BBTexts.get("beatblock.wizard.unknown_type")),
				pendingAutoMapResult
			);
		}
	}

	TickResult failUnexpected() {
		return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.wizard.unknown_type")), pendingAutoMapResult);
	}

	void abortAndReset() {
		if (activeTx != null) {
			activeTx.rollback(toolPanelPresenter, timeline.get());
			activeTx = null;
		}
		clearState();
	}

	DoneSummary doneSummary(String fallbackObjectName) {
		GenerateOutcome outcome = lastOutcome;
		if (outcome == null || !outcome.result().ok()) {
			return DoneSummary.empty();
		}
		String objectId = outcome.stageObjectId();
		String objectName = "";
		int blockCount = 0;
		if (objectId != null && !objectId.isBlank()) {
			RuntimeStageObject obj = toolPanelPresenter.getStageObject(objectId);
			if (obj != null) {
				objectName = obj.getName() != null ? obj.getName() : "";
				blockCount = obj.getBlocks().size();
			}
		}
		if (objectName.isBlank()) {
			objectName = fallbackObjectName;
		}

		SmartAutoMapEngine.AutoMapResult autoMap = outcome.autoMapResult();
		if (autoMap != null) {
			return new DoneSummary(
				objectName,
				blockCount,
				autoMap.getAnimationEvents(),
				autoMap.getCameraEvents(),
				autoMap.getParticleEvents()
			);
		}

		Timeline tl = timeline.get();
		return new DoneSummary(
			objectName,
			blockCount,
			countTrackEvents(tl, Timeline.TRACK_ID_ANIMATION_AUTO)
				+ countTrackEvents(tl, Timeline.TRACK_ID_ANIMATION_BLOCK),
			countTrackEvents(tl, Timeline.TRACK_ID_CAMERA),
			countTrackEvents(tl, Timeline.TRACK_ID_GLOBAL)
		);
	}

	private TickResult runCreateStageObjectPhase() {
		setProgress(GenerationPhase.CREATE_STAGE_OBJECT, 0.15f);
		CreationPreset preset = activePreset != null ? activePreset : CreationPreset.FULL_CHOREOGRAPHY;
		if (preset.wantsBuildLayer()) {
			BeatBlockSelectionManager mgr = selectionManager.get();
			if (mgr == null) {
				return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.message.selection_manager_unavailable")), null);
			}
			var layerOutcome = buildLayersPresenter.createLayerFromSelection(
				pendingObjectName,
				new ArrayList<>(mgr.getSelectedBlocks())
			);
			if (!layerOutcome.result().ok() || layerOutcome.createdLayerId() == null) {
				return failGeneration(layerOutcome.result(), null);
			}
			BuildLayer layer = buildLayersPresenter.findLayer(layerOutcome.createdLayerId());
			if (layer == null) {
				return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.message.create_layer_failed")), null);
			}
			pendingLayerId = layer.getId();
			pendingObjectId = layer.getStageObjectId();
		} else {
			pendingLayerId = null;
			ToolPanelPresenter.StageObjectCreateRequest createRequest = new ToolPanelPresenter.StageObjectCreateRequest(
				pendingObjectName, false, GroupSortingStrategy.SEQUENTIAL, 0.0
			);
			ToolPanelPresenter.CreateStageObjectOutcome createOutcome =
				toolPanelPresenter.createFromSelectionSnapshot(createRequest);
			if (!createOutcome.result().ok()) {
				return failGeneration(createOutcome.result(), null);
			}
			pendingObjectId = createOutcome.objectId();
		}
		if (activeTx != null) {
			activeTx.recordCreatedStageObject(pendingObjectId);
		}
		if (preset == CreationPreset.DROP_IMPACT) {
			setProgress(GenerationPhase.CREATE_DROP_IMPACT, 0.35f);
		} else {
			setProgress(GenerationPhase.CREATE_CHOREOGRAPHY, 0.35f);
		}
		return inProgress();
	}

	private TickResult runChoreographyPhase() {
		setProgress(GenerationPhase.CREATE_CHOREOGRAPHY, 0.55f);
		CreationPreset preset = activePreset != null ? activePreset : CreationPreset.FULL_CHOREOGRAPHY;
		if (preset.generationStrategy() == CreationPreset.GenerationStrategy.BINDING_TEMPLATE_MAP) {
			return runBindingTemplateChoreography(preset);
		}
		AutoMapSettings settings = preset.buildAutoMapSettings(pendingObjectId, pendingLayerId);
		if (settings == null) {
			return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.wizard.unknown_type")), null);
		}
		var outcome = autoMapPresenter.generate(settings);
		pendingAutoMapResult = outcome.autoMapResult();
		if (pendingAutoMapResult != null && activeTx != null) {
			activeTx.recordGenerationId(pendingAutoMapResult.getGenerationId());
		}
		if (!outcome.result().ok()) {
			return failGeneration(outcome.result(), pendingAutoMapResult);
		}
		advanceAfterChoreography();
		return inProgress();
	}

	private TickResult runBindingTemplateChoreography(CreationPreset preset) {
		Timeline current = timeline.get();
		if (current == null) {
			return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.message.timeline_unavailable")), null);
		}
		int templateIndex = preset.bindingTemplateIndex();
		if (templateIndex < 0) {
			return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.wizard.unknown_type")), null);
		}
		var templateOutcome = bindingPresenter.replaceWithTemplate(
			current, bindingPresenter.loadRules(current), templateIndex
		);
		if (!templateOutcome.success()) {
			return failGeneration(PresenterResult.failure(templateOutcome.message()), null);
		}
		int count = AnimationBindingEngine.applyRules(current, TimelineTrackMeta.ROW_ANIM_BLOCK, true);
		if (count <= 0) {
			return failGeneration(PresenterResult.failure(BBTexts.get("beatblock.message.binding_map_skipped")), null);
		}
		advanceAfterChoreography();
		return inProgress();
	}

	private void advanceAfterChoreography() {
		if (pendingCamera) {
			setProgress(GenerationPhase.CREATE_CAMERA, 0.75f);
		} else if (pendingVfx) {
			setProgress(GenerationPhase.CREATE_VFX, 0.85f);
		} else {
			setProgress(GenerationPhase.FINALIZE, 0.95f);
		}
	}

	private TickResult runCameraPhase() {
		setProgress(GenerationPhase.CREATE_CAMERA, 0.8f);
		if (pendingVfx) {
			setProgress(GenerationPhase.CREATE_VFX, 0.88f);
		} else {
			setProgress(GenerationPhase.FINALIZE, 0.95f);
		}
		return inProgress();
	}

	private TickResult runVfxPhase() {
		setProgress(GenerationPhase.CREATE_VFX, 0.92f);
		setProgress(GenerationPhase.FINALIZE, 0.95f);
		return inProgress();
	}

	private TickResult runDropImpactPhase() {
		setProgress(GenerationPhase.CREATE_DROP_IMPACT, 0.7f);
		RhythmDropPanelPresenter.GenerateRequest request = new RhythmDropPanelPresenter.GenerateRequest(
			RhythmDropPanelPresenter.defaultRequest().fallDurationSeconds(),
			RhythmDropPanelPresenter.defaultRequest().fallHeightBlocks(),
			true,
			pendingObjectId
		);
		var outcome = rhythmDropPresenter.generateFromSelection(request);
		if (outcome.generationId() != null && activeTx != null) {
			activeTx.recordGenerationId(outcome.generationId());
		}
		if (!outcome.result().ok()) {
			return failGeneration(outcome.result(), null);
		}
		setProgress(GenerationPhase.FINALIZE, 0.95f);
		return inProgress();
	}

	private TickResult runFinalizePhase() {
		setProgress(GenerationPhase.FINALIZE, 1f);
		QuickStartTimelineSnapshot before = activeTx != null ? activeTx.state().beforeTimeline() : null;
		String objectId = pendingObjectId;
		RuntimeStageObject createdObject = objectId != null ? toolPanelPresenter.getStageObject(objectId) : null;
		QuickStartTimelineSnapshot after = QuickStartTimelineSnapshot.capture(timeline.get());

		if (activeTx != null) {
			activeTx.commit();
			activeTx = null;
		}
		pushGenerateUndoCommand(before, after, createdObject, pendingCamera, pendingVfx);

		CreationPreset preset = activePreset != null ? activePreset : CreationPreset.FULL_CHOREOGRAPHY;
		String okMsg = successMessage(preset, pendingObjectName, pendingAutoMapResult);
		GenerateOutcome outcome = new GenerateOutcome(
			PresenterResult.success(okMsg), pendingAutoMapResult, pendingObjectId
		);
		lastOutcome = outcome;
		clearState();
		return new TickResult(true, true, okMsg, outcome);
	}

	private void pushGenerateUndoCommand(
		@Nullable QuickStartTimelineSnapshot before,
		QuickStartTimelineSnapshot after,
		@Nullable RuntimeStageObject createdObject,
		boolean includeCamera,
		boolean includeVfx
	) {
		TimelineEditor editor = timelineEditor.get();
		if (editor == null || before == null) return;
		editor.getCommandManager().execute(CreateQuickStartPerformanceCommand.alreadyApplied(
			timeline.get(),
			toolPanelPresenter.stageObjectSystemOrNull(),
			before,
			after,
			createdObject,
			includeCamera,
			includeVfx
		));
	}

	private String successMessage(
		CreationPreset preset,
		@Nullable String objectName,
		SmartAutoMapEngine.@Nullable AutoMapResult autoMapResult
	) {
		int events = autoMapResult != null ? autoMapResult.getAnimationEvents() : 0;
		if (preset == CreationPreset.DROP_IMPACT) {
			return BBTexts.get(preset.generatedMessageKey(), objectName);
		}
		if (preset == CreationPreset.RHYTHM_PATH) {
			int bindingEvents = countTrackEvents(timeline.get(), Timeline.TRACK_ID_ANIMATION_BLOCK);
			return BBTexts.get(preset.generatedMessageKey(), objectName, bindingEvents);
		}
		return BBTexts.get(preset.generatedMessageKey(), objectName, events);
	}

	private void setProgress(GenerationPhase newPhase, float newFraction) {
		this.phase = newPhase;
		this.fraction = Math.max(0f, Math.min(1f, newFraction));
		this.message = switch (newPhase) {
			case CREATE_STAGE_OBJECT -> BBTexts.get("beatblock.wizard.generating.stage_object");
			case CREATE_CHOREOGRAPHY -> BBTexts.get("beatblock.wizard.generating.choreography");
			case CREATE_CAMERA -> BBTexts.get("beatblock.wizard.generating.camera");
			case CREATE_VFX -> BBTexts.get("beatblock.wizard.generating.vfx");
			case CREATE_DROP_IMPACT -> BBTexts.get("beatblock.wizard.generating.drop");
			case FINALIZE -> BBTexts.get("beatblock.wizard.generating.finalize");
			case IDLE -> "";
		};
	}

	private TickResult failGeneration(
		PresenterResult result,
		SmartAutoMapEngine.@Nullable AutoMapResult autoMapResult
	) {
		if (activeTx != null) {
			activeTx.rollback(toolPanelPresenter, timeline.get());
			activeTx = null;
		}
		String msg = result.messageOrEmpty();
		if (msg.isBlank()) {
			msg = BBTexts.get("beatblock.wizard.unknown_type");
		}
		GenerateOutcome outcome = new GenerateOutcome(result, autoMapResult, null);
		lastOutcome = outcome;
		clearState();
		return new TickResult(true, false, msg, outcome);
	}

	private void clearState() {
		phase = GenerationPhase.IDLE;
		message = "";
		fraction = 0f;
		activePreset = null;
		pendingObjectId = null;
		pendingLayerId = null;
		pendingObjectName = null;
		pendingAutoMapResult = null;
		pendingCamera = false;
		pendingVfx = false;
		activeTx = null;
	}

	private static TickResult inProgress() {
		return new TickResult(false, false, "", null);
	}

	private static int countTrackEvents(@Nullable Timeline timeline, String trackId) {
		if (timeline == null || trackId == null || trackId.isBlank()) return 0;
		var track = timeline.getTrack(trackId);
		if (track == null) return 0;
		int total = 0;
		for (var clip : track.getClips()) {
			total += clip.getEvents().size();
		}
		return total;
	}
}
