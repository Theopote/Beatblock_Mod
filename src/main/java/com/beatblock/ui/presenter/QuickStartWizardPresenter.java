package com.beatblock.ui.presenter;

import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.creator.CreationPreset;
import com.beatblock.selection.BeatBlockSelectionManager;
import com.beatblock.selection.SelectionMode;
import com.beatblock.selection.SelectionOperation;
import com.beatblock.timeline.ReferenceBeatResolver;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * 快速开始向导步骤状态机：导入音乐 → 选择创作风格 → 框选方块 → 委托 {@link QuickStartGenerationExecutor} 分帧生成。
 */
public final class QuickStartWizardPresenter {

	public enum Step {
		IMPORT,
		CHOOSE_TYPE,
		SELECT_BLOCKS,
		GENERATE,
		GENERATING,
		DONE
	}

	public enum GenerationPhase {
		IDLE,
		CREATE_STAGE_OBJECT,
		CREATE_CHOREOGRAPHY,
		CREATE_CAMERA,
		CREATE_VFX,
		CREATE_DROP_IMPACT,
		FINALIZE
	}

	public record GenerationProgress(
		GenerationPhase phase,
		String message,
		float fraction,
		boolean active
	) {
		public static GenerationProgress idle() {
			return new GenerationProgress(GenerationPhase.IDLE, "", 0f, false);
		}
	}

	public enum SelectionPhase {
		IDLE,
		SELECTING
	}

	public record ViewState(
		Step step,
		boolean musicLoaded,
		boolean analysisReady,
		int selectionCount,
		CreationPreset creationPreset,
		String stageObjectName,
		String statusMessage
	) {}

	public record SelectionGuideState(
		SelectionPhase phase,
		int blockCount,
		int sizeX,
		int sizeY,
		int sizeZ,
		boolean hasBounds
	) {
		public boolean canContinue() {
			return blockCount > 0;
		}
	}

	public record GenerationPlan(
		int selectionCount,
		String objectName,
		String styleLabel,
		String animationSummary,
		String cameraSummary,
		String vfxSummary
	) {}

	public record OpenSession(
		String audioPath,
		boolean skippedImport
	) {}

	public record AnalysisViewState(
		WizardAnalysisState state,
		int percent,
		@Nullable String message,
		boolean canRetry
	) {
		public boolean ready() {
			return state == WizardAnalysisState.READY;
		}

		public boolean analyzing() {
			return state == WizardAnalysisState.QUEUED || state == WizardAnalysisState.ANALYZING;
		}
	}

	public enum WizardAnalysisState {
		NONE,
		QUEUED,
		ANALYZING,
		READY,
		FAILED,
		MISSING_AUDIO
	}

	public record GenerateOutcome(
		PresenterResult result,
		SmartAutoMapEngine.AutoMapResult autoMapResult,
		String stageObjectId
	) {}

	public record DoneSummary(
		String objectName,
		int blockCount,
		int animationEvents,
		int cameraShots,
		int vfxEvents
	) {
		public static DoneSummary empty() {
			return new DoneSummary("", 0, 0, 0, 0);
		}
	}

	private final AutoMapSettingsPanelPresenter autoMapPresenter;
	private final ToolPanelPresenter toolPanelPresenter;
	private final Supplier<BeatBlockSelectionManager> selectionManager;
	private final Supplier<Timeline> timeline;
	private final Supplier<TimelineEditor> timelineEditor;
	private final QuickStartGenerationExecutor generator;

	private Step step = Step.IMPORT;
	private CreationPreset creationPreset = CreationPreset.FULL_CHOREOGRAPHY;
	private String stageObjectName = "";
	private String statusMessage = "";
	private boolean selectionSessionStarted = false;

	public QuickStartWizardPresenter(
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
		this.selectionManager = selectionManager;
		this.timeline = timeline;
		this.timelineEditor = timelineEditor;
		this.generator = new QuickStartGenerationExecutor(
			autoMapPresenter,
			toolPanelPresenter,
			buildLayersPresenter,
			rhythmDropPresenter,
			bindingPresenter,
			selectionManager,
			timeline,
			timelineEditor
		);
	}

	public ViewState viewState() {
		return new ViewState(
			step,
			isMusicLoaded(),
			isAnalysisReady(),
			selectionCount(),
			creationPreset,
			resolvedStageObjectName(),
			statusMessage
		);
	}

