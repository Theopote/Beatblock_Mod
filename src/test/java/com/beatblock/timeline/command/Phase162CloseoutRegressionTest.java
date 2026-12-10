package com.beatblock.timeline.command;

import com.beatblock.automap.choreography.BuildSequenceCompiler;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.layer.AttachBuildRevealCommand;
import com.beatblock.timeline.command.layer.BindLayerToTrackCommand;
import com.beatblock.timeline.command.layer.CreateLayerCommand;
import com.beatblock.timeline.command.layer.DeleteLayerCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.project.ProjectSessionState;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.2 closeout regressions — async gate release and reference-transaction fixes.
 */
@WithBeatBlockContext
class Phase162CloseoutRegressionTest {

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
	void failedLayerRestoreReleasesPendingCommand() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"so-fail", "Fail", List.of(new BlockPos(1, 64, 1)));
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

		assertTrue(layers.forceSettleLayerRestoreForTests(attached, false));
		assertTrue(attach.wasApplied());
		assertNotNull(layers.get(attached.getId()));
		assertNotNull(stages.get("so-fail"));
		assertFalse(commands.hasPendingDocumentTransaction());
		assertTrue(commands.canUndo());
	}

	@Test
	void staleCallbackCannotCancelNewPendingCommand() {
		CommandManager commands = new CommandManager();
		CountingCommand first = new CountingCommand();
		CountingCommand second = new CountingCommand();
		assertTrue(commands.beginPending(first, CommandManager.PendingKind.UNDO));
		assertFalse(commands.beginPending(second, CommandManager.PendingKind.COMMIT));
		assertSame(first, commands.pendingCommand());

		assertFalse(commands.cancelPending(second));
		assertTrue(commands.hasPendingDocumentTransaction());
		assertSame(first, commands.pendingCommand());

		assertTrue(commands.cancelPending(first));
		assertFalse(commands.hasPendingDocumentTransaction());
	}

	@Test
	void refusedLayerRegistrationPreservesStageObject() {
		RuntimeStageObject original = StageObjectSystem.fromBlocks(
			"so-conflict", "Original", List.of(new BlockPos(2, 64, 2)));
		assertTrue(stages.register(original));
		RuntimeStageObject impostor = StageObjectSystem.fromBlocks(
			"so-conflict", "Impostor", List.of(new BlockPos(3, 64, 3)));
		BuildLayer layer = new BuildLayer(
			"layer-conflict",
			"Conflict",
			impostor,
			LayerVisibilityState.FREE_HIDDEN,
			Map.of(),
			Map.of(),
			null);
		assertFalse(layers.registerRestored(layer));
		assertSame(original, stages.get("so-conflict"));
		assertNull(layers.get("layer-conflict"));
	}

	@Test
	void attachRedoFailureKeepsOriginalStageObject() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"so-keep", "Keep", List.of(new BlockPos(5, 64, 5)));
		assertTrue(stages.register(stage));
		CommandManager commands = new CommandManager();
		AttachBuildRevealCommand attach = new AttachBuildRevealCommand(
			layers, stage, "Reveal", commands);
		assertTrue(commands.execute(attach));
		BuildLayer attached = attach.getAttachedLayer();
		assertNotNull(attached);
		String layerId = attached.getId();

		attached.setState(LayerVisibilityState.FREE_VISIBLE);
		commands.undo();
		assertFalse(attach.wasApplied());
		assertNull(layers.get(layerId));
		assertNotNull(stages.get("so-keep"));

		// Redo without a world cannot hide — must discard layer wrap only (BB-242).
		commands.redo();
		assertFalse(attach.wasApplied());
		assertNull(layers.get(layerId));
		assertNotNull(stages.get("so-keep"));
	}

	@Test
	void skippedEnergyDoesNotCountAsDispatched() {
		assertFalse(com.beatblock.timeline.playback.StageDispatchOutcome.SKIPPED_ENERGY.countsAsDispatched());
		assertFalse(com.beatblock.timeline.playback.StageDispatchOutcome.SKIPPED.countsAsDispatched());
		assertTrue(com.beatblock.timeline.playback.StageDispatchOutcome.DISPATCHED.countsAsDispatched());
	}

	@Test
	void deleteRestoreFailureReleasesPendingCommit() {
		CommandManager commands = new CommandManager();
		CreateLayerCommand create = new CreateLayerCommand(
			layers, "Temp", List.of(new BlockPos(6, 64, 6)), commands);
		assertTrue(commands.execute(create));
		BuildLayer layer = create.getCreatedLayer();
		assertNotNull(layer);
		layer.setState(LayerVisibilityState.FREE_HIDDEN);

		DeleteLayerCommand delete = new DeleteLayerCommand(
			layers, layer.getId(), timeline, false, commands);
		assertTrue(layers.queueHiddenLayerDeleteForTests(layer, false));
		commands.execute(delete);
		assertFalse(delete.wasApplied());
		assertTrue(commands.hasPendingDocumentTransaction());
		assertEquals(CommandManager.PendingKind.COMMIT, commands.pendingKind());

		assertTrue(layers.forceSettleLayerRestoreForTests(layer, false));
		assertFalse(delete.wasApplied());
		assertNotNull(layers.get(layer.getId()));
		assertFalse(commands.hasPendingDocumentTransaction());
	}

	@Test
	void buildRegenerationPreservesLockedSourceTrack() {
		BuildLayer layer = layers.createFromSelection("LockSrc", List.of(new BlockPos(7, 64, 7)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new BindLayerToTrackCommand(
			timeline, layers, layer.getId(), null, 1.0, 2.0)));
		assertEquals(LayerVisibilityState.BOUND_TO_TRACK, layer.getState());
		String boundClipId = layer.getBoundClipId();
		assertNotNull(boundClipId);

		Track track = BuildLayerTrackSupport.listTracks(timeline).stream()
			.filter(t -> t.getClip(boundClipId) != null)
			.findFirst()
			.orElse(null);
		assertNotNull(track);

		com.beatblock.runtime.BeatBlockContext ctx = com.beatblock.BeatBlock.getContextOrNull();
		assertNotNull(ctx);
		TimelineEditor editor = ctx.timelineEditor();
		assertNotNull(editor);
		int row = TimelineInteractiveTrackSlots.logicalRowForTrackId(timeline, track.getId());
		assertTrue(row >= 0);
		editor.getTrackListState().setLocked(row, true);

		// Obsolete cleanup must not strip a binding whose source track is locked (BB-243).
		int written = BuildSequenceCompiler.compile(
			timeline,
			ChoreographyPlan.empty(),
			layers);
		assertEquals(0, written);
		assertEquals(boundClipId, layer.getBoundClipId());
		assertEquals(LayerVisibilityState.BOUND_TO_TRACK, layer.getState());
		assertNotNull(track.getClip(boundClipId));
	}

	@Test
	void failedSplitUndoPreservesOriginalDocument() {
		BuildLayer layer = layers.createFromSelection("SplitKeep", List.of(new BlockPos(8, 64, 8)));
		assertNotNull(layer);
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new BindLayerToTrackCommand(
			timeline, layers, layer.getId(), null, 0.0, 10.0)));
		String leftClipId = layer.getBoundClipId();
		assertNotNull(leftClipId);
		Track track = BuildLayerTrackSupport.listTracks(timeline).stream()
			.filter(t -> t.getClip(leftClipId) != null)
			.findFirst()
			.orElse(null);
		assertNotNull(track);
		Clip left = track.getClip(leftClipId);
		assertNotNull(left);

		// Move binding event past the split point so Split transfers the layer to the right half.
		com.beatblock.timeline.TimelineEvent binding = null;
		for (com.beatblock.timeline.TimelineEvent event : left.getEvents()) {
			if (com.beatblock.engine.layer.BuildLayerBindingSupport.isLayerBindingEvent(event, layer)) {
				binding = event;
				break;
			}
		}
		assertNotNull(binding);
		left.removeEvent(binding.getId());
		left.addEvent(new com.beatblock.timeline.TimelineEvent(
			binding.getId(), 7.0, binding.getType(), Map.copyOf(binding.getParameters())));

		SplitClipCommand split = new SplitClipCommand(
			timeline, layers, track.getId(), leftClipId, 5.0, new SelectionState());
		assertTrue(commands.execute(split));
		String rightClipId = split.rightClipId();
		assertNotNull(rightClipId);
		assertEquals(rightClipId, layer.getBoundClipId());
		Clip leftAfterSplit = track.getClip(leftClipId);
		Clip rightAfterSplit = track.getClip(rightClipId);
		assertNotNull(leftAfterSplit);
		assertNotNull(rightAfterSplit);
		double leftEnd = leftAfterSplit.getEndTimeSeconds();
		int rightEventCount = rightAfterSplit.getEvents().size();

		// Drop StageObject so undo transferBoundClip fails after document mutation (BB-244).
		stages.remove(layer.getStageObjectId());

		commands.undo();
		assertTrue(split.wasApplied(), "failed undo must leave history applied flag");
		assertNotNull(track.getClip(leftClipId));
		assertNotNull(track.getClip(rightClipId));
		assertEquals(leftEnd, track.getClip(leftClipId).getEndTimeSeconds(), 1e-9);
		assertEquals(rightEventCount, track.getClip(rightClipId).getEvents().size());
		assertEquals(rightClipId, layer.getBoundClipId());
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
