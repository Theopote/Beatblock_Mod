package com.beatblock.timeline.command;

import com.beatblock.automap.choreography.BuildSequenceCompiler;
import com.beatblock.automap.choreography.BuildSequencePlan;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.client.MutationOutcome;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.client.export.VideoExportSyncFixtures;
import com.beatblock.engine.BuildSequenceMode;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.layer.AttachBuildRevealCommand;
import com.beatblock.timeline.command.layer.BindLayerToTrackCommand;
import com.beatblock.timeline.command.layer.CreateLayerCommand;
import com.beatblock.timeline.command.layer.DeleteLayerCommand;
import com.beatblock.timeline.command.layer.MergeLayersCommand;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.generation.PacingMode;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.ProjectSessionController;
import com.beatblock.timeline.project.ProjectSessionState;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.5 final closeout + Phase 1.6.1 named production-path regressions (Task G).
 */
@WithBeatBlockContext
class Phase158CloseoutRegressionTest {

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
	void pendingUndoBlocksConflictingHistoryMutation() {
		BuildLayer layer = layers.createFromSelection("PendUndo", List.of(new BlockPos(1, 64, 1)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		CreateLayerCommand create = new CreateLayerCommand(
			layers, "Synced", List.of(new BlockPos(1, 65, 1)), commands);
		assertTrue(commands.execute(create));
		BuildLayer created = create.getCreatedLayer();
		assertNotNull(created);
		created.setState(LayerVisibilityState.FREE_HIDDEN);
		assertTrue(layers.queueHiddenLayerDeleteForTests(created, false));

		commands.undo();
		assertTrue(commands.hasPendingDocumentTransaction());
		assertEquals(CommandManager.PendingKind.UNDO, commands.pendingKind());
		assertTrue(create.wasApplied());

		assertFalse(commands.execute(new CountingCommand()));
		assertFalse(commands.canUndo());
		assertFalse(commands.canRedo());
		assertEquals(1, commands.undoCount());
	}

	@Test
	void pendingRedoCannotBecomeOrdinaryExecute() {
		CommandManager commands = new CommandManager();
		CountingCommand prior = new CountingCommand();
		assertTrue(commands.execute(prior));
		commands.undo();
		assertEquals(1, commands.redoCount());

		assertTrue(commands.beginPending(prior, CommandManager.PendingKind.REDO));
		assertTrue(commands.hasPendingDocumentTransaction());
		assertEquals(CommandManager.PendingKind.REDO, commands.pendingKind());

		assertFalse(commands.execute(new CountingCommand()));
		assertFalse(commands.canUndo());
		assertFalse(commands.canRedo());
		assertEquals(1, commands.redoCount());
		assertEquals(0, commands.undoCount());
	}

	@Test
	void pendingDeleteCannotCommitBeforeRestoreReady() {
		BuildLayer layer = layers.createFromSelection("NotReady", List.of(new BlockPos(3, 64, 3)));
		assertNotNull(layer);
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		assertTrue(layers.isDeletePending(layer.getId()));
		assertFalse(layers.isPendingDeleteReady(layer.getId()));
		assertFalse(layers.commitPendingDelete(layer.getId()));
		assertSame(layer, layers.get(layer.getId()));

		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertTrue(layers.isPendingDeleteReady(layer.getId()));
		assertTrue(layers.commitPendingDelete(layer.getId()));
		assertNull(layers.get(layer.getId()));
	}

	@Test
	void attachBuildRevealUndoWaitsForRestore() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"so-attach", "Attach", List.of(new BlockPos(4, 64, 4)));
		assertTrue(stages.register(stage));
		CommandManager commands = new CommandManager();
		AttachBuildRevealCommand attach = new AttachBuildRevealCommand(
			layers, stage, "Reveal", commands);
		assertTrue(commands.execute(attach));
		BuildLayer attached = attach.getAttachedLayer();
		assertNotNull(attached);
		attached.setState(LayerVisibilityState.FREE_HIDDEN);
		assertTrue(layers.queueHiddenLayerDeleteForTests(attached, true));

		commands.undo();
		assertTrue(attach.wasApplied());
		assertTrue(commands.hasPendingDocumentTransaction());
		assertEquals(CommandManager.PendingKind.UNDO, commands.pendingKind());
		assertNotNull(layers.get(attached.getId()));

		assertTrue(layers.forceSettleLayerRestoreForTests(attached, true));
		assertFalse(attach.wasApplied());
		assertNull(layers.get(attached.getId()));
		assertNotNull(stages.get("so-attach"));
		assertFalse(commands.hasPendingDocumentTransaction());
	}