	public SelectionGuideState selectionGuideState() {
		BeatBlockSelectionManager mgr = selectionManager.get();
		int count = selectionCount();
		SelectionPhase phase = (!selectionSessionStarted && count <= 0)
			? SelectionPhase.IDLE
			: SelectionPhase.SELECTING;

		int sizeX = 0, sizeY = 0, sizeZ = 0;
		boolean hasBounds = false;
		if (mgr != null && count > 0) {
			var min = mgr.getBoundingMin();
			var max = mgr.getBoundingMax();
			if (min != null && max != null) {
				sizeX = Math.max(1, max.getX() - min.getX() + 1);
				sizeY = Math.max(1, max.getY() - min.getY() + 1);
				sizeZ = Math.max(1, max.getZ() - min.getZ() + 1);
				hasBounds = true;
			}
		}
		return new SelectionGuideState(phase, count, sizeX, sizeY, sizeZ, hasBounds);
	}

	public GenerationPlan generationPlan() {
		return new GenerationPlan(
			selectionCount(),
			resolvedStageObjectName(),
			creationPreset.styleLabel(),
			creationPreset.animationPlanSummary(),
			creationPreset.cameraPlanSummary(),
			creationPreset.vfxPlanSummary()
		);
	}

	public GenerationProgress generationProgress() {
		return generator.progress(step == Step.GENERATING);
	}

	public Step step() {
		return step;
	}

	public void reset() {
		generator.abortAndReset();
		step = Step.IMPORT;
		creationPreset = CreationPreset.FULL_CHOREOGRAPHY;
		stageObjectName = "";
		statusMessage = "";
		selectionSessionStarted = false;
	}

	public OpenSession prepareOpen() {
		reset();
		String path = currentAudioPath();
		if (isMusicLoaded()) {
			step = Step.CHOOSE_TYPE;
			return new OpenSession(path, true);
		}
		if (!path.isBlank()) {
			statusMessage = musicUnavailableReason(path);
		}
		return new OpenSession(path, false);
	}

	public void setCreationPreset(CreationPreset preset) {
		if (preset != null && preset != CreationPreset.BLANK) {
			creationPreset = preset;
		}
	}

	public CreationPreset creationPreset() {
		return creationPreset;
	}

	public void setStageObjectName(String name) {
		stageObjectName = name != null ? name.trim() : "";
	}

	public String stageObjectName() {
		return resolvedStageObjectName();
	}

	public int indexForCreationPreset(CreationPreset preset) {
		return preset != null ? preset.wizardIndex() : CreationPreset.FULL_CHOREOGRAPHY.wizardIndex();
	}

	public boolean isAnalysisReady() {
		if (creationPreset == CreationPreset.DROP_IMPACT) {
			return hasBeatGrid();
		}
		return autoMapPresenter.canGenerate();
	}

	public boolean canGenerate() {
		return selectionCount() > 0 && isAnalysisReady();
	}

	public AnalysisViewState analysisViewState() {
		String path = currentAudioPath();
		if (path.isBlank()) {
			return new AnalysisViewState(WizardAnalysisState.NONE, 0, null, false);
		}
		Path file = resolveExistingAudioFile(path);
		AudioAsset asset = file != null ? findAssetByPath(file) : null;
		if (file == null || asset == null) {
			return new AnalysisViewState(
				WizardAnalysisState.MISSING_AUDIO, 0, BBTexts.get("beatblock.wizard.analysis.missing_audio"), false
			);
		}
		if (isAnalysisReady()) {
			return new AnalysisViewState(
				WizardAnalysisState.READY, 100, BBTexts.get("beatblock.wizard.music_imported"), false
			);
		}
		return switch (asset.getStatus()) {
			case QUEUED -> new AnalysisViewState(
				WizardAnalysisState.QUEUED, asset.getAnalysisProgressPercent(),
				statusOrDefault(asset, BBTexts.get("beatblock.wizard.analysis.queued")), false
			);
			case ANALYZING -> new AnalysisViewState(
				WizardAnalysisState.ANALYZING, asset.getAnalysisProgressPercent(), statusOrDefault(asset, null), false
			);
			case FAILED -> new AnalysisViewState(
				WizardAnalysisState.FAILED, asset.getAnalysisProgressPercent(), failedMessage(asset), true
			);
			case PENDING -> new AnalysisViewState(
				WizardAnalysisState.FAILED, asset.getAnalysisProgressPercent(),
				statusOrDefault(asset, BBTexts.get("beatblock.wizard.analysis.queued")), true
			);
			case COMPLETED -> new AnalysisViewState(
				WizardAnalysisState.FAILED, asset.getAnalysisProgressPercent(),
				BBTexts.get("beatblock.wizard.analysis_pending"), true
			);
		};
	}

	public PresenterResult retryAnalysis() {
		AudioAsset asset = resolveLoadedAudioAsset();
		if (asset == null) {
			statusMessage = BBTexts.get("beatblock.wizard.analysis.missing_audio");
			return PresenterResult.failure(statusMessage);
		}
		AudioAssetManager.getInstance().startAnalysis(asset);
		statusMessage = BBTexts.get("beatblock.audio.added_and_analyzing", asset.getFileName());
		return PresenterResult.success(statusMessage);
	}

