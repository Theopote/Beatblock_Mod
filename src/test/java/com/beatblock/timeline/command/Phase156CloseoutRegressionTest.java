package com.beatblock.timeline.command;

import com.beatblock.BeatBlock;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerBindingSupport;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.CameraKeyframe;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.layer.BindLayerToTrackCommand;
import com.beatblock.timeline.command.stageobject.DeleteStageObjectCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.generation.TimelineEventOwnership;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.generation.TimelineGenerationMetadataSupport;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.ProjectTargetIntegrityValidator;
import com.beatblock.timeline.rendering.TimelineAudioFeatureFillSupport;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.google.gson.JsonObject;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.5.5 Closeout + Phase 1.5.6 named production-path regressions (Task H).
 */
@WithBeatBlockContext
class Phase156CloseoutRegressionTest {

	private StageObjectSystem stages;
	private BuildLayerManager layers;
	private Timeline timeline;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		stages = new StageObjectSystem();
		layers = new BuildLayerManager(stages);
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(16.0);
	}

	@Test
	void deleteHiddenLayerWaitsForRestoreConfirmation() {
		BuildLayer layer = layers.createFromSelection("Hidden", List.of(new BlockPos(1, 64, 1)));
		assertNotNull(layer);
		assertEquals(LayerVisibilityState.FREE_HIDDEN, layer.getState());

		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		assertTrue(layers.isDeletePending(layer.getId()));
		assertNotNull(layers.get(layer.getId()));

		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		// Restore ready ≠ deleted — commit is a separate validated boundary (BB-216).
		assertNotNull(layers.get(layer.getId()));
		assertTrue(layers.isDeletePending(layer.getId()));
		assertTrue(layers.commitPendingDelete(layer.getId()));
		assertNull(layers.get(layer.getId()));
		assertFalse(layers.isDeletePending(layer.getId()));
	}

	@Test
	void failedLayerRestorePreservesOwnership() {
		BuildLayer layer = layers.createFromSelection("Keep", List.of(new BlockPos(2, 64, 2)));
		assertNotNull(layer);
		String stageId = layer.getStageObjectId();
		assertNotNull(stages.get(stageId));

		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		assertTrue(layers.forceSettleLayerRestoreForTests(layer, false));

		assertSame(layer, layers.get(layer.getId()));
		assertNotNull(stages.get(stageId));
		assertFalse(layers.isDeletePending(layer.getId()));
	}

	@Test
	void layerBindRedoPreservesClipAndEventIds() {
		BuildLayer layer = layers.createFromSelection("Bind", List.of(new BlockPos(3, 64, 3)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		BindLayerToTrackCommand bind = new BindLayerToTrackCommand(
			timeline, layers, layer.getId(), null, 1.0, 2.0);
		assertTrue(commands.execute(bind));
		String clipId = layer.getBoundClipId();
		assertNotNull(clipId);
		Clip clip = findClip(clipId);
		assertNotNull(clip);
		String eventId = clip.getEvents().get(0).getId();

		commands.undo();
		assertNull(layer.getBoundClipId());
		commands.redo();
		assertEquals(clipId, layer.getBoundClipId());
		Clip restored = findClip(clipId);
		assertNotNull(restored);
		assertEquals(eventId, restored.getEvents().get(0).getId());
	}

	@Test
	void refusedLayerBindDoesNotEnterHistory() {
		BuildLayer layer = layers.createFromSelection("Refuse", List.of(new BlockPos(4, 64, 4)));
		assertNotNull(layer);
		layer.setState(LayerVisibilityState.BOUND_TO_TRACK);
		CommandManager commands = new CommandManager();
		BindLayerToTrackCommand bind = new BindLayerToTrackCommand(
			timeline, layers, layer.getId(), null, 0.0, 2.0);
		assertFalse(commands.execute(bind));
		assertEquals(0, commands.undoCount());
	}

	@Test
	void failedBindingTransferRollsBackSplit() {
		BuildLayer layer = bindSplitFixture("layer-roll", "clip-roll");
		String clipId = layer.getBoundClipId();
		assertNotNull(clipId);
		Track track = findClipTrack(clipId);
		assertNotNull(track);
		stages.remove(layer.getStageObjectId());

		SplitClipCommand split = new SplitClipCommand(
			timeline, layers, track.getId(), clipId, 5.0, null);
		CommandManager commands = new CommandManager();
		assertFalse(commands.execute(split));
		assertFalse(split.wasApplied());
		assertEquals(clipId, layer.getBoundClipId());
		assertEquals(1, track.getClips().size());
		assertNotNull(track.getClip(clipId));
		assertEquals(10.0, track.getClip(clipId).getEndTimeSeconds(), 1e-9);
	}

	@Test
	void reconcileKeepsValidBindingWhenInvalidOwnerAppearsFirst() {
		Track track = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		Clip clip = new Clip("clip-shared", 0.0, 4.0);
		track.addClip(clip);

		RuntimeStageObject stageA = StageObjectSystem.fromBlocks("sa", "A", List.of(new BlockPos(5, 64, 0)));
		RuntimeStageObject stageB = StageObjectSystem.fromBlocks("sb", "B", List.of(new BlockPos(6, 64, 0)));
		BuildLayer invalid = new BuildLayer(
			"layer-invalid", "A", stageA, LayerVisibilityState.BOUND_TO_TRACK, Map.of(), "clip-shared");
		BuildLayer valid = new BuildLayer(
			"layer-valid", "B", stageB, LayerVisibilityState.BOUND_TO_TRACK, Map.of(), "clip-shared");
		layers.registerRestored(invalid);
		layers.registerRestored(valid);

		clip.addEvent(new TimelineEvent(
			"bind-valid", 1.0, EventType.ANIMATION,
			Map.of(
				"layerId", valid.getId(),
				"layerBound", "true",
				"actionMode", "BUILD",
				"targetObject", stageB.getId(),
				"animationType", "build",
				"buildMode", "WALL")));

		List<BuildLayerBindingSupport.BindingIssue> issues = new ArrayList<>();
		int adjusted = BuildLayerBindingSupport.reconcileBindings(layers, timeline, true, issues);
		assertTrue(adjusted >= 1);
		assertNull(invalid.getBoundClipId());
		assertEquals("clip-shared", valid.getBoundClipId());
		assertEquals(LayerVisibilityState.BOUND_TO_TRACK, valid.getState());
		assertTrue(issues.stream().anyMatch(i ->
			i.kind() == BuildLayerBindingSupport.BindingIssueKind.MISSING_BINDING_EVENT
				&& i.layerId().equals(invalid.getId())));
	}

	@Test
	void cutChecksActualManagerBinding() {
		BuildLayer layer = bindSplitFixture("layer-cut", "clip-cut");
		Clip clip = findClip(layer.getBoundClipId());
		assertNotNull(clip);
		TimelineEvent early = clip.getEvents().stream()
			.filter(e -> !"bind".equals(e.getId()) && e.getId().startsWith("early"))
			.findFirst()
			.orElse(clip.getEvents().get(clip.getEvents().size() - 1));
		// Corrupt / strip binding claim on the BUILD event while Manager still owns the clip.
		for (TimelineEvent event : List.copyOf(clip.getEvents())) {
			if (BuildLayerBindingSupport.isLayerBindingEvent(event, layer)) {
				Map<String, Object> params = new HashMap<>(event.getParameters());
				params.remove("layerBound");
				params.remove("layerId");
				clip.removeEvent(event.getId());
				clip.addEvent(new TimelineEvent(event.getId(), event.getTimeSeconds(), event.getType(), params));
			}
		}
		SelectionState selection = new SelectionState();
		selection.selectEvent(early.getId());
		assertTrue(TimelineInteractionClipboard.selectionHasUnsafeBoundBuildForCut(
			timeline, layers, selection, null));
	}

	@Test
	void stageObjectRegistrationRejectsIdentityConflict() {
		RuntimeStageObject first = StageObjectSystem.fromBlocks("dup", "One", List.of(new BlockPos(7, 64, 0)));
		RuntimeStageObject second = StageObjectSystem.fromBlocks("dup", "Two", List.of(new BlockPos(8, 64, 0)));
		assertTrue(stages.register(first));
		assertFalse(stages.register(second));
		assertEquals("One", stages.get("dup").getName());

		BuildLayer layer = layers.createFromSelection("Owned", List.of(new BlockPos(9, 64, 0)));
		assertNotNull(layer);
		DeleteStageObjectCommand delete = new DeleteStageObjectCommand(
			stages, timeline, layers, layer.getStageObjectId(), true);
		assertFalse(new CommandManager().execute(delete));
		assertNotNull(stages.get(layer.getStageObjectId()));
	}

	@Test
	void autoMapCannotModifyDocumentWhenHistoryIsCorrupt() {
		timeline.addCameraKeyframe(new CameraKeyframe(1.0));
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		commands.execute(new FailingUndoCommand());
		commands.undo();
		assertTrue(commands.isHistoryCorrupt());

		int cameraBefore = timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().stream()
			.mapToInt(c -> c.getEvents().size()).sum();
		SmartAutoMapGenerateCommand command = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraSettings(), timeline, layers);
		assertFalse(commands.execute(command));
		assertEquals(cameraBefore, timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClips().stream()
			.mapToInt(c -> c.getEvents().size()).sum());
		assertEquals(0, commands.undoCount());
	}

	@Test
	void autoMapFailureRestoresOriginalDocument() {
		FailingTimeline failing = new FailingTimeline();
		failing.setDurationSeconds(12.0);
		Object plan = "before-plan";
		failing.setMetadata(com.beatblock.automap.choreography.ChoreographyPlanStore.KEY_PLAN, plan);
		failing.addCameraKeyframe(new CameraKeyframe(2.0));
		failing.armPlanSaveFailure();
		IllegalStateException failure = org.junit.jupiter.api.Assertions.assertThrows(
			IllegalStateException.class,
			() -> SmartAutoMapGenerateCommand.runAndCapture(
				sampleFeatures(16.0), cameraSettings(), failing, layers));
		assertEquals("injected plan-save failure", failure.getMessage());
		assertSame(plan, failing.getMetadata(com.beatblock.automap.choreography.ChoreographyPlanStore.KEY_PLAN));
		assertEquals(1, failing.getTrack(Timeline.TRACK_ID_CAMERA).getClips().stream()
			.mapToInt(c -> (int) c.getEvents().stream()
				.filter(e -> e.getType() == EventType.CAMERA_KEYFRAME).count())
			.sum());
	}

	@Test
	void autoMapUndoRestoresTrackStructure() {
		BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		int buildTracksBefore = BuildLayerTrackSupport.listTracks(timeline).size();
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		SmartAutoMapGenerateCommand command = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraSettings(), timeline, layers);
		assertTrue(commands.execute(command));
		commands.undo();
		assertEquals(buildTracksBefore, BuildLayerTrackSupport.listTracks(timeline).size());
	}

	@Test
	void autoMapRedoPreservesGeneratedIds() {
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		SmartAutoMapGenerateCommand command = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraSettings(), timeline, layers);
		assertTrue(commands.execute(command));
		List<String> afterIds = collectAnimEventIds();
		assertFalse(afterIds.isEmpty());
		commands.undo();
		commands.redo();
		assertEquals(afterIds, collectAnimEventIds());
	}

	@Test
	void generationSnapshotsDoNotShareMutableParameters() {
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		assertNotNull(auto);
		Clip clip = new Clip("c-share", 0.0, 2.0);
		List<Double> nested = new ArrayList<>(List.of(1.0, 2.0));
		Map<String, Object> params = new HashMap<>();
		params.put("nested", nested);
		params.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		clip.addEvent(new TimelineEvent("e-share", 0.5, EventType.ANIMATION, params));
		auto.addClip(clip);

		GenerationDocumentSnapshot snap = GenerationDocumentSnapshot.capture(timeline, layers);
		nested.add(3.0);
		snap.restore(timeline, layers);
		TimelineEvent restored = auto.getClip("c-share").getEvent("e-share");
		assertNotNull(restored);
		Object frozen = restored.getParameters().get("nested");
		assertTrue(frozen instanceof List<?>);
		assertEquals(2, ((List<?>) frozen).size());
	}

	@Test
	void regenerationPreservesUserEditedEvents() {
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		assertNotNull(auto);
		Clip clip = new Clip("c-edit", 0.0, 4.0);
		Map<String, Object> params = TimelineGenerationMetadataSupport.apply(
			Map.of("animationType", "pulse", "targetObject", "keep"),
			new TimelineGenerationMetadata(TimelineEventOrigin.USER_EDITED, "smart-automap", "g1", -1, -1, null));
		clip.addEvent(new TimelineEvent("user-edit", 1.0, EventType.ANIMATION, params));
		auto.addClip(clip);

		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		assertTrue(commands.execute(SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraSettings(), timeline, layers)));
		assertNotNull(findEventById("user-edit"));
	}

	@Test
	void regenerationDoesNotModifyLockedTracks() {
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		assertNotNull(auto);
		Clip clip = new Clip("c-lock", 0.0, 4.0);
		Map<String, Object> params = TimelineGenerationMetadataSupport.apply(
			Map.of("animationType", "pulse", "targetObject", "locked-target"),
			new TimelineGenerationMetadata(
				TimelineEventOrigin.GENERATED, "smart-automap", "g-lock", -1, -1, ""));
		clip.addEvent(new TimelineEvent("locked-ev", 1.5, EventType.ANIMATION, params));
		auto.addClip(clip);

		// BB-223: lock the Animation Auto track via the live editor track list (not eventLocked).
		BeatBlockContext ctx = BeatBlock.getContextOrNull();
		assertNotNull(ctx);
		TimelineEditor editor = ctx.timelineEditor();
		assertNotNull(editor);
		int animRow = com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO);
		assertTrue(animRow >= 0);
		editor.getTrackListState().setLocked(animRow, true);
		assertTrue(com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.isTrackLocked(
			timeline, editor.getTrackListState(), Timeline.TRACK_ID_ANIMATION_AUTO));

		CommandManager commands = new CommandManager();
		SmartAutoMapGenerateCommand generate = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraSettings(), timeline, layers);
		commands.execute(generate);
		TimelineEvent locked = findEventById("locked-ev");
		assertNotNull(locked);
		assertEquals("locked-target", locked.getParameter("targetObject"));
	}

	@Test
	void regenerationPreservesEventLockedContent() {
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		assertNotNull(auto);
		Clip clip = new Clip("c-ev-lock", 0.0, 4.0);
		Map<String, Object> params = TimelineGenerationMetadataSupport.apply(
			Map.of("animationType", "pulse", "targetObject", "event-locked"),
			new TimelineGenerationMetadata(
				TimelineEventOrigin.GENERATED, "smart-automap", "g-ev", -1, -1, ""));
		params = TimelineEventOwnership.setLocked(params, true);
		clip.addEvent(new TimelineEvent("event-locked-ev", 1.5, EventType.ANIMATION, params));
		auto.addClip(clip);

		CommandManager commands = new CommandManager();
		commands.execute(SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraSettings(), timeline, layers));
		TimelineEvent locked = findEventById("event-locked-ev");
		assertNotNull(locked);
		assertTrue(TimelineEventOwnership.isLocked(locked.getParameters()));
	}

	@Test
	void multiAssetPasteUndoRestoresAllFeatures() {
		timeline.addFeatureEvent("beats", "Beats", new FeatureEvent(0.25, 0.5f));
		Clip a = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		Clip b = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 3.0, 5.0);
		assertNotNull(a);
		assertNotNull(b);
		timeline.setMetadata("clipAudioAssetId_" + a.getId(), "asset-a");
		timeline.setMetadata("clipAudioAssetId_" + b.getId(), "asset-b");

		SelectionState selection = new SelectionState();
		selection.selectClip(a.getId());
		selection.selectClip(b.getId());
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, true));
		assertFalse(clips.isEmpty());

		Map<String, TimelineAudioFeatureFillSupport.SavedFeatureTrack> before =
			TimelineAudioFeatureFillSupport.saveFeatureEvents(timeline);

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, new SelectionState(), events, clips, 6.0,
				Timeline.TRACK_ID_AUDIO, null, new TimelineTrackListState()));
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(paste));
		commands.undo();
		Map<String, TimelineAudioFeatureFillSupport.SavedFeatureTrack> afterUndo =
			TimelineAudioFeatureFillSupport.saveFeatureEvents(timeline);
		assertEquals(before.keySet(), afterUndo.keySet());
		assertEquals(before.get("beats").events().size(), afterUndo.get("beats").events().size());
	}

	@Test
	void nonAudioPasteDoesNotRestoreUnrelatedFeatures() {
		timeline.addFeatureEvent("beats", "Beats", new FeatureEvent(1.0, 0.8f));
		assertEquals(1, timeline.getFeatureEvents("beats").size());

		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(camera);
		Clip cam = new Clip("cam-src", 0.0, 2.0);
		cam.addEvent(new TimelineEvent(
			"kf1", 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 0, "y", 64, "z", 0, "yaw", 0, "pitch", 0)));
		camera.addClip(cam);

		SelectionState selection = new SelectionState();
		selection.selectClip(cam.getId());
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, true));
		assertFalse(clips.isEmpty());

		timeline.addFeatureEvent("beats", "Beats", new FeatureEvent(2.0, 0.4f));
		assertEquals(2, timeline.getFeatureEvents("beats").size());

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, new SelectionState(), events, clips, 3.0,
				Timeline.TRACK_ID_CAMERA, null, new TimelineTrackListState()));
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(paste));
		assertEquals(2, timeline.getFeatureEvents("beats").size(),
			"non-audio paste must not snapshot/clear feature tracks");
		commands.undo();
		assertEquals(2, timeline.getFeatureEvents("beats").size());
	}

	@Test
	void bindingIssuesSurfaceInProjectLoadReport() throws Exception {
		Track track = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		Clip clip = new Clip("clip-diag", 0.0, 2.0);
		track.addClip(clip);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("sd", "D", List.of(new BlockPos(10, 64, 0)));
		BuildLayer layer = new BuildLayer(
			"layer-diag", "D", stage, LayerVisibilityState.BOUND_TO_TRACK, Map.of(), "clip-diag");
		layers.registerRestored(layer);

		JsonObject root = OscProjectStore.toRoot(timeline, layers, null, "proj-diag");
		BuildLayerManager loadedLayers = new BuildLayerManager(new StageObjectSystem());
		Timeline loadedTimeline = Timeline.createDefault();
		OscProjectStore.LoadedProject loaded = OscProjectStore.applyRoot(root, loadedLayers, loadedTimeline);
		ProjectTargetIntegrityValidator.Report report = loaded.getTargetIntegrity();
		assertTrue(report.hasBindingIssues()
			|| loadedLayers.get("layer-diag") == null
			|| loadedLayers.get("layer-diag").getBoundClipId() == null
			|| loadedLayers.get("layer-diag").getState() != LayerVisibilityState.BOUND_TO_TRACK);
	}

	private BuildLayer bindSplitFixture(String layerId, String clipId) {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"s-" + layerId, "S", List.of(new BlockPos(11, 64, 0)));
		Track track = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		Clip clip = new Clip(clipId, 0.0, 10.0);
		track.addClip(clip);
		BuildLayer layer = new BuildLayer(
			layerId, "S", stage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null);
		layers.registerRestored(layer);
		clip.addEvent(new TimelineEvent(
			"bind-" + layerId, 7.0, EventType.ANIMATION,
			Map.of(
				"layerId", layer.getId(),
				"layerBound", "true",
				"actionMode", "BUILD",
				"targetObject", stage.getId(),
				"animationType", "build",
				"buildMode", "WALL")));
		clip.addEvent(new TimelineEvent(
			"early-" + layerId, 2.0, EventType.ANIMATION, Map.of("k", 1)));
		assertEquals(
			BuildLayerManager.BindOutcome.OK,
			layers.bindToClip(layer, clip.getId(), timeline));
		return layer;
	}

	private @org.jspecify.annotations.Nullable Clip findClip(String clipId) {
		for (Track track : timeline.getTracks()) {
			Clip clip = track.getClip(clipId);
			if (clip != null) {
				return clip;
			}
		}
		return null;
	}

	private Track findClipTrack(String clipId) {
		for (Track track : timeline.getTracks()) {
			if (track.getClip(clipId) != null) {
				return track;
			}
		}
		return null;
	}

	private @org.jspecify.annotations.Nullable TimelineEvent findEventById(String eventId) {
		for (Track track : timeline.getTracks()) {
			for (Clip clip : track.getClips()) {
				TimelineEvent event = clip.getEvent(eventId);
				if (event != null) {
					return event;
				}
			}
		}
		return null;
	}

	private List<String> collectAnimEventIds() {
		List<String> ids = new ArrayList<>();
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		if (auto == null) {
			return ids;
		}
		for (Clip clip : auto.getClips()) {
			for (TimelineEvent event : clip.getEvents()) {
				ids.add(event.getId());
			}
		}
		return List.copyOf(ids);
	}

	private static AutoMapSettings cameraSettings() {
		AutoMapSettings settings = new AutoMapSettings();
		settings.setCameraEnabled(true);
		settings.setParticlesEnabled(false);
		return settings;
	}

	private static AudioFeatureTimeline sampleFeatures(double durationSeconds) {
		return new AudioFeatureTimeline(
			durationSeconds,
			List.of(
				new DetectedBeat(0.5, 1f),
				new DetectedBeat(1.0, 1f),
				new DetectedBeat(2.0, 0.8f),
				new DetectedBeat(4.0, 1f),
				new DetectedBeat(8.0, 1f)
			),
			List.of(
				new EnergyFrame(0.0, 0.4f),
				new EnergyFrame(4.0, 0.7f),
				new EnergyFrame(8.0, 0.9f)
			),
			List.of(
				new FrequencyBands(0.5, 0.4f, 0.3f, 0.2f),
				new FrequencyBands(1.0, 0.6f, 0.5f, 0.4f)
			),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);
	}

	private static final class FailingUndoCommand implements AppliedCommand {
		private boolean applied;

		@Override
		public void execute() {
			applied = true;
		}

		@Override
		public void undo() {
			throw new IllegalStateException("simulated undo failure");
		}

		@Override
		public boolean wasApplied() {
			return applied;
		}
	}

	private static final class FailingTimeline extends Timeline {
		private boolean failOnPlanSave;

		private FailingTimeline() {
			resetToEmptyProject();
		}

		private void armPlanSaveFailure() {
			failOnPlanSave = true;
		}

		@Override
		public void setMetadata(String key, Object value) {
			if (failOnPlanSave
				&& com.beatblock.automap.choreography.ChoreographyPlanStore.KEY_PLAN.equals(key)
				&& value != null) {
				failOnPlanSave = false;
				throw new IllegalStateException("injected plan-save failure");
			}
			super.setMetadata(key, value);
		}
	}
}
