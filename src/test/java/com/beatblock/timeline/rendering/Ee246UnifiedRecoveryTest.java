package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4.6: current and background recovery share one blocked-delta merge. */
class Ee246UnifiedRecoveryTest {

	@TempDir
	Path tempDir;

	@Test
	void firstSaveWithoutSwitchRestoresSessionFields() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		String sessionKey = writer.currentProjectKeyForTests();
		prepared.setTrackHeaderWidth(350f);
		prepared.setAudioRowHeight(48f);
		prepared.setCustomName(0, "Main Stage");
		assertTrue(writer.writeStateToProjectKey(sessionKey, prepared));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		state.setTrackHeaderWidth(275f);
		project.setMetadata("projectId", "stay-here");
		store.syncAndFlush(project, state);

		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(project, state);

		assertEquals(275f, store.readPersistedTrackHeaderWidth("id:stay-here"), 0.01f);
		assertEquals(48f, store.readPersistedAudioRowHeight("id:stay-here"), 0.01f);
		assertEquals("Main Stage", store.readPersistedCustomName("id:stay-here", 0));
		assertEquals(TimelineLayout.TRACK_LABEL_WIDTH, store.readPersistedTrackHeaderWidth(sessionKey), 0.01f);
	}

	@Test
	void firstSaveWithoutEditsStillMigratesSession() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		String sessionKey = writer.currentProjectKeyForTests();
		prepared.setAudioRowHeight(48f);
		prepared.setCustomName(1, "Lighting");
		assertTrue(writer.writeStateToProjectKey(sessionKey, prepared));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		project.setMetadata("projectId", "no-edit");
		store.syncAndFlush(project, state);
		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(project, state);

		assertEquals(48f, store.readPersistedAudioRowHeight("id:no-edit"), 0.01f);
		assertEquals("Lighting", store.readPersistedCustomName("id:no-edit", 1));

		TimelineUiStateStore reloaded = new TimelineUiStateStore(uiFile);
		TimelineTrackListState loaded = new TimelineTrackListState();
		reloaded.loadTrackListState(project, loaded);
		assertEquals(48f, loaded.getAudioRowHeight(), 0.01f);
		assertEquals("Lighting", loaded.getCustomNameOrNull(1));
	}

	@Test
	void mergedSnapshotSurvivesWriteFailure() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		String sessionKey = writer.currentProjectKeyForTests();
		prepared.setTrackHeaderWidth(350f);
		prepared.setAudioRowHeight(48f);
		prepared.setCustomName(0, "Main Stage");
		assertTrue(writer.writeStateToProjectKey(sessionKey, prepared));

		AtomicLong clock = new AtomicLong(10_000L);
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		store.setClockMsForTests(clock::get);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		state.setTrackHeaderWidth(275f);
		project.setMetadata("projectId", "write-later");
		store.syncAndFlush(project, state);

		store.setTestSimulateDiskReadFailure(false);
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(project, state);
		assertTrue(store.isPendingReadyForTests("id:write-later"));
		assertFalse(store.isPersistBlockedForTests("id:write-later"));
		assertEquals(350f, store.readPersistedTrackHeaderWidth(sessionKey), 0.01f);
		assertEquals("Main Stage", store.readPersistedCustomName(sessionKey, 0));

		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "other");
		store.syncAndFlush(other, state);
		store.syncAndFlush(project, state);
		assertEquals(275f, state.getTrackHeaderWidth(), 0.01f);
		assertEquals(48f, state.getAudioRowHeight(), 0.01f);
		assertEquals("Main Stage", state.getCustomNameOrNull(0));
	}

	@Test
	void firstSuccessfulPendingStillClearsRetireWhenLaterWriteFails() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		Timeline first = Timeline.createDefault();
		first.setMetadata("projectId", "batch-a");
		Timeline second = Timeline.createDefault();
		second.setMetadata("projectId", "batch-b");

		store.loadTrackListState(first, state);
		state.setTrackHeaderWidth(280f);
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(second, state);
		state.setTrackHeaderWidth(300f);
		store.syncAndFlush(first, state);
		assertTrue(store.hasPendingSnapshot("id:batch-a"));
		assertTrue(store.hasPendingSnapshot("id:batch-b"));

		store.setSimulateWriteFailure(false);
		store.setTestWritesBeforeFailure(1);
		store.syncAndFlush(first, state);
		assertFalse(store.hasPendingSnapshot("id:batch-b"));
		assertTrue(store.hasPendingSnapshot("id:batch-a"));
		assertEquals(300f, store.readPersistedTrackHeaderWidth("id:batch-b"), 0.01f);
		assertNull(store.readPersistedCustomName("id:batch-a", 0));
	}

	@Test
	void elementMergeKeepsUntouchedVisibilityLockAndNames() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "elements");
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		prepared.setCustomName(0, "Main Stage");
		prepared.setCustomName(1, "Lighting");
		prepared.setLocked(1, true);
		prepared.setGroupCollapsed(0, true);
		prepared.applyVisibleByRowId(java.util.Map.of("row-a", false, "row-b", true));
		assertTrue(writer.writeStateToProjectKey("id:elements", prepared));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(project, state);
		assertEquals("Lighting", state.getCustomNameOrNull(1));

		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "elements-b");
		store.setTestSimulateDiskReadFailure(true);
		store.syncAndFlush(other, state);
		store.syncAndFlush(project, state);
		state.setCustomName(0, "Stage A");
		state.clearCustomName(1);
		state.setCustomName(2, "Camera");
		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(project, state);

		assertEquals("Stage A", store.readPersistedCustomName("id:elements", 0));
		assertNull(store.readPersistedCustomName("id:elements", 1));
		assertEquals("Camera", store.readPersistedCustomName("id:elements", 2));
	}
}