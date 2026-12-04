package com.beatblock.ui.presenter;

import com.beatblock.engine.StageObjectSystem;
import com.beatblock.selection.BeatBlockSelectionManager;
import com.beatblock.selection.SelectionMode;
import com.beatblock.selection.SelectionOperation;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.generation.RhythmDropEventFactory;
import com.beatblock.timeline.generation.RhythmDropGenerator;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class RhythmDropPanelPresenterTest {

	private BeatBlockSelectionManager selectionManager;
	private Timeline timeline;
	private TimelineEditor editor;
	private StageObjectSystem stageObjectSystem;
	private RhythmDropPanelPresenter presenter;

	@BeforeEach
	void setUp() {
		selectionManager = new BeatBlockSelectionManager();
		selectionManager.setMode(SelectionMode.LASSO);
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		editor = new TimelineEditor(timeline);
		stageObjectSystem = new StageObjectSystem();
		presenter = new RhythmDropPanelPresenter(
			() -> selectionManager,
			() -> timeline,
			() -> editor,
			() -> stageObjectSystem
		);
	}

	@Test
	void viewStateReflectsSelectionPlayheadAndEmptyBeats() {
		selectionManager.commitLassoSelection(
			List.of(new BlockPos(1, 64, 1), new BlockPos(2, 64, 1)),
			SelectionOperation.NEW
		);
		editor.getClock().setCurrentTimeSeconds(4.5);

		var state = presenter.viewState();
		assertEquals(2, state.selectionCount());
		assertEquals(4.5, state.playheadSeconds(), 1e-9);
		assertFalse(state.hasBeatGrid());
		assertFalse(state.beatGridDescription().isBlank());
		assertTrue(state.stageObjects().isEmpty());
	}

	@Test
	void generateFailsWhenSelectionTimelineOrStageObjectsMissing() {
		var emptySel = presenter.generateFromSelectionWithDefaults();
		assertFalse(emptySel.result().ok());
		assertNull(emptySel.generationId());

		selectionManager.commitLassoSelection(List.of(new BlockPos(0, 64, 0)), SelectionOperation.NEW);
		var noTimeline = new RhythmDropPanelPresenter(() -> selectionManager, () -> null, () -> editor, () -> stageObjectSystem)
			.generateFromSelectionWithDefaults();
		assertFalse(noTimeline.result().ok());

		var noObjects = new RhythmDropPanelPresenter(() -> selectionManager, () -> timeline, () -> editor, () -> null)
			.generateFromSelectionWithDefaults();
		assertFalse(noObjects.result().ok());
	}

	@Test
	void generateFromSelectionCreatesDropEventsAndStageObject() {
		selectionManager.commitLassoSelection(
			List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0)),
			SelectionOperation.NEW
		);
		editor.getClock().setCurrentTimeSeconds(2.0);

		var req = new RhythmDropPanelPresenter.GenerateRequest(-1.0, 0.0, false, "  ");
		var outcome = presenter.generateFromSelection(req);
		assertTrue(outcome.result().ok(), outcome.result().messageOrEmpty());
		assertNotNull(outcome.generationId());
		assertFalse(timeline.getBlockAnimationEvents().isEmpty());
		assertFalse(stageObjectSystem.getAll().isEmpty());
	}

	@Test
	void defaultRequestUsesGeneratorDefaults() {
		var req = RhythmDropPanelPresenter.defaultRequest();
		assertEquals(RhythmDropEventFactory.DEFAULT_FALL_DURATION_SECONDS, req.fallDurationSeconds(), 1e-9);
		assertEquals(RhythmDropEventFactory.DEFAULT_FALL_HEIGHT_BLOCKS, req.fallHeightBlocks(), 1e-9);
		assertTrue(req.startAtNextBeat());
		assertEquals(RhythmDropGenerator.DEFAULT_ANCHOR_ID, req.targetObjectId());
	}
}