	@Test
	void pendingLayerCannotBeMergedOrBound() {
		BuildLayer a = layers.createFromSelection("A", List.of(new BlockPos(5, 64, 5)));
		BuildLayer b = layers.createFromSelection("B", List.of(new BlockPos(6, 64, 6)));
		assertNotNull(a);
		assertNotNull(b);
		assertTrue(layers.queueHiddenLayerDeleteForTests(a, false));

		assertEquals(
			BuildLayerManager.BindOutcome.REJECTED_PENDING_DELETE,
			layers.bindToClip(a, "clip-pending", null));
		assertNull(layers.mergeLayers(List.of(a.getId(), b.getId()), "Merged"));
		MergeLayersCommand merge = new MergeLayersCommand(
			layers, List.of(a.getId(), b.getId()), "Merged");
		merge.execute();
		assertNull(merge.getMergedLayer());
		assertSame(a, layers.get(a.getId()));
		assertSame(b, layers.get(b.getId()));
	}

	@Test
	void successfulOpenAdvancesProjectSessionGeneration(@TempDir Path tempDir) throws Exception {
		TimelineEditor editor = new TimelineEditor(timeline);
		ProjectSessionController controller = new ProjectSessionController(
			() -> timeline, () -> editor, () -> layers, () -> null, () -> null);
		ProjectSessionState.get().bindFromTimeline(timeline);
		long before = ProjectSessionState.get().sessionGeneration();

		Path file = tempDir.resolve("open-session.osc");
		OscProjectStore.save(file, Timeline.createDefault());
		assertTrue(controller.openProject(file.toString()).ok());
		assertTrue(ProjectSessionState.get().sessionGeneration() > before);
	}

	@Test
	void oldRestoreCannotDeleteNewLayerWithSameId() {
		BuildLayer old = layers.createFromSelection("Reuse", List.of(new BlockPos(7, 64, 7)));
		assertNotNull(old);
		String id = old.getId();
		assertTrue(layers.queueHiddenLayerDeleteForTests(old, false));
		assertTrue(layers.forceSettleLayerRestoreForTests(old, true));
		assertTrue(layers.isPendingDeleteReady(id));

		RuntimeStageObject neuStage = StageObjectSystem.fromBlocks(
			id + "_neu_stage", "Neu", List.of(new BlockPos(7, 65, 7)));
		BuildLayer neu = new BuildLayer(
			id, "Neu", neuStage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null);
		assertTrue(layers.replaceLayerInstanceKeepingPendingForTests(neu));
		assertSame(neu, layers.get(id));

		assertFalse(layers.commitPendingDelete(id));
		assertSame(neu, layers.get(id));
		assertFalse(layers.isDeletePending(id));
	}

