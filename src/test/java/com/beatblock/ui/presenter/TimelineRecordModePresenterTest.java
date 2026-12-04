package com.beatblock.ui.presenter;

import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.ui.notification.ToastNotificationSystem;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class TimelineRecordModePresenterTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private TimelineToolbarState toolbarState;
	private StageObjectSystem stageObjectSystem;
	private TimelineRecordModePresenter presenter;

	@BeforeEach
	void setUp() {
		ToastNotificationSystem.clear();
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		editor = new TimelineEditor(timeline);
		toolbarState = editor.getToolbarState();
		toolbarState.setRecordMode(true);
		stageObjectSystem = new StageObjectSystem();
		presenter = new TimelineRecordModePresenter(() -> stageObjectSystem);
	}

	@Test
	void recordFailsWhenNotPlaying() {
		var fb = presenter.recordAtPlayhead(editor, toolbarState, false);
		assertFalse(fb.success());
		assertNotNull(presenter.lastFeedback());
		assertFalse(fb.message().isBlank());
	}

	@Test
	void recordFailsWhenNoStageObjectExists() {
		var fb = presenter.recordAtPlayhead(editor, toolbarState, true);
		assertFalse(fb.success());
		assertFalse(fb.message().isBlank());
	}

	@Test
	void recordSucceedsWhenPlayingWithStageObjectAndRejectsDuplicateTime() {
		stageObjectSystem.register(StageObjectSystem.fromBlocks("stage-1", "Stage 1", List.of(new BlockPos(0, 64, 0))));
		editor.getClock().setCurrentTimeSeconds(3.0);

		var first = presenter.recordAtPlayhead(editor, toolbarState, true);
		assertTrue(first.success(), first.message());
		assertFalse(timeline.getBlockAnimationEvents().isEmpty());

		var duplicate = presenter.recordAtPlayhead(editor, toolbarState, true);
		assertFalse(duplicate.success());

		presenter.clearFeedback();
		assertNull(presenter.lastFeedback());
	}

	@Test
	void handleKeyboardReturnsSafelyWhenRecordModeOffOrNull() {
		toolbarState.setRecordMode(false);
		presenter.handleKeyboard(editor, toolbarState, true);
		presenter.handleKeyboard(null, toolbarState, true);
		presenter.handleKeyboard(editor, null, true);
		assertNull(presenter.lastFeedback());
	}
}
