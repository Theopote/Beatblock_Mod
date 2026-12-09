package com.beatblock.timeline.command.layer;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayerCommandsTest {

	private StageObjectSystem stageObjectSystem;
	private BuildLayerManager layerManager;
	private Timeline timeline;

	@BeforeEach
	void setUp() {
		stageObjectSystem = new StageObjectSystem();
		layerManager = new BuildLayerManager(stageObjectSystem);
		timeline = Timeline.createDefault();
	}

	@Test
	void createLayerCommandCreatesHiddenLayer() {
		BlockPos pos = new BlockPos(0, 64, 0);
		CreateLayerCommand command = new CreateLayerCommand(
			layerManager, "Tower", List.of(pos));
		command.execute();

		BuildLayer created = command.getCreatedLayer();
		assertNotNull(created);
		assertEquals(LayerVisibilityState.FREE_HIDDEN, created.getState());
	}

	@Test
	void groupAndMergeLayerCommands() {
		BlockPos a = new BlockPos(10, 64, 0);
		BlockPos b = new BlockPos(11, 64, 0);
		BuildLayer layerA = layerManager.createFromSelection("A", List.of(a));
		BuildLayer layerB = layerManager.createFromSelection("B", List.of(b));
		assertNotNull(layerA);
		assertNotNull(layerB);

		GroupLayersCommand groupCmd = new GroupLayersCommand(layerManager, "Section", List.of(layerA.getId(), layerB.getId()));
		groupCmd.execute();
		assertNotNull(groupCmd.getCreatedGroup());
		assertEquals(groupCmd.getCreatedGroup().getId(), layerManager.get(layerA.getId()).getGroupId());

		groupCmd.undo();
		assertNull(layerManager.get(layerA.getId()).getGroupId());

		MergeLayersCommand mergeCmd = new MergeLayersCommand(layerManager, List.of(layerA.getId(), layerB.getId()), "Merged");
		mergeCmd.execute();
		BuildLayer merged = mergeCmd.getMergedLayer();
		assertNotNull(merged);
		assertEquals(2, merged.getStageObject().getBlocks().size());
		assertNull(layerManager.get(layerA.getId()));
		assertNull(layerManager.get(layerB.getId()));

		mergeCmd.undo();
		assertNotNull(layerManager.get(layerA.getId()));
		assertNotNull(layerManager.get(layerB.getId()));
		assertNull(layerManager.get(merged.getId()));
	}

	@Test
	void createLayerCommandCreatesAndUndoRemovesLayer() {
		BlockPos pos = new BlockPos(0, 64, 0);
		CreateLayerCommand command = new CreateLayerCommand(
			layerManager, "Tower", List.of(pos));
		command.execute();

		BuildLayer created = command.getCreatedLayer();
		assertNotNull(created);
		assertEquals("Tower", created.getName());
		assertTrue(layerManager.isBlockClaimed(pos));

		command.undo();
		assertNull(layerManager.get(created.getId()));
		assertTrue(layerManager.getAll().isEmpty());
	}

	@Test
	void renameLayerCommandUndoRestoresPreviousName() {
		BlockPos pos = new BlockPos(1, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Old Name", List.of(pos));
		layerManager.registerRestored(new BuildLayer(
			"layer-1", "Old Name", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		RenameLayerCommand command = new RenameLayerCommand(layerManager, "layer-1", "New Name");
		command.execute();
		assertEquals("New Name", layerManager.get("layer-1").getName());

		command.undo();
		assertEquals("Old Name", layerManager.get("layer-1").getName());
	}

	@Test
	void deleteLayerCommandUndoRestoresLayerRegistration() {
		BlockPos pos = new BlockPos(2, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "To Delete", List.of(pos));
		BuildLayer layer = new BuildLayer(
			"layer-del", "To Delete", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null);
		layerManager.registerRestored(layer);

		DeleteLayerCommand command = new DeleteLayerCommand(layerManager, "layer-del");
		command.execute();
		assertNull(layerManager.get("layer-del"));
		assertFalse(layerManager.isBlockClaimed(pos));

		command.undo();
		assertNotNull(layerManager.get("layer-del"));
		assertTrue(layerManager.isBlockClaimed(pos));
	}

	@Test
	void deleteHiddenLayerUndoRestoresHiddenState() {
		BlockPos pos = new BlockPos(3, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Hidden", List.of(pos));
		BuildLayer layer = new BuildLayer(
			"layer-hidden", "Hidden", stage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null);
		layerManager.registerRestored(layer);

		// BB-204: without a Minecraft world, arm restore-delete settle explicitly.
		assertTrue(layerManager.queueHiddenLayerDeleteForTests(layer, false));
		DeleteLayerCommand command = new DeleteLayerCommand(layerManager, "layer-hidden");
		command.execute();
		assertTrue(layerManager.isDeletePending("layer-hidden"));
		assertTrue(layerManager.forceSettleLayerRestoreForTests(layer, true));
		assertTrue(command.wasApplied());
		assertNull(layerManager.get("layer-hidden"));

		command.undo();
		BuildLayer restored = layerManager.get("layer-hidden");
		assertNotNull(restored);
		assertEquals(LayerVisibilityState.FREE_HIDDEN, restored.getState());
	}

	@Test
	void bindLayerToTrackCommandCreatesClipAndUndoRestoresBinding() {
		BlockPos pos = new BlockPos(4, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("stage-x", "Bind Me", List.of(pos));
		layerManager.registerRestored(new BuildLayer(
			"layer-bind", "Bind Me", stage, LayerVisibilityState.FREE_HIDDEN, Map.of(), null));

		BindLayerToTrackCommand command = new BindLayerToTrackCommand(
			timeline, layerManager, "layer-bind", null, 1.0, 2.0);
		command.execute();

		assertTrue(command.isApplied());
		BuildLayer bound = layerManager.get("layer-bind");
		assertNotNull(bound);
		assertEquals(LayerVisibilityState.BOUND_TO_TRACK, bound.getState());
		assertNotNull(command.getCreatedClipId());

		var track = timeline.getTrack(BuildLayerTrackSupport.DEFAULT_FIRST_TRACK_ID);
		assertNotNull(track);
		assertNotNull(track.getClip(command.getCreatedClipId()));

		command.undo();
		assertEquals(LayerVisibilityState.FREE_HIDDEN, layerManager.get("layer-bind").getState());
		assertNull(layerManager.get("layer-bind").getBoundClipId());
		assertNull(track.getClip(command.getCreatedClipId()));
	}

	@Test
	void toggleVisibilityCommandNoOpsWithoutWorld() {
		BlockPos pos = new BlockPos(5, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Visible", List.of(pos));
		layerManager.registerRestored(new BuildLayer(
			"layer-vis", "Visible", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		ToggleLayerVisibilityCommand command = new ToggleLayerVisibilityCommand(layerManager, "layer-vis");
		command.execute();
		assertEquals(LayerVisibilityState.FREE_VISIBLE, layerManager.get("layer-vis").getState());

		command.undo();
		assertEquals(LayerVisibilityState.FREE_VISIBLE, layerManager.get("layer-vis").getState());
	}

	@Test
	void renameLayerCommandRejectsDuplicateName() {
		BlockPos pos = new BlockPos(6, 64, 0);
		RuntimeStageObject a = StageObjectSystem.fromBlocks("s1", "Alpha", List.of(pos));
		RuntimeStageObject b = StageObjectSystem.fromBlocks("s2", "Beta", List.of(new BlockPos(7, 64, 0)));
		layerManager.registerRestored(new BuildLayer(
			"layer-a", "Alpha", a, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));
		layerManager.registerRestored(new BuildLayer(
			"layer-b", "Beta", b, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		RenameLayerCommand command = new RenameLayerCommand(layerManager, "layer-a", "Beta");
		command.execute();
		assertEquals("Alpha", layerManager.get("layer-a").getName());
	}

	@Test
	void deleteLayerCommandSkipsBoundLayers() {
		BlockPos pos = new BlockPos(8, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Bound", List.of(pos));
		layerManager.registerRestored(new BuildLayer(
			"layer-bound", "Bound", stage, LayerVisibilityState.BOUND_TO_TRACK, Map.of(), "clip-x"));

		DeleteLayerCommand command = new DeleteLayerCommand(layerManager, "layer-bound");
		command.execute();
		assertNotNull(layerManager.get("layer-bound"));
	}

	@Test
	void consecutiveLayerColorChangesMergeIntoOneUndoStep() {
		BuildLayer layer = restoredLayer("color-layer", 9);
		CommandManager commands = new CommandManager();

		commands.execute(new SetLayerColorCommand(layerManager, layer.getId(), 0xFF112233));
		commands.execute(new SetLayerColorCommand(layerManager, layer.getId(), 0xFF445566));

		assertEquals(1, commands.undoCount());
		assertEquals(0xFF445566, layer.getColorArgb());
		commands.undo();
		assertEquals(0, layer.getColorArgb());
	}

	@Test
	void consecutiveGroupColorChangesMergeIntoOneUndoStep() {
		BuildLayer first = restoredLayer("group-first", 10);
		BuildLayer second = restoredLayer("group-second", 11);
		var group = layerManager.createGroup("Colors", List.of(first.getId(), second.getId()));
		CommandManager commands = new CommandManager();

		commands.execute(new SetGroupColorCommand(layerManager, group.getId(), 0xFF102030));
		commands.execute(new SetGroupColorCommand(layerManager, group.getId(), 0xFF405060));

		assertEquals(1, commands.undoCount());
		assertEquals(0xFF405060, group.getColorArgb());
		commands.undo();
		assertEquals(0, group.getColorArgb());
	}

	private BuildLayer restoredLayer(String id, int x) {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"stage-" + id, id, List.of(new BlockPos(x, 64, 0)));
		BuildLayer layer = new BuildLayer(
			id, id, stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null);
		layerManager.registerRestored(layer);
		return layer;
	}
}
