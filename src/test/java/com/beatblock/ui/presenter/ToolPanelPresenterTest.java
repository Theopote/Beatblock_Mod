package com.beatblock.ui.presenter;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.selection.BeatBlockSelectionManager;
import com.beatblock.selection.SelectionMode;
import com.beatblock.selection.SelectionOperation;
import com.beatblock.selection.preset.SelectionPresetManager;
import com.beatblock.selection.preset.SelectionPresetStore;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.ui.i18n.BBTexts;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class ToolPanelPresenterTest {

	@TempDir
	Path tempDir;

	private BeatBlockSelectionManager selectionManager;
	private StageObjectSystem stageObjectSystem;
	private Timeline timeline;
	private CommandManager commandManager;
	private ToolPanelPresenter presenter;

	@BeforeEach
	void setUp() {
		SelectionPresetStore.setPresetFilePathForTests(tempDir.resolve("selection_presets.json"));
		selectionManager = BeatBlockSelectionManager.get();
		selectionManager.reset();
		selectionManager.setMode(SelectionMode.BOX);
		stageObjectSystem = new StageObjectSystem();
		timeline = Timeline.createDefault();
		commandManager = new CommandManager();
		presenter = new ToolPanelPresenter(
			() -> selectionManager,
			() -> stageObjectSystem,
			() -> null,
			() -> timeline,
			() -> commandManager,
			() -> null,
			() -> new BlockPos(10, 64, 10)
		);
	}

	@AfterEach
	void tearDown() {
		SelectionPresetStore.setPresetFilePathForTests(null);
	}

	@Test
	void fillCornersFromSelectionUsesBoundingBox() {
		selectionManager.setMode(SelectionMode.LASSO);
		selectionManager.commitLassoSelection(List.of(
			new BlockPos(1, 64, 2),
			new BlockPos(5, 70, 8)
		), SelectionOperation.NEW);

		var outcome = presenter.fillCornersFromSelection();
		assertTrue(outcome.result().ok());
		assertEquals(new BlockPos(1, 64, 2), outcome.corners().posA());
		assertEquals(new BlockPos(5, 70, 8), outcome.corners().posB());
	}

	@Test
	void createFromSelectionSnapshotRegistersObject() {
		selectionManager.setMode(SelectionMode.LASSO);
		selectionManager.commitLassoSelection(List.of(
			new BlockPos(0, 64, 0),
			new BlockPos(1, 64, 0)
		), SelectionOperation.NEW);

		var outcome = presenter.createFromSelectionSnapshot(new ToolPanelPresenter.StageObjectCreateRequest(
			"Tower",
			false,
			GroupSortingStrategy.SEQUENTIAL,
			0.25
		));

		assertTrue(outcome.result().ok());
		assertNotNull(outcome.objectId());
		assertEquals(1, stageObjectSystem.size());
		assertEquals("Tower", stageObjectSystem.get(outcome.objectId()).getName());
	}

	@Test
	void buildUniqueStageObjectIdAvoidsCollisions() {
		stageObjectSystem.register(StageObjectSystem.fromBlocks("tower", "Tower", List.of(new BlockPos(0, 64, 0))));
		String id = ToolPanelPresenter.buildUniqueStageObjectId(stageObjectSystem, "Tower");
		assertEquals("tower_2", id);
	}

	@Test
	void estimateSelectionVolumeComputesInclusiveBounds() {
		long volume = ToolPanelPresenter.estimateSelectionVolume(
			new BlockPos(0, 0, 0),
			new BlockPos(1, 1, 1)
		);
		assertEquals(8, volume);
	}

	@Test
	void setCornerFromCrosshairUsesPicker() {
		var outcome = presenter.setCornerFromCrosshair(true);
		assertTrue(outcome.result().ok());
		assertEquals(new BlockPos(10, 64, 10), outcome.corners().posA());
	}

	@Test
	void deleteStageObjectBlockedWhenReferenced() {
		selectionManager.setMode(SelectionMode.LASSO);
		selectionManager.commitLassoSelection(List.of(new BlockPos(2, 64, 2)), SelectionOperation.NEW);
		var created = presenter.createFromSelectionSnapshot(new ToolPanelPresenter.StageObjectCreateRequest(
			"Obj", false, GroupSortingStrategy.ALL, 0.0));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev-1", 1.0, 1.0, "bounce", created.objectId(), 1.0f,
			Map.of("eventOrigin", TimelineEventOrigin.GENERATED.name())));

		var blocked = presenter.deleteStageObject(created.objectId(), false);
		assertFalse(blocked.result().ok());
		assertEquals(1, blocked.blockedReferences().count());
		assertEquals(1, stageObjectSystem.size());

		var cleared = presenter.deleteStageObject(created.objectId(), true);
		assertTrue(cleared.result().ok());
		assertEquals(0, stageObjectSystem.size());
		assertTrue(timeline.getAutoAnimationEvents().getFirst().getTargetObjectId().isBlank());
	}

	@Test
	void fillCornersFromSelectionFailsWithoutSelection() {
		var outcome = presenter.fillCornersFromSelection();
		assertFalse(outcome.result().ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.no_selection_bounds"), outcome.result().messageOrEmpty());
	}

	@Test
	void fillCornersFromSelectionFailsWhenManagerMissing() {
		var missing = new ToolPanelPresenter(() -> null, () -> stageObjectSystem, () -> null, () -> null);
		var outcome = missing.fillCornersFromSelection();
		assertFalse(outcome.result().ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.selection_manager_unavailable"), outcome.result().messageOrEmpty());
	}

	@Test
	void setCornerFromCrosshairFailsWhenPickerMisses() {
		var missing = new ToolPanelPresenter(
			() -> selectionManager,
			() -> stageObjectSystem,
			() -> null,
			() -> null
		);
		var outcome = missing.setCornerFromCrosshair(false);
		assertFalse(outcome.result().ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.no_block_hit"), outcome.result().messageOrEmpty());
	}

	@Test
	void clearCornersResetsStoredPositions() {
		presenter.setCornerFromCrosshair(true);
		presenter.setCornerFromCrosshair(false);
		var outcome = presenter.clearCorners();
		assertTrue(outcome.result().ok());
		assertEquals(null, outcome.corners().posA());
		assertEquals(null, outcome.corners().posB());
	}

	@Test
	void createFromCuboidFailsWithoutWorld() {
		presenter.setCornerFromCrosshair(true);
		presenter.setCornerFromCrosshair(false);

		var outcome = presenter.createFromCuboid(new ToolPanelPresenter.StageObjectCreateRequest(
			"Cuboid", false, GroupSortingStrategy.ALL, 0.0));

		assertFalse(outcome.result().ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.no_world_context"), outcome.result().messageOrEmpty());
	}

	@Test
	void estimateSelectionVolumeCanExceedStageObjectLimit() {
		long volume = ToolPanelPresenter.estimateSelectionVolume(
			new BlockPos(0, 64, 0),
			new BlockPos(ToolPanelPresenter.MAX_STAGE_OBJECT_BLOCKS, 64, ToolPanelPresenter.MAX_STAGE_OBJECT_BLOCKS)
		);
		assertTrue(volume > ToolPanelPresenter.MAX_STAGE_OBJECT_BLOCKS);
	}

	@Test
	void createFromSelectionSnapshotFailsOnEmptySelection() {
		var outcome = presenter.createFromSelectionSnapshot(new ToolPanelPresenter.StageObjectCreateRequest(
			"Empty", false, GroupSortingStrategy.ALL, 0.0));
		assertFalse(outcome.result().ok());
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.message.no_block_selection"), outcome.result().messageOrEmpty());
	}

	@Test
	void deleteStageObjectRejectsMissingId() {
		assertFalse(presenter.deleteStageObject("missing").result().ok());
		assertFalse(presenter.deleteStageObject("  ").result().ok());
	}

	@Test
	void setSelectionModeUpdatesManager() {
		presenter.setSelectionMode(SelectionMode.BRUSH);
		assertEquals(SelectionMode.BRUSH, selectionManager.getMode());
	}

	@Test
	void selectionToolViewStateReflectsManager() {
		selectionManager.setMode(SelectionMode.LASSO);
		selectionManager.commitLassoSelection(List.of(new BlockPos(3, 64, 3)), SelectionOperation.NEW);

		var state = presenter.selectionToolViewState();
		assertEquals(SelectionMode.LASSO, state.mode());
		assertEquals(1, state.selectionCount());
		assertEquals(new BlockPos(3, 64, 3), state.boundingMin());
	}

	@Test
	void listStageObjectsSortsByName() {
		selectionManager.commitLassoSelection(List.of(new BlockPos(0, 64, 0)), SelectionOperation.NEW);
		presenter.createFromSelectionSnapshot(new ToolPanelPresenter.StageObjectCreateRequest(
			"Zulu", false, GroupSortingStrategy.ALL, 0.0));
		selectionManager.commitLassoSelection(List.of(new BlockPos(1, 64, 0)), SelectionOperation.NEW);
		presenter.createFromSelectionSnapshot(new ToolPanelPresenter.StageObjectCreateRequest(
			"Alpha", false, GroupSortingStrategy.ALL, 0.0));

		var items = presenter.listStageObjects();
		assertEquals(2, items.size());
		assertEquals("Alpha", items.get(0).name());
		assertEquals("Zulu", items.get(1).name());
	}

	@Test
	void selectionToolViewStateReturnsOffWhenManagerMissing() {
		var missing = new ToolPanelPresenter(() -> null, () -> stageObjectSystem, () -> null, () -> null);
		var state = missing.selectionToolViewState();
		assertEquals(SelectionMode.OFF, state.mode());
		assertEquals(0, state.selectionCount());
	}

	@Test
	void saveAndLoadSelectionPresetRoundTrip() {
		selectionManager.setMode(SelectionMode.LASSO);
		selectionManager.commitLassoSelection(List.of(
			new BlockPos(4, 64, 4),
			new BlockPos(5, 64, 4)
		), SelectionOperation.NEW);

		var saved = presenter.saveCurrentSelectionAsPreset("My Preset");
		assertTrue(saved.success());
		assertEquals(1, presenter.listSelectionPresets().size());

		selectionManager.clearSelection();
		assertEquals(0, selectionManager.getSelectedBlocks().size());

		String presetId = SelectionPresetManager.getInstance().getAllPresets().getFirst().id();
		var loaded = presenter.loadSelectionPreset(presetId);
		assertTrue(loaded.success());
		assertEquals(2, selectionManager.getSelectedBlocks().size());
	}

	@Test
	void saveSelectionPresetFailsWithoutSelection() {
		var outcome = presenter.saveCurrentSelectionAsPreset("Empty");
		assertFalse(outcome.success());
		assertEquals(BBTexts.get("beatblock.tool.selection_preset.no_selection"), outcome.message());
	}

	@Test
	void deleteSelectionPresetRemovesEntry() {
		selectionManager.commitLassoSelection(List.of(new BlockPos(1, 64, 1)), SelectionOperation.NEW);
		presenter.saveCurrentSelectionAsPreset("ToDelete");
		String presetId = SelectionPresetManager.getInstance().getAllPresets().getFirst().id();

		var deleted = presenter.deleteSelectionPreset(presetId);
		assertTrue(deleted.success());
		assertTrue(presenter.listSelectionPresets().isEmpty());
	}

	@Test
	void staticHelpersParseAndLabel() {
		assertEquals(0.0, ToolPanelPresenter.parseStaggerSeconds("bad"), 1e-9);
		assertEquals(1.5, ToolPanelPresenter.parseStaggerSeconds(" 1.5 "), 1e-9);
		assertEquals(GroupSortingStrategy.RADIAL, ToolPanelPresenter.sortingStrategyAtIndex(1));
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.selection_mode.brush.detail"),
			ToolPanelPresenter.selectionModeLabel(SelectionMode.BRUSH));
		assertEquals(com.beatblock.ui.i18n.BBTexts.get("beatblock.common.not_set"),
			ToolPanelPresenter.formatPos(null));
	}
}
