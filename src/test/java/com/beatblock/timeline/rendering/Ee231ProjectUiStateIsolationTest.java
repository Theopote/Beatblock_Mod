package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE-210: per-project timeline UI state must not cross-contaminate. */
class Ee231ProjectUiStateIsolationTest {

	@TempDir
	Path tempDir;

	@Test
	void newProjectWithoutSavedStateUsesFreshDefaults() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		state.setTrackHeaderWidth(310f);

		Timeline projectB = Timeline.createDefault();
		projectB.setMetadata("projectId", "project-b-unique");

		store.loadTrackListState(projectB, state);
		assertEquals(220f, state.getTrackHeaderWidth(), 0.01f);
		assertTrue(state.copyVisibleByRowId().isEmpty());
	}

	@Test
	void projectBDoesNotInheritProjectADefaultBucket() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);

		Timeline projectA = Timeline.createDefault();
		projectA.setMetadata("projectId", "project-a");
		TimelineTrackListState state = new TimelineTrackListState();
		state.setTrackHeaderWidth(299f);
		store.loadTrackListState(projectA, state);
		store.syncAndFlush(projectA, state);
		Thread.sleep(400);

		Timeline projectB = Timeline.createDefault();
		projectB.setMetadata("projectId", "project-b");
		store.syncAndFlush(projectB, state);

		assertEquals(220f, state.getTrackHeaderWidth(), 0.01f);
	}

	@Test
	void switchBackRestoresProjectAState() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline projectA = Timeline.createDefault();
		projectA.setMetadata("projectId", "roundtrip-a");
		Timeline projectB = Timeline.createDefault();
		projectB.setMetadata("projectId", "roundtrip-b");

		store.loadTrackListState(projectA, state);
		state.setTrackHeaderWidth(277f);
		store.syncAndFlush(projectA, state);
		Thread.sleep(400);

		store.syncAndFlush(projectB, state);
		assertEquals(220f, state.getTrackHeaderWidth(), 0.01f);

		store.syncAndFlush(projectA, state);
		assertEquals(277f, state.getTrackHeaderWidth(), 0.01f);
	}

	@Test
	void visibleByRowIdIsScopedPerProject() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "vis-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "vis-b");

		String row = TimelineVisibleRowIds.documentTrack("animation_dyn_saved");
		store.loadTrackListState(a, state);
		state.toggleRowVisibleById(row, -1);
		store.syncAndFlush(a, state);
		Thread.sleep(400);

		store.syncAndFlush(b, state);
		assertFalse(state.copyVisibleByRowId().containsKey(row));

		store.syncAndFlush(a, state);
		assertFalse(state.isRowVisibleById(row, -1));
	}
}