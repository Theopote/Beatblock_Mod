package com.beatblock.timeline.project;

import com.beatblock.BeatBlock;
import com.beatblock.audio.AudioLoader;
import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.client.BeatBlockAuthoritativeWorldMutator;
import com.beatblock.client.layer.BuildLayerWorldStore;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.BuildLayerWorldWritePlan;
import com.beatblock.stage.StageManager;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.WaveformData;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.PresenterResult;
import com.google.gson.JsonObject;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Project lifecycle: New / Open / Save / Save As and session-switch cleanup.
 * MenuBar is UI; dirty gates use {@link UnsavedChangesCoordinator}.
 */
public final class ProjectSessionController {

	private static final Duration LAYER_RESTORE_TIMEOUT = Duration.ofSeconds(10);

	public enum SaveRoute {
		/** Wrote to current projectPath. */
		SAVED,
		/** No projectPath — UI must open Save As. */
		NEEDS_SAVE_AS,
		/** Save failed; path unchanged; dirty unchanged. */
		FAILED
	}

	public record SaveOutcome(SaveRoute route, PresenterResult result) {
		public boolean ok() {
			return route == SaveRoute.SAVED && result != null && result.ok();
		}

		public static SaveOutcome saved(PresenterResult result) {
			return new SaveOutcome(SaveRoute.SAVED, result);
		}

		public static SaveOutcome needsSaveAs() {
			return new SaveOutcome(SaveRoute.NEEDS_SAVE_AS,
				PresenterResult.failure(BBTexts.get("beatblock.message.save_as_required")));
		}

		public static SaveOutcome failed(PresenterResult result) {
			return new SaveOutcome(SaveRoute.FAILED, result);
		}
	}

	private final ProjectSessionState session;
	private final UnsavedChangesCoordinator unsaved;
	private final ProjectRuntimeResetService runtimeReset;
	private final Supplier<Timeline> timeline;
	private final Supplier<@Nullable TimelineEditor> timelineEditor;
	private final Supplier<BuildLayerManager> layerManager;
	private final Supplier<AudioLoader> audioLoader;
	private final Supplier<@Nullable StageManager> stageManager;
	private @Nullable BuildLayerWorldWritePlan pendingWorldWritePlan;

	public ProjectSessionController(
		Supplier<Timeline> timeline,
		Supplier<@Nullable TimelineEditor> timelineEditor,
		Supplier<BuildLayerManager> layerManager,
		Supplier<AudioLoader> audioLoader,
		Supplier<@Nullable StageManager> stageManager
	) {
		this(ProjectSessionState.get(), timeline, timelineEditor, layerManager, audioLoader, stageManager);
	}

	public ProjectSessionController(
		ProjectSessionState session,
		Supplier<Timeline> timeline,
		Supplier<@Nullable TimelineEditor> timelineEditor,
		Supplier<BuildLayerManager> layerManager,
		Supplier<AudioLoader> audioLoader,
		Supplier<@Nullable StageManager> stageManager
	) {
		this.session = session != null ? session : ProjectSessionState.get();
		this.timeline = timeline;
		this.timelineEditor = timelineEditor;
		this.layerManager = layerManager;
		this.audioLoader = audioLoader;
		this.stageManager = stageManager != null ? stageManager : () -> null;
		this.unsaved = new UnsavedChangesCoordinator();
		this.runtimeReset = new ProjectRuntimeResetService(timelineEditor);
	}

	public ProjectSessionState session() {
		return session;
	}

	public UnsavedChangesCoordinator unsavedChanges() {
		return unsaved;
	}

	public ProjectRuntimeResetService runtimeReset() {
		return runtimeReset;
	}

	public boolean isDirty() {
		return session.isDirty();
	}

	public boolean hasProjectPath() {
		return !defaultSaveProjectPath().isBlank();
	}

	public String defaultSaveProjectPath() {
		return session.projectPathString();
	}

	/**
	 * Save to current projectPath; if none, returns {@link SaveRoute#NEEDS_SAVE_AS}.
	 */
	public SaveOutcome save() {
		String path = defaultSaveProjectPath();
		if (path == null || path.isBlank()) {
			return SaveOutcome.needsSaveAs();
		}
		PresenterResult result = saveAs(path);
		return result.ok() ? SaveOutcome.saved(result) : SaveOutcome.failed(result);
	}

	/**
	 * Save As: write to {@code rawPath}; update projectPath only after success.
	 */
	public PresenterResult saveAs(String rawPath) {
		String path = rawPath != null ? rawPath.trim() : "";
		if (path.isEmpty()) {
			return PresenterResult.failure(BBTexts.get("beatblock.message.path_empty"));
		}
		Timeline current = timeline.get();
		if (current == null) {
			return PresenterResult.failure(BBTexts.get("beatblock.message.timeline_unavailable"));
		}
		String previousPath = stringMeta(current, "projectPath");
		try {
			Path abs = Path.of(path).toAbsolutePath().normalize();
			OscProjectStore.save(abs, current, layerManager.get());
			current.setMetadata("projectPath", abs.toString());
			Object id = current.getMetadata("projectId");
			if (id != null && !String.valueOf(id).isBlank()) {
				session.syncIdentity(String.valueOf(id), abs.toString());
			}
			session.markSaved(abs);
			return PresenterResult.success(BBTexts.get("beatblock.message.project_saved"));
		} catch (Exception e) {
			// Failure must not update path / dirty.
			if (!previousPath.isBlank()) {
				current.setMetadata("projectPath", previousPath);
			} else {
				current.setMetadata("projectPath", null);
			}
			return PresenterResult.failure(BBTexts.get("beatblock.message.save_failed", e.getMessage()));
		}
	}

	public PresenterResult saveProject(String rawPath) {
		return saveAs(rawPath);
	}

	/**
	 * Reset to a fresh empty project (transactional). Caller must confirm discard when dirty.
	 * On failure, live Timeline / BuildLayers are restored from an in-memory backup.
	 */
	public PresenterResult newProject() {
		Timeline current = timeline.get();
		if (current == null) {
			return PresenterResult.failure(BBTexts.get("beatblock.message.timeline_unavailable"));
		}
		String newId = UUID.randomUUID().toString();
		pendingWorldWritePlan = null;
		BuildLayerManager layers = layerManager.get();
		boolean[] restoreStarted = {false};
		boolean[] documentCommitted = {false};
		try {
			BuildLayerWorldStore.onProjectSwitchStarted();
			runtimeReset.reset(ProjectRuntimeResetService.Mode.PREPARE_SWITCH);
			ProjectDocumentLoader.newProjectTransactional(current, layers, newId, () -> {
				restoreStarted[0] = true;
				restoreLayersBeforeSwap(layers);
			});
				documentCommitted[0] = true;
				StageManager stages = stageManager.get();
				if (stages != null) {
					try {
						stages.clear();
					} catch (RuntimeException stageFailure) {
						// Document already reset; stage clear is best-effort presentation cleanup.
						BeatBlock.LOGGER.debug("StageManager.clear failed during New Project", stageFailure);
					}
				}
				if (layers != null) {
					layers.cancelAllPendingDeletes();
				}
				runtimeReset.reset(ProjectRuntimeResetService.Mode.AFTER_DOCUMENT_SWAP);
				session.markNewProject(newId);
				BuildLayerWorldStore.onProjectReady();
				return PresenterResult.success(BBTexts.get("beatblock.message.project_new"));
		} catch (Exception e) {
			if (restoreStarted[0] && !documentCommitted[0] && layers != null) {
				layers.reapplyHiddenLayersAfterFailedSwap();
			}
			BuildLayerWorldStore.onProjectReady();
			return PresenterResult.failure(BBTexts.get("beatblock.message.new_project_failed", e.getMessage()));
		}
	}