	public void chooseAnotherAudio() {
		statusMessage = "";
		step = Step.IMPORT;
	}

	public String currentAudioFileName() {
		AudioAsset asset = resolveLoadedAudioAsset();
		if (asset != null && asset.getFileName() != null && !asset.getFileName().isBlank()) {
			return asset.getFileName();
		}
		String path = currentAudioPath();
		if (path.isBlank()) return "";
		try {
			Path file = Path.of(path.trim()).getFileName();
			return file != null ? file.toString() : path;
		} catch (RuntimeException ignored) {
			return path;
		}
	}

	public String currentAudioPath() {
		Timeline tl = timeline.get();
		if (tl == null) return "";
		Object audioPath = tl.getMetadata("audioPath");
		return audioPath != null ? String.valueOf(audioPath).trim() : "";
	}

	public PresenterResult importMusic(String path) {
		String trimmed = path != null ? path.trim() : "";
		if (trimmed.isEmpty()) {
			statusMessage = BBTexts.get("beatblock.message.path_empty");
			return PresenterResult.failure(statusMessage);
		}
		AudioAssetManager manager = AudioAssetManager.getInstance();
		if (!manager.isSupportedAudioPath(trimmed)) {
			statusMessage = BBTexts.get("beatblock.audio.unsupported_extensions", manager.getSupportedAudioExtensionsLabel());
			return PresenterResult.failure(statusMessage);
		}
		AudioAsset asset = manager.addFromPath(trimmed);
		if (asset == null) {
			statusMessage = BBTexts.get("beatblock.audio.path_invalid");
			return PresenterResult.failure(statusMessage);
		}
		TimelineEditor editor = timelineEditor.get();
		if (editor == null) {
			statusMessage = BBTexts.get("beatblock.message.timeline_unavailable");
			return PresenterResult.failure(statusMessage);
		}
		editor.connectAudioAsset(asset);
		manager.startAnalysis(asset);
		statusMessage = BBTexts.get("beatblock.audio.added_and_analyzing", asset.getFileName());
		step = Step.CHOOSE_TYPE;
		return PresenterResult.success("");
	}

	public void continueWithLoadedMusic() {
		if (!isMusicLoaded()) {
			statusMessage = BBTexts.get("beatblock.message.import_music_first");
			return;
		}
		statusMessage = "";
		step = Step.CHOOSE_TYPE;
	}

	public void goToStep(Step target) {
		if (target == null || step == Step.GENERATING) return;
		step = target;
		if (target == Step.SELECT_BLOCKS) {
			selectionSessionStarted = selectionCount() > 0;
		}
	}

	public void advanceFromTypeStep() {
		step = Step.SELECT_BLOCKS;
		selectionSessionStarted = selectionCount() > 0;
	}

	public void advanceFromSelectStep() {
		if (selectionCount() > 0) {
			if (stageObjectName == null || stageObjectName.isBlank()) {
				stageObjectName = suggestStageObjectName();
			}
			step = Step.GENERATE;
		} else {
			statusMessage = BBTexts.get("beatblock.wizard.select_blocks_hint");
		}
	}

	public void startSelecting() {
		selectionSessionStarted = true;
		statusMessage = "";
		BeatBlockSelectionManager mgr = selectionManager.get();
		if (mgr != null) {
			mgr.setMode(SelectionMode.BOX);
			mgr.setOperation(SelectionOperation.NEW);
		}
	}

	public void clearSelection() {
		BeatBlockSelectionManager mgr = selectionManager.get();
		if (mgr != null) {
			mgr.clearSelection();
			mgr.setMode(SelectionMode.BOX);
		}
		selectionSessionStarted = true;
		statusMessage = "";
	}

	public void reselect() {
		clearSelection();
		startSelecting();
	}

	@Deprecated
	public void activateBoxSelectTool() {
		startSelecting();
	}

	public void beginGenerate() {
		if (step == Step.GENERATING) return;
		if (selectionCount() <= 0) {
			statusMessage = BBTexts.get("beatblock.wizard.select_blocks_hint");
			generator.failBeforeStart(statusMessage);
			step = Step.GENERATE;
			return;
		}
		if (!isAnalysisReady()) {
			statusMessage = BBTexts.get("beatblock.wizard.analysis_pending");
			generator.failBeforeStart(statusMessage);
			step = Step.GENERATE;
			return;
		}
		generator.begin(creationPreset, resolvedStageObjectName());
		step = Step.GENERATING;
		statusMessage = "";
	}

