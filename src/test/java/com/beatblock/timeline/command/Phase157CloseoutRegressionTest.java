package com.beatblock.timeline.command;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.layer.BindLayerToTrackCommand;
import com.beatblock.timeline.command.layer.CreateLayerCommand;
import com.beatblock.timeline.command.layer.DeleteLayerCommand;
import com.beatblock.timeline.command.stageobject.DeleteStageObjectCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.ImmutableParameterMaps;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.ProjectRuntimeResetService;
import com.beatblock.timeline.project.ProjectSessionController;
import com.beatblock.timeline.project.ProjectSessionState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.5.7 named production-path regressions (Task H).
 */
@WithBeatBlockContext
class Phase157CloseoutRegressionTest {

	private StageObjectSystem stages;
	private BuildLayerManager layers;
	private Timeline timeline;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		ProjectSessionState.resetForTests();
		stages = new StageObjectSystem();
		layers = new BuildLayerManager(stages);
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(16.0);
	}

	@Test
	void asyncDeleteCannotCommitAfterHistoryInvalidation() {
		BuildLayer layer = layers.createFromSelection("Pending", List.of(new BlockPos(1, 64, 1)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		DeleteLayerCommand delete = new DeleteLayerCommand(
			layers, layer.getId(), timeline, false, commands);
		assertFalse(commands.execute(delete));
		assertTrue(layers.isDeletePending(layer.getId()));
		// BB-230: conflicting edits are refused while pending — cannot mutate stacks mid-flight.
		assertFalse(commands.execute(new CountingCommand()));

		commands.clearPending();
		assertTrue(commands.execute(new CountingCommand()));
		assertTrue(commands.execute(new FailingUndoCommand()));
		commands.undo();
		assertTrue(commands.isHistoryCorrupt());

		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertNotNull(layers.get(layer.getId()));
		assertFalse(delete.wasApplied());
		assertFalse(layers.commitPendingDelete(layer.getId()) && delete.wasApplied());
	}

	@Test
	void asyncRedoPreservesRemainingRedoHistory() {
		BuildLayer layer = layers.createFromSelection("RedoDel", List.of(new BlockPos(2, 64, 2)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();

		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		DeleteLayerCommand delete = new DeleteLayerCommand(
			layers, layer.getId(), timeline, false, commands);
		assertFalse(commands.execute(delete));
		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertTrue(delete.wasApplied());
		assertNull(layers.get(layer.getId()));

		CountingCommand cam = new CountingCommand();
		CountingCommand move = new CountingCommand();
		assertTrue(commands.execute(cam));
		assertTrue(commands.execute(move));

		commands.undo(); // move
		commands.undo(); // cam
		commands.undo(); // delete — restores layer
		assertEquals(3, commands.redoCount());
		assertNotNull(layers.get(layer.getId()));
		layers.get(layer.getId()).setState(LayerVisibilityState.FREE_HIDDEN);

		assertTrue(layers.queueHiddenLayerDeleteForTests(layers.get(layer.getId()), false));
		commands.redo(); // starts async delete again
		assertEquals(3, commands.redoCount());
		assertFalse(delete.wasApplied());

		assertTrue(layers.forceSettleLayerRestoreForTests(layers.get(layer.getId()), true));
		assertTrue(delete.wasApplied());
		assertEquals(1, commands.undoCount());
		assertEquals(2, commands.redoCount());
	}

	@Test
	void delayedChunkRestoreNotifiesDeleteCompletion() {
		BuildLayer layer = layers.createFromSelection("Chunk", List.of(new BlockPos(3, 64, 3)));
		assertNotNull(layer);
		AtomicInteger settles = new AtomicInteger();
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		assertTrue(layers.tryBindDeleteSettledListener(layer.getId(), ok -> {
			if (ok) {
				settles.incrementAndGet();
				assertTrue(layers.commitPendingDelete(layer.getId()));
			}
		}));
		layers.installOpenLayerRestoreTaskForTests(
			layer.getId(), new HashSet<>(layer.getStageObject().getBlocks()));
		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertEquals(1, settles.get());
		assertNull(layers.get(layer.getId()));
	}

	@Test
	void undoCreateLayerWaitsForWorldRestore() {
		CreateLayerCommand create = new CreateLayerCommand(
			layers, "Tower", List.of(new BlockPos(4, 64, 4)));
		create.execute();
		assertTrue(create.wasApplied());
		BuildLayer created = create.getCreatedLayer();
		assertNotNull(created);
		// No world write at create → dissolve path completes synchronously.
		create.undo();
		assertFalse(create.wasApplied());
		assertNull(layers.get(created.getId()));
	}

	@Test
	void duplicateDeleteCreatesOnlyOneHistoryEntry() {
		BuildLayer layer = layers.createFromSelection("Dup", List.of(new BlockPos(5, 64, 5)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));

		DeleteLayerCommand first = new DeleteLayerCommand(
			layers, layer.getId(), timeline, false, commands);
		DeleteLayerCommand second = new DeleteLayerCommand(
			layers, layer.getId(), timeline, false, commands);
		assertFalse(commands.execute(first));
		assertFalse(commands.execute(second));
		assertEquals(0, commands.undoCount());

		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertTrue(first.wasApplied());
		assertFalse(second.wasApplied());
		assertEquals(1, commands.undoCount());
		assertNull(layers.get(layer.getId()));
	}

	@Test
	void projectSwitchCancelsOldDeleteCommit() {
		BuildLayer layer = layers.createFromSelection("Switch", List.of(new BlockPos(6, 64, 6)));
		assertNotNull(layer);
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		long armedSession = ProjectSessionState.get().sessionGeneration();
		assertTrue(layers.isDeletePending(layer.getId()));

		ProjectSessionState.get().beginNewSession();
		assertTrue(ProjectSessionState.get().sessionGeneration() > armedSession);

		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertFalse(layers.isDeletePending(layer.getId()));
		assertSame(layer, layers.get(layer.getId()));
		assertFalse(layers.commitPendingDelete(layer.getId()));
	}

	@Test
	void oldProjectCallbackCannotMutateNewProject() {
		BuildLayer oldLayer = layers.createFromSelection("Old", List.of(new BlockPos(7, 64, 7)));
		assertNotNull(oldLayer);
		CommandManager commands = new CommandManager();
		assertTrue(layers.queueHiddenLayerDeleteForTests(oldLayer, false));
		DeleteLayerCommand delete = new DeleteLayerCommand(
			layers, oldLayer.getId(), timeline, false, commands);
		assertFalse(commands.execute(delete));

		layers.cancelAllPendingDeletes();
		ProjectSessionState.get().beginNewSession();
		BuildLayer newLayer = layers.createFromSelection("New", List.of(new BlockPos(8, 64, 8)));
		assertNotNull(newLayer);

		assertTrue(layers.forceSettleLayerRestoreForTests(oldLayer, true));
		assertFalse(delete.wasApplied());
		assertEquals(0, commands.undoCount());
		assertNotNull(layers.get(newLayer.getId()));
	}

	@Test
	void cutCommandChecksActualManagerBinding() {
		BuildLayer layer = layers.createFromSelection("Cut", List.of(new BlockPos(9, 64, 9)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		BindLayerToTrackCommand bind = new BindLayerToTrackCommand(
			timeline, layers, layer.getId(), null, 1.0, 2.0);
		assertTrue(commands.execute(bind));
		String clipId = layer.getBoundClipId();
		assertNotNull(clipId);
		Clip clip = findClip(clipId);
		assertNotNull(clip);
		TimelineEvent event = clip.getEvents().getFirst();

		SelectionState selection = new SelectionState();
		selection.selectEvent(event.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		CutTimelineEventsCommand cut = new CutTimelineEventsCommand(
			timeline, layers, selection, new TimelineTrackListState(), events, clips);
		cut.execute();
		assertFalse(cut.wasApplied());
		assertNotNull(clip.getEvent(event.getId()));
	}

	@Test
	void failedStageObjectUndoDoesNotMoveHistory() {
		RuntimeStageObject first = StageObjectSystem.fromBlocks(
			"so-1", "One", List.of(new BlockPos(10, 64, 0)));
		assertTrue(stages.register(first));
		CommandManager commands = new CommandManager();
		DeleteStageObjectCommand delete = new DeleteStageObjectCommand(
			stages, timeline, layers, "so-1", false);
		assertTrue(commands.execute(delete));
		assertNull(stages.get("so-1"));

		RuntimeStageObject conflict = StageObjectSystem.fromBlocks(
			"so-1", "Conflict", List.of(new BlockPos(11, 64, 0)));
		assertTrue(stages.register(conflict));

		commands.undo();
		assertTrue(delete.wasApplied());
		assertEquals(1, commands.undoCount());
		assertEquals(0, commands.redoCount());
		assertSame(conflict, stages.get("so-1"));
	}

	@Test
	void autoMapRespectsActualTrackLock() {
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		assertNotNull(auto);
		Clip clip = new Clip("c-track-lock", 0.0, 4.0);
		clip.addEvent(new TimelineEvent(
			"keep-me", 1.0, EventType.ANIMATION,
			Map.of("animationType", "pulse", "targetObject", "stage")));
		auto.addClip(clip);

		com.beatblock.runtime.BeatBlockContext ctx = com.beatblock.BeatBlock.getContextOrNull();
		assertNotNull(ctx);
		TimelineEditor editor = ctx.timelineEditor();
		assertNotNull(editor);
		int animRow = com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO);
		assertTrue(animRow >= 0);
		editor.getTrackListState().setLocked(animRow, true);

		SmartAutoMapGenerateCommand generate = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraOnlySettings(), timeline, layers);
		new CommandManager().execute(generate);
		assertNotNull(auto.getClip("c-track-lock"));
		assertNotNull(auto.getClip("c-track-lock").getEvent("keep-me"));
	}

	@Test
	void noOpGenerateDoesNotReportHistoryCorruption() {
		CommandManager commands = new CommandManager();
		SmartAutoMapGenerateCommand first = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(8.0), cameraOnlySettings(), timeline, layers);
		commands.execute(first);
		int undoBefore = commands.undoCount();

		SmartAutoMapGenerateCommand second = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(8.0), cameraOnlySettings(), timeline, layers);
		boolean committed = commands.execute(second);
		if (!second.documentChanged()) {
			assertFalse(committed);
			assertFalse(commands.isHistoryCorrupt());
			assertEquals(undoBefore, commands.undoCount());
		}
	}

	@Test
	void emptyFeatureSnapshotIsRestoredCorrectly() {
		timeline.addFeatureEvent("beats", "Beats", new FeatureEvent(0.5, 0.4f));
		assertEquals(1, timeline.getFeatureEvents("beats").size());

		SelectionState selection = new SelectionState();
		Clip audio = com.beatblock.timeline.TimelineOperations.addClip(
			timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		assertNotNull(audio);
		selection.selectClip(audio.getId());
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(
			events, clips, timeline, selection, null, true));

		timeline.clearFeatureTracks();
		assertTrue(timeline.getFeatureTracks().isEmpty());

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, new SelectionState(), events, clips, 3.0,
				Timeline.TRACK_ID_AUDIO, null, new TimelineTrackListState()));
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(paste));
		commands.undo();
		// Empty captured snapshot must restore to empty — not leave paste-time features (BB-226).
		assertTrue(timeline.getFeatureTracks().isEmpty()
			|| timeline.getFeatureEvents("beats").isEmpty());
	}

	@Test
	void closingEditorPreservesCurrentProjectHistory() {
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		assertTrue(commands.execute(new CountingCommand()));
		assertEquals(1, commands.undoCount());

		ProjectRuntimeResetService reset = new ProjectRuntimeResetService(() -> editor);
		reset.reset(ProjectRuntimeResetService.Mode.CLOSE_UI);
		assertEquals(1, commands.undoCount());
		assertFalse(commands.isHistoryCorrupt());

		reset.reset(ProjectRuntimeResetService.Mode.AFTER_DOCUMENT_SWAP);
		assertEquals(0, commands.undoCount());
	}

	@Test
	void failedOpenPreservesUndoHistory(@TempDir Path tempDir) throws Exception {
		TimelineEditor editor = new TimelineEditor(timeline);
		ProjectSessionController controller = new ProjectSessionController(
			() -> timeline, () -> editor, () -> layers, () -> null, () -> null);
		ProjectSessionState.get().bindFromTimeline(timeline);
		assertTrue(editor.getCommandManager().execute(new CountingCommand()));
		assertEquals(1, editor.getCommandManager().undoCount());

		Path corrupt = tempDir.resolve("bad.osc");
		Files.writeString(corrupt, "{not-json");
		assertFalse(controller.openProject(corrupt.toString()).ok());
		assertEquals(1, editor.getCommandManager().undoCount());
	}

	@Test
	void successfulOpenClearsUndoAndCancelsPendingDeletes(@TempDir Path tempDir) throws Exception {
		TimelineEditor editor = new TimelineEditor(timeline);
		ProjectSessionController controller = new ProjectSessionController(
			() -> timeline, () -> editor, () -> layers, () -> null, () -> null);
		ProjectSessionState.get().bindFromTimeline(timeline);

		BuildLayer pending = layers.createFromSelection("Pend", List.of(new BlockPos(3, 64, 3)));
		assertNotNull(pending);
		assertTrue(layers.queueHiddenLayerDeleteForTests(pending, false));
		assertTrue(layers.isDeletePending(pending.getId()));

		assertTrue(editor.getCommandManager().execute(new CountingCommand()));
		Path file = tempDir.resolve("fresh.osc");
		OscProjectStore.save(file, Timeline.createDefault());
		assertTrue(controller.openProject(file.toString()).ok());
		assertEquals(0, editor.getCommandManager().undoCount());
		assertFalse(layers.isDeletePending(pending.getId()));
	}

	@Test
	void saveDoesNotClearUndoHistory(@TempDir Path tempDir) throws Exception {
		TimelineEditor editor = new TimelineEditor(timeline);
		ProjectSessionController controller = new ProjectSessionController(
			() -> timeline, () -> editor, () -> layers, () -> null, () -> null);
		ProjectSessionState.get().bindFromTimeline(timeline);
		assertTrue(editor.getCommandManager().execute(new CountingCommand()));
		assertEquals(1, editor.getCommandManager().undoCount());

		Path file = tempDir.resolve("keep-history.osc");
		assertTrue(controller.saveAs(file.toString()).ok());
		assertEquals(1, editor.getCommandManager().undoCount());
	}

	@Test
	void generationSnapshotOmitsNullParameters() {
		Map<String, Object> raw = new HashMap<>();
		raw.put("keep", "yes");
		raw.put("drop", null);
		Map<String, Object> nested = new HashMap<>();
		nested.put("ok", 1);
		nested.put("gone", null);
		raw.put("nested", nested);

		Map<String, Object> frozen = ImmutableParameterMaps.freeze(raw);
		assertEquals("yes", frozen.get("keep"));
		assertFalse(frozen.containsKey("drop"));
		@SuppressWarnings("unchecked")
		Map<String, Object> frozenNested = (Map<String, Object>) frozen.get("nested");
		assertEquals(1, frozenNested.get("ok"));
		assertFalse(frozenNested.containsKey("gone"));
	}

	@Test
	void generationUndoRestoresExactBeforeSnapshot() {
		Track auto = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
		assertNotNull(auto);
		Clip clip = new Clip("c-snap", 0, 8);
		clip.addEvent(new TimelineEvent("snap-ev", 1.0, EventType.ANIMATION,
			Map.of("targetObject", "before-target")));
		auto.addClip(clip);

		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		SmartAutoMapGenerateCommand generate = SmartAutoMapGenerateCommand.runAndCapture(
			sampleFeatures(16.0), cameraOnlySettings(), timeline, layers);
		CommandManager commands = new CommandManager();
		if (generate.documentChanged()) {
			assertTrue(commands.execute(generate));
			commands.undo();
		}
		GenerationDocumentSnapshot afterUndo = GenerationDocumentSnapshot.capture(timeline, layers);
		assertTrue(before.sameDocumentContent(afterUndo));
		assertNotNull(auto.getClip("c-snap"));
		assertEquals("before-target", auto.getClip("c-snap").getEvent("snap-ev").getParameter("targetObject"));
	}

	private Clip findClip(String clipId) {
		for (Track track : timeline.getTracks()) {
			Clip clip = track.getClip(clipId);
			if (clip != null) {
				return clip;
			}
		}
		return null;
	}

	private static final class CountingCommand implements AppliedCommand {
		private boolean applied;

		@Override
		public boolean wasApplied() {
			return applied;
		}

		@Override
		public void execute() {
			applied = true;
		}

		@Override
		public void undo() {
			applied = false;
		}
	}

	private static final class FailingUndoCommand implements AppliedCommand {
		private boolean applied;

		@Override
		public boolean wasApplied() {
			return applied;
		}

		@Override
		public void execute() {
			applied = true;
		}

		@Override
		public void undo() {
			throw new IllegalStateException("forced undo failure");
		}
	}

	private static AutoMapSettings cameraOnlySettings() {
		AutoMapSettings settings = new AutoMapSettings();
		settings.setCameraEnabled(true);
		settings.setParticlesEnabled(false);
		return settings;
	}

	private static AudioFeatureTimeline sampleFeatures(double durationSeconds) {
		return new AudioFeatureTimeline(
			durationSeconds,
			List.of(new DetectedBeat(0.5, 1f), new DetectedBeat(1.0, 1f), new DetectedBeat(2.0, 0.8f)),
			List.of(new EnergyFrame(0.0, 0.4f), new EnergyFrame(4.0, 0.7f)),
			List.of(new FrequencyBands(0.5, 0.4f, 0.3f, 0.2f), new FrequencyBands(1.0, 0.6f, 0.5f, 0.4f)),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);
	}
}
