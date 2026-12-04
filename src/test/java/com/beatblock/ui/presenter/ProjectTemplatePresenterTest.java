package com.beatblock.ui.presenter;

import com.beatblock.creator.CreationPreset;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@WithBeatBlockContext
class ProjectTemplatePresenterTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private TimelineBindingEditorPresenter bindingPresenter;
	private ProjectTemplatePresenter presenter;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		editor = new TimelineEditor(timeline);
		bindingPresenter = new TimelineBindingEditorPresenter(() -> timeline, () -> editor, () -> null);
		presenter = new ProjectTemplatePresenter(() -> timeline, bindingPresenter);
	}

	@Test
	void applyReturnsFailureWhenTimelineUnavailable() {
		ProjectTemplatePresenter unavailable = new ProjectTemplatePresenter(() -> null, bindingPresenter);
		var outcome = unavailable.apply(ProjectTemplatePresenter.TemplateId.BLANK);
		assertFalse(outcome.success());
		assertFalse(outcome.message().isBlank());
	}

	@Test
	void applyBlankClearsAnimationTracksAndEnsuresMinimumDuration() {
		timeline.setDurationSeconds(12.0);
		timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent("e1", 1.0, 1.0, "Pulse", "stage", 1f, Map.of()));
		timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_AUTO,
			new TimelineAnimationEvent("e2", 2.0, 1.0, "Pulse", "stage", 1f, Map.of()));

		var outcome = presenter.apply(ProjectTemplatePresenter.TemplateId.BLANK);
		assertTrue(outcome.success());
		assertTrue(timeline.getBlockAnimationEvents().isEmpty());
		assertTrue(timeline.getAutoAnimationEvents().isEmpty());
		assertTrue(timeline.getDurationSeconds() >= 60.0);
	}

	@Test
	void applyBindingTemplatesPopulateBindingRules() {
		var parkour = presenter.apply(ProjectTemplatePresenter.TemplateId.RHYTHM_PARKOUR);
		assertTrue(parkour.success());
		assertFalse(bindingPresenter.loadRules(timeline).isEmpty());

		var arch = presenter.apply(ProjectTemplatePresenter.TemplateId.ARCHITECTURAL_SHOW);
		assertTrue(arch.success());
		assertFalse(bindingPresenter.loadRules(timeline).isEmpty());
	}

	@Test
	void applyCreationPresetHandlesNullAndSupportedPresets() {
		assertFalse(presenter.apply((CreationPreset) null).success());
		var blankOutcome = presenter.apply(CreationPreset.BLANK);
		assertEquals(CreationPreset.BLANK.supportsTimelineTemplateApply(), blankOutcome.success());
	}

	@Test
	void labelAndDescriptionKeysAreNonBlankForAllTemplates() {
		for (ProjectTemplatePresenter.TemplateId id : ProjectTemplatePresenter.TemplateId.values()) {
			assertFalse(ProjectTemplatePresenter.labelKey(id).isBlank());
			assertFalse(ProjectTemplatePresenter.descriptionKey(id).isBlank());
		}
	}
}