	/**
	 * Transactional open. Required audio preparation happens before the live document
	 * swap. Unsafe embedded paths soft-fail with a re-import warning; preparation or
	 * commit failures restore the prior document, session identity and audio.
	 */
	public PresenterResult openProject(String rawPath) {
		String path = rawPath != null ? rawPath.trim() : "";
		if (path.isEmpty()) {
			return PresenterResult.failure(BBTexts.get("beatblock.message.path_empty"));
		}
		Timeline current = timeline.get();
		if (current == null) {
			return PresenterResult.failure(BBTexts.get("beatblock.message.timeline_unavailable"));
		}
		BuildLayerManager layers = layerManager.get();
		boolean[] restoreStarted = {false};
		boolean[] documentCommitted = {false};
		boolean[] audioCommitAttempted = {false};
		JsonObject previousRoot = null;
		LiveDocumentSnapshot previousDocument = null;
		AudioLoader.AudioSnapshot previousAudioState = null;
		BuildLayerWorldWritePlan previousPendingWorldWritePlan = pendingWorldWritePlan;
		String previousSessionPath = session.projectPathString();
		String previousProjectId = session.projectId();
		boolean previouslyDirty = session.isDirty();
		try {
			BuildLayerWorldStore.onProjectSwitchStarted();
			pendingWorldWritePlan = null;
			Path opened = Path.of(path).toAbsolutePath().normalize();
			JsonObject candidate = OscProjectStore.readRoot(opened);
			String referencedAudio = candidate.has("audioPath") && !candidate.get("audioPath").isJsonNull()
				? candidate.get("audioPath").getAsString()
				: "";
			Path projectRoot = opened.getParent();
			if (projectRoot == null) {
				throw new IllegalStateException("工程文件没有父目录");
			}

			previousRoot = OscProjectStore.toRoot(current, layers,
				stringMeta(current, "projectPath"), stringMeta(current, "projectId"));
			previousDocument = captureLiveDocument(current);
			AudioLoader loader = audioLoader.get();
			if (loader != null) previousAudioState = loader.captureAudioState();

			AudioLoader.PreparedProjectAudio preparedAudio = null;
			boolean audioSoftFailure = false;
			if (loader != null && !referencedAudio.isBlank()) {
				try {
					preparedAudio = loader.prepareProjectAudio(referencedAudio, projectRoot);
				} catch (AudioPathPolicy.PolicyException unsafe) {
					audioSoftFailure = true;
					BeatBlock.LOGGER.warn("BeatBlock: refused unsafe embedded audio path={} project={} reason={}",
						referencedAudio, opened, unsafe.getMessage());
				}
			}

			runtimeReset.reset(ProjectRuntimeResetService.Mode.PREPARE_SWITCH);
			var open = ProjectDocumentLoader.openTransactional(opened, current, layers, () -> {
				restoreStarted[0] = true;
				restoreLayersBeforeSwap(layers);
			});
			documentCommitted[0] = true;
			OscProjectStore.LoadedProject loaded = open.loaded();
			applyLoadedIdentity(current, loaded);
			current.setMetadata(AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA, projectRoot.toString());
			current.setMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA, null);
			TimelineAudioBindingSupport.rebuildRuntimeBindings(current, projectRoot);
			if (audioSoftFailure || referencedAudio.isBlank()) {
				audioCommitAttempted[0] = true;
				if (loader != null && !loader.clearAudio()) {
					throw new IllegalStateException("MusicPlayer 不可用，无法清理上一个工程音频");
				}
				if (audioSoftFailure) current.setMetadata("audioPath", null);
			} else if (preparedAudio != null) {
				audioCommitAttempted[0] = true;
				if (!loader.commitPreparedProjectAudio(preparedAudio)) {
					throw new IllegalStateException("工程音频提交失败");
				}
			}

			if (layers != null) {
				layers.cancelAllPendingDeletes();
			}
			runtimeReset.reset(ProjectRuntimeResetService.Mode.AFTER_DOCUMENT_SWAP);
			World world = BuildLayerManager.currentWorld();
			pendingWorldWritePlan = layers != null
				? layers.previewPersistedWorldState(world)
				: null;
			if (pendingWorldWritePlan != null && pendingWorldWritePlan.isEmpty()) {
				pendingWorldWritePlan = null;
			}
				session.onProjectOpened(loaded.getProjectId(), opened.toString());
				BuildLayerWorldStore.onProjectReady();
			if (audioSoftFailure) {
				return PresenterResult.success(BBTexts.get("beatblock.message.project_opened_audio_failed"));
			}
				if (loaded.hasBrokenReferences()) {
					return PresenterResult.success(BBTexts.get(
						"beatblock.message.project_opened_broken_references",
						loaded.getTargetIntegrity().danglingReferenceCount()));
				}
				if (loaded.hasBindingIssues()) {
					return PresenterResult.success(BBTexts.get(
						"beatblock.message.project_opened_binding_issues",
						loaded.getTargetIntegrity().bindingIssueCount()));
				}
				return PresenterResult.success(BBTexts.get("beatblock.message.project_opened"));
		} catch (IOException | RuntimeException e) {
			if (documentCommitted[0] && previousRoot != null) {
				try {
					OscProjectStore.applyRoot(OscProjectStore.copyRoot(previousRoot), layers, current);
				} catch (IOException | RuntimeException restoreFailure) {
					e.addSuppressed(restoreFailure);
				}
			}
			if (restoreStarted[0] && previousDocument != null) {
				try {
					restoreLiveDocument(current, previousDocument);
				} catch (RuntimeException restoreFailure) {
					e.addSuppressed(restoreFailure);
				}
			}
			Path previousProjectRoot = previousProjectRootOf(previousSessionPath, previousDocument);
			if (previousProjectRoot != null) {
				try {
					TimelineAudioBindingSupport.rebuildRuntimeBindings(current, previousProjectRoot);
				} catch (RuntimeException restoreFailure) {
					e.addSuppressed(restoreFailure);
				}
			}
			if (layers != null && restoreStarted[0]) {
				layers.reapplyHiddenLayersAfterFailedSwap();
			}
			if (audioCommitAttempted[0]) {
				AudioLoader loader = audioLoader.get();
				try {
					if (loader != null && !loader.restoreAudioState(previousAudioState)) {
						throw new IllegalStateException("无法恢复上一个工程音频");
					}
				} catch (RuntimeException restoreFailure) {
					e.addSuppressed(restoreFailure);
				}
			}
			pendingWorldWritePlan = previousPendingWorldWritePlan;
			session.syncIdentity(previousProjectId, previousSessionPath.isBlank() ? null : previousSessionPath);
			if (previouslyDirty) {
				session.markDocumentEdited();
			} else {
				session.markClean();
			}
			BuildLayerWorldStore.onProjectReady();
			return PresenterResult.failure(BBTexts.get("beatblock.message.open_failed", e.getMessage()));
		}
	}

	private record LiveDocumentSnapshot(
		Map<String, Object> metadata,
		@Nullable WaveformData waveform,
		Map<String, FeatureTrack> featureTracks,
		Map<String, WaveformData> stemWaveforms
	) {}

	private static LiveDocumentSnapshot captureLiveDocument(Timeline timeline) {
		Map<String, FeatureTrack> features = new LinkedHashMap<>();
		for (FeatureTrack track : timeline.getFeatureTracks().values()) {
			FeatureTrack copy = new FeatureTrack(track.getKey(), track.getLabel());
			for (FeatureEvent event : track.getEvents()) {
				copy.addEvent(new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
			features.put(track.getKey(), copy);
		}
		Map<String, WaveformData> stemWaveforms = new LinkedHashMap<>();
		for (String key : timeline.getStemWaveformKeys()) {
			stemWaveforms.put(key, timeline.getStemWaveform(key));
		}
		return new LiveDocumentSnapshot(
			new LinkedHashMap<>(timeline.getMetadata()),
			timeline.getWaveform(),
			features,
			stemWaveforms
		);
	}

	private static void restoreLiveDocument(Timeline timeline, LiveDocumentSnapshot snapshot) {
		for (String key : timeline.getMetadata().keySet()) {
			timeline.setMetadata(key, null);
		}
		for (Map.Entry<String, Object> entry : snapshot.metadata().entrySet()) {
			timeline.setMetadata(entry.getKey(), entry.getValue());
		}
		timeline.setWaveform(snapshot.waveform());
		timeline.clearFeatureTracks();
		for (FeatureTrack track : snapshot.featureTracks().values()) {
			for (FeatureEvent event : track.getEvents()) {
				timeline.addFeatureEvent(track.getKey(), track.getLabel(),
					new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
		}
		for (String key : timeline.getStemWaveformKeys()) {
			if (!snapshot.stemWaveforms().containsKey(key)) timeline.setStemWaveform(key, null);
		}
		for (Map.Entry<String, WaveformData> entry : snapshot.stemWaveforms().entrySet()) {
			timeline.setStemWaveform(entry.getKey(), entry.getValue());
		}
		timeline.sortAll();
	}

	private void restoreLayersBeforeSwap(@Nullable BuildLayerManager layers) {
		if (layers == null) return;
		try {
			BeatBlockAuthoritativeWorldMutator.awaitFutureOrThrow(
				layers.restoreHiddenLayersForProjectSwitch(),
				LAYER_RESTORE_TIMEOUT,
				"layer-project-switch"
			);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while restoring hidden build layers before project switch", e);
		} catch (TimeoutException | ExecutionException e) {
			throw new IllegalStateException("Failed to restore hidden build layers before project switch", e);
		}
	}

	public @Nullable BuildLayerWorldWritePlan pendingWorldWritePlan() {
		return pendingWorldWritePlan;
	}

	public PresenterResult confirmPendingWorldWrite() {
		BuildLayerWorldWritePlan preview = pendingWorldWritePlan;
		if (preview == null) {
			return PresenterResult.failure(BBTexts.get("beatblock.message.world_write_not_pending"));
		}
		BuildLayerManager layers = layerManager.get();
		World world = BuildLayerManager.currentWorld();
		if (layers == null || world == null || !layers.confirmPersistedWorldState(world, preview)) {
			pendingWorldWritePlan = null;
			return PresenterResult.failure(BBTexts.get("beatblock.message.world_write_scope_changed"));
		}
		try {
			if (!layers.applyPersistedWorldState(world)) {
				layers.clearPersistedWorldStateConfirmation();
				return PresenterResult.failure(BBTexts.get("beatblock.message.world_write_scope_changed"));
			}
			pendingWorldWritePlan = null;
			return PresenterResult.success(BBTexts.get("beatblock.message.world_write_applied"));
		} catch (RuntimeException e) {
			layers.clearPersistedWorldStateConfirmation();
			pendingWorldWritePlan = null;
			return PresenterResult.failure(BBTexts.get("beatblock.message.world_write_failed", e.getMessage()));
		}
	}

	public void cancelPendingWorldWrite() {
		pendingWorldWritePlan = null;
		BuildLayerManager layers = layerManager.get();
		if (layers != null) {
			layers.clearPersistedWorldStateConfirmation();
		}
	}

	/** Close BeatBlock after unsaved gate: shared runtime cleanup then UI callback. */
	public void closeBeatBlock(Runnable onCloseUi) {
		pendingWorldWritePlan = null;
		runtimeReset.reset(ProjectRuntimeResetService.Mode.CLOSE_UI);
		if (onCloseUi != null) {
			onCloseUi.run();
		}
	}

	private static void applyLoadedIdentity(Timeline current, OscProjectStore.LoadedProject loaded) {
		if (!loaded.getTimelineName().isBlank()) {
			current.setName(loaded.getTimelineName());
		}
		current.setMetadata("projectId", loaded.getProjectId());
		current.setMetadata("projectPath", loaded.getProjectPath());
		if (!loaded.getAudioPath().isBlank()) {
			current.setMetadata("audioPath", loaded.getAudioPath());
		}
		current.setMarkers(loaded.getMarkers());
	}

	private static @Nullable Path previousProjectRootOf(
		String previousSessionPath,
		@Nullable LiveDocumentSnapshot previousDocument
	) {
		if (previousDocument != null) {
			Object rootMeta = previousDocument.metadata().get(AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA);
			if (rootMeta != null) {
				String raw = String.valueOf(rootMeta).trim();
				if (!raw.isBlank()) {
					try {
						return Path.of(raw);
					} catch (RuntimeException ignored) {
						// Fall through to session path parent.
					}
				}
			}
		}
		if (previousSessionPath == null || previousSessionPath.isBlank()) return null;
		try {
			Path opened = Path.of(previousSessionPath);
			return opened.getParent();
		} catch (RuntimeException ex) {
			return null;
		}
	}

	private static String stringMeta(Timeline timeline, String key) {
		Object v = timeline.getMetadata(key);
		return v != null ? String.valueOf(v).trim() : "";
	}

	/** 仅接受可转换的本地路径或本地 file: URI；UNC/远程 scheme 由中央策略拒绝。 */
	public static boolean isLoadableLocalAudioPath(String path) {
		try {
			AudioPathPolicy.parseLocalPath(path);
			return true;
		} catch (AudioPathPolicy.PolicyException | RuntimeException ex) {
			return false;
		}
	}
}