	public @Nullable GenerateOutcome tickGenerate() {
		if (step != Step.GENERATING) {
			return generator.lastOutcome();
		}
		QuickStartGenerationExecutor.TickResult tick = generator.tick();
		if (tick.finished()) {
			statusMessage = tick.statusMessage();
			step = tick.succeeded() ? Step.DONE : Step.GENERATE;
			return tick.outcome();
		}
		return null;
	}

	public GenerateOutcome generate() {
		beginGenerate();
		if (step != Step.GENERATING) {
			GenerateOutcome last = generator.lastOutcome();
			return last != null ? last : new GenerateOutcome(PresenterResult.failure(statusMessage), null, null);
		}
		GenerateOutcome outcome = null;
		int guard = 32;
		while (step == Step.GENERATING && guard-- > 0) {
			outcome = tickGenerate();
		}
		if (step == Step.GENERATING) {
			var failed = generator.failUnexpected();
			statusMessage = failed.statusMessage();
			step = Step.GENERATE;
			return failed.outcome();
		}
		return outcome != null ? outcome : generator.lastOutcome();
	}

	public @Nullable GenerateOutcome lastGenerateOutcome() {
		return generator.lastOutcome();
	}

	public DoneSummary doneSummary() {
		return generator.doneSummary(resolvedStageObjectName());
	}

	public boolean hasChoreographyPlan() {
		Timeline tl = timeline.get();
		return tl != null && ChoreographyPlanStore.hasPlan(tl);
	}

	public String doneRefinementHint() {
		DoneSummary summary = doneSummary();
		String key = creationPreset.doneRefinementHintKey(hasChoreographyPlan());
		String objectLabel = summary.objectName().isBlank()
			? BBTexts.get("beatblock.wizard.done.refinement.object_fallback")
			: summary.objectName();
		return BBTexts.get(key, objectLabel);
	}

	private static String failedMessage(AudioAsset asset) {
		String error = asset.getErrorMessage();
		if (error != null && !error.isBlank()) return error.trim();
		String info = asset.getInfoMessage();
		if (info != null && !info.isBlank()) return info.trim();
		return BBTexts.get("beatblock.wizard.analysis.failed");
	}

	private static @Nullable String statusOrDefault(AudioAsset asset, @Nullable String fallback) {
		String text = asset.getProcessingStatusText();
		return text != null && !text.isBlank() ? text.trim() : fallback;
	}

	private boolean isMusicLoaded() {
		return resolveLoadedAudioAsset() != null;
	}

	private boolean hasBeatGrid() {
		return ReferenceBeatResolver.resolveBeatTimesSeconds(timeline.get()).length > 0;
	}

	private int selectionCount() {
		BeatBlockSelectionManager mgr = selectionManager.get();
		return mgr != null ? mgr.getSelectionCount() : 0;
	}

	private @Nullable AudioAsset resolveLoadedAudioAsset() {
		String path = currentAudioPath();
		if (path.isBlank()) return null;
		Path file = resolveExistingAudioFile(path);
		return file != null ? findAssetByPath(file) : null;
	}

	private static @Nullable Path resolveExistingAudioFile(String rawPath) {
		try {
			Path path = Path.of(rawPath.trim()).toAbsolutePath().normalize();
			return Files.isRegularFile(path) ? path : null;
		} catch (RuntimeException ignored) {
			return null;
		}
	}

	private static @Nullable AudioAsset findAssetByPath(Path file) {
		String normalized = file.toAbsolutePath().normalize().toString();
		for (AudioAsset asset : AudioAssetManager.getInstance().getAssets()) {
			if (asset.getPath() != null
				&& asset.getPath().toAbsolutePath().normalize().toString().equals(normalized)) {
				return asset;
			}
		}
		return null;
	}

	private String musicUnavailableReason(String path) {
		return resolveExistingAudioFile(path) == null
			? BBTexts.get("beatblock.audio.path_invalid")
			: BBTexts.get("beatblock.message.import_music_first");
	}

	private String resolvedStageObjectName() {
		if (stageObjectName != null && !stageObjectName.isBlank()) {
			return stageObjectName.trim();
		}
		return suggestStageObjectName();
	}

	String suggestStageObjectName() {
		var existingObjects = toolPanelPresenter.listStageObjects();
		int counter = 1;
		while (counter < 10_000) {
			String candidate = formatBuildingName(counter);
			boolean taken = existingObjects.stream().anyMatch(obj ->
				candidate.equalsIgnoreCase(obj.name()) || candidate.equalsIgnoreCase(obj.id()));
			if (!taken) return candidate;
			counter++;
		}
		return "Building " + counter;
	}

	private static String formatBuildingName(int counter) {
		String key = "beatblock.wizard.object_name.building";
		String formatted = BBTexts.get(key, counter);
		if (formatted == null || formatted.isBlank() || formatted.equals(key) || !formatted.contains(Integer.toString(counter))) {
			return "Building " + counter;
		}
		return formatted;
	}
}
