package com.beatblock.ui.presenter;

import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.project.ProjectSessionState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class PresenterFactoriesContextTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private BeatBlockContext context;

	@BeforeEach
	void setUp() {
		ProjectSessionState.resetForTests();
		timeline = Timeline.createDefault();
		editor = new TimelineEditor(timeline);
		context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.build();
		PresenterFactories.setContextSourceForTests(() -> context);
	}

	@AfterEach
	void tearDown() {
		PresenterFactories.resetContextSourceForTests();
		ProjectSessionState.resetForTests();
	}

	@Test
	void menuBarPresenterUsesInjectedTimeline() {
		Path expected = Path.of("D:/proj/show.osc");
		ProjectSessionState.get().markOpened(expected);
		timeline.setMetadata("projectPath", "C:/untrusted/show.osc");
		MenuBarPresenter presenter = PresenterFactories.menuBarPresenter();
		assertEquals(expected.toAbsolutePath().normalize().toString(), presenter.defaultSaveProjectPath());
	}

	@Test
	void markerPanelPresenterReadsInjectedTimeline() {
		MarkerPanelPresenter presenter = PresenterFactories.markerPanelPresenter();
		assertSame(timeline, presenter.currentTimeline());
	}
}