	@Test
	void disconnectCancelsPendingDocumentCommit() {
		BuildLayer layer = layers.createFromSelection("Disc", List.of(new BlockPos(8, 64, 8)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		DeleteLayerCommand delete = new DeleteLayerCommand(
			layers, layer.getId(), timeline, false, commands);
		assertFalse(commands.execute(delete));
		assertTrue(commands.hasPendingDocumentTransaction());

		// Production disconnect path: release world session + clear pending duty.
		layers.releaseLayerWorldSession();
		commands.clearPending();

		assertFalse(commands.hasPendingDocumentTransaction());
		assertFalse(layers.isDeletePending(layer.getId()));
		assertSame(layer, layers.get(layer.getId()));
		assertTrue(layers.forceSettleLayerRestoreForTests(layer, true));
		assertFalse(delete.wasApplied());
		assertEquals(0, commands.undoCount());
	}

	@Test
	void buildGenerationRespectsActualTrackLock() {
		BuildLayer layer = layers.createFromSelection("LockBuild", List.of(new BlockPos(9, 64, 9)));
		assertNotNull(layer);
		var track = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		assertNotNull(track);

		com.beatblock.runtime.BeatBlockContext ctx = com.beatblock.BeatBlock.getContextOrNull();
		assertNotNull(ctx);
		TimelineEditor editor = ctx.timelineEditor();
		assertNotNull(editor);
		int row = TimelineInteractiveTrackSlots.logicalRowForTrackId(timeline, track.getId());
		assertTrue(row >= 0);
		editor.getTrackListState().setLocked(row, true);

		BuildSequencePlan sequence = new BuildSequencePlan(
			layer.getId(),
			layer.getStageObjectId(),
			0.0,
			4.0,
			BuildSequenceMode.WALL,
			PacingMode.FIXED_INTERVAL,
			false,
			track.getId(),
			0
		);
		int written = BuildSequenceCompiler.compile(
			timeline,
			ChoreographyPlan.empty().withBuildSequences(List.of(sequence)),
			layers);
		assertEquals(0, written);
		assertNull(layer.getBoundClipId());
		assertEquals(LayerVisibilityState.FREE_HIDDEN, layer.getState());
	}

	@Test
	void failedGenerationBindingRestoreDoesNotReportSuccess() {
		BuildLayer layer = layers.createFromSelection("SnapFail", List.of(new BlockPos(10, 64, 10)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new BindLayerToTrackCommand(
			timeline, layers, layer.getId(), null, 1.0, 2.0)));
		assertEquals(LayerVisibilityState.BOUND_TO_TRACK, layer.getState());

		GenerationDocumentSnapshot snap = GenerationDocumentSnapshot.capture(timeline, layers);
		stages.remove(layer.getStageObjectId());
		assertFalse(snap.restore(timeline, layers));
	}

	@Test
	void layerRedoRejectsIdentityConflict() {
		CommandManager commands = new CommandManager();
		CreateLayerCommand create = new CreateLayerCommand(
			layers, "Ident", List.of(new BlockPos(11, 64, 11)), commands);
		assertTrue(commands.execute(create));
		BuildLayer created = create.getCreatedLayer();
		assertNotNull(created);
		String id = created.getId();

		commands.undo();
		assertNull(layers.get(id));
		assertFalse(create.wasApplied());

		RuntimeStageObject conflictStage = StageObjectSystem.fromBlocks(
			"so-conflict", "Conflict", List.of(new BlockPos(11, 65, 11)));
		assertTrue(stages.register(conflictStage));
		BuildLayer conflict = new BuildLayer(
			id, "Conflict", conflictStage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null);
		assertTrue(layers.registerRestored(conflict));

		commands.redo();
		assertFalse(create.wasApplied());
		assertSame(conflict, layers.get(id));
		assertEquals(1, commands.redoCount());
		assertEquals(0, commands.undoCount());
	}

	@Test
	void previewAndPlaybackUseSameCompiledState() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		for (double time : new double[] {0.0, 2.5, 5.0, 10.0}) {
			assertEquals(
				PlaybackStateDigest.playTo(program, time),
				PlaybackStateDigest.reconstructAt(program, time),
				"Expected digest at t=" + time);
		}
	}

	@Test
	void exportFrameMatchesCompiledStateAtSameTime() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		double time = 5.0;
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase158-export.mp4"), 1920, 1080, 60, 0.0, 20.0, true);
		int frameIndex = (int) Math.round(time * 60);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(
			program, settings, frameIndex,
			VideoExportSyncFixtures.cameraAnchor(), 0f, 0f, 44_100);
		assertEquals(PlaybackStateDigest.reconstructAt(program, time), frame.stageState());
	}

	@Test
	void theoreticalBuildProgressDoesNotProveActualWriteSuccess() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase158-theory.mp4"), 1920, 1080, 60, 0.0, 20.0, false);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);

		ExportStageStateApplier.ApplyVerification labelsOnly = ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState().stageStates(),
				0
			);
			assertFalse(labelsOnly.aligned(),
				"Expected BUILD without Applied digests is UNVERIFIED (BB-250)");
			assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, labelsOnly.buildAlignment());
			assertFalse(labelsOnly.buildProgressAppliedVerified(),
				"theory path must not claim Applied BUILD proof (BB-239/250)");

			Map<String, BuildProgressDigest> theoryAgain = BuildProgressDigest.fromProgram(
				program, frame.timelineTimeSeconds());
			assertEquals(frame.stageState().buildProgress(), theoryAgain);

			// Batch failure still fails alignment; receipt alone is not Applied BUILD proof (BB-250).
			MutationReceipt noWorldWrites = MutationReceipt.fromCounts(4, 0, 0, 0, 4);
			assertFalse(noWorldWrites.isStrictSuccess());
			assertEquals(MutationOutcome.FAILED, noWorldWrites.outcome());
			ExportStageStateApplier.ApplyVerification withFailedReceipt =
				ExportStageStateApplier.verifyDigestAlignment(
					program, frame, frame.stageState().stageStates(), 0, null, noWorldWrites);
			assertFalse(withFailedReceipt.aligned());
			assertEquals(ExportStageStateApplier.BuildAlignment.MISMATCH, withFailedReceipt.buildAlignment());
			assertFalse(withFailedReceipt.buildProgressAppliedVerified());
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
}
