package com.beatblock.ui.presenter;

import com.beatblock.creator.CreationPreset;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.selection.BeatBlockSelectionManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.ui.presenter.QuickStartWizardPresenter.GenerationPhase;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class QuickStartGenerationExecutorTest {

	private BeatBlockSelectionManager selectionManager;
	private Timeline timeline;
	private TimelineEditor editor;
	private QuickStartGenerationExecutor executor;

	@BeforeEach
	void setUp() {
		selectionManager = new BeatBlockSelectionManager();
		timeline = Timeline.createDefault();
		editor = new TimelineEditor(timeline);
		BeatBlockContext ctx = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.selectionManager(selectionManager)
			.build();
		AutoMapSettingsPanelPresenter autoMap = new AutoMapSettingsPanelPresenter(() -> ctx);
		ToolPanelPresenter toolPanel = new ToolPanelPresenter(
			() -> selectionManager, () -> null, () -> null, () -> timeline,
			() -> editor.getCommandManager(), () -> null, () -> BlockPos.ORIGIN
		);
		BuildLayersPresenter buildLayers = new BuildLayersPresenter(
			() -> editor.getCommandManager(), () -> null, () -> timeline, () -> selectionManager
		);
		RhythmDropPanelPresenter rhythmDrop = new RhythmDropPanelPresenter(
			() -> selectionManager, () -> timeline, () -> editor, () -> null
		);
		TimelineBindingEditorPresenter binding = new TimelineBindingEditorPresenter(() -> timeline, () -> editor, () -> null);
		executor = new QuickStartGenerationExecutor(
			autoMap, toolPanel, buildLayers, rhythmDrop, binding,
			() -> selectionManager, () -> timeline, () -> editor
		);
	}

	@Test
	void idleProgressAndTickReturnExpectedState() {
		var idle = executor.progress(false);
		assertFalse(idle.active());
		assertEquals(GenerationPhase.IDLE, idle.phase());
		assertNull(executor.lastOutcome());

		var tick = executor.tick();
		assertTrue(tick.finished());
		assertFalse(tick.succeeded());
	}

	@Test
	void failBeforeStartRecordsFailureOutcomeAndResets() {
		executor.failBeforeStart("Missing audio");
		assertNotNull(executor.lastOutcome());
		assertFalse(executor.lastOutcome().result().ok());
		assertEquals("Missing audio", executor.lastOutcome().result().messageOrEmpty());
		assertEquals(GenerationPhase.IDLE, executor.progress(true).phase());
	}

	@Test
	void beginAndAbortResetsPhaseBackToIdle() {
		executor.begin(CreationPreset.RHYTHM_PULSE, "MainStage");
		var active = executor.progress(true);
		assertTrue(active.active());
		assertEquals(GenerationPhase.CREATE_STAGE_OBJECT, active.phase());

		executor.abortAndReset();
		assertEquals(GenerationPhase.IDLE, executor.progress(true).phase());
		assertNull(executor.lastOutcome());
	}

	@Test
	void failUnexpectedRecordsFailureAndClearsActiveState() {
		executor.begin(CreationPreset.RHYTHM_PULSE, "MainStage");
		var result = executor.failUnexpected();
		assertTrue(result.finished());
		assertFalse(result.succeeded());
		assertNotNull(result.outcome());
		assertFalse(result.outcome().result().ok());
		assertEquals(GenerationPhase.IDLE, executor.progress(true).phase());
	}
}
