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
		Timeline sessionProject = Timeline.createDefault();
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(sessionProject, prepared);
		String sessionKey = writer.currentProjectKeyForTests();
		prepared.setTrackHeaderWidth(350f);
		prepared.setCustomName(0, "Session Show");
		assertTrue(writer.writeStateToProjectKey(sessionKey, prepared));

		AtomicLong clock = new AtomicLong(10_000L);
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		store.setClockMsForTests(clock::get);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(sessionProject, state);
		state.setTrackHeaderWidth(275f);
		sessionProject.setMetadata("projectId", "migrated-a");
		store.syncAndFlush(sessionProject, state);
		assertEquals(sessionKey, store.pendingRetireKeyForTests("id:migrated-a"));

		Timeline second = Timeline.createDefault();
		second.setMetadata("projectId", "batch-b");
		store.syncAndFlush(second, state);
		state.setTrackHeaderWidth(300f);
		store.setSimulateWriteFailure(true);
		Timeline holder = Timeline.createDefault();
		holder.setMetadata("projectId", "holder");
		store.syncAndFlush(holder, state);
		assertTrue(store.hasPendingSnapshot("id:batch-b"));
		assertTrue(store.hasPendingSnapshot("id:migrated-a"));

		store.setTestSimulateDiskReadFailure(false);
		store.setSimulateWriteFailure(false);
		// Holder itself is still read-blocked, so its recovery write is the first success.
		store.setTestWritesBeforeFailure(2);
		clock.addAndGet(6_000L);
		Timeline idle = Timeline.createDefault();
		idle.setMetadata("projectId", "idle");
		store.syncAndFlush(idle, state);

		assertTrue(store.hasPersistedProjectForTests("id:migrated-a"));
		assertFalse(store.hasPersistedProjectForTests(sessionKey));
		assertEquals("Session Show", store.readPersistedCustomName("id:migrated-a", 0));
		assertTrue(store.hasPendingSnapshot("id:batch-b"));

		store.setTestWritesBeforeFailure(-1);
		clock.addAndGet(6_000L);
		store.syncAndFlush(idle, state);
		assertFalse(store.hasPendingSnapshot("id:batch-b"));
		assertEquals(300f, store.readPersistedTrackHeaderWidth("id:batch-b"), 0.01f);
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
		prepared.setGroupCollapsed(com.beatblock.timeline.rendering.TimelineTrackMeta.ROW_AUDIO_GROUP, true);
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
		assertTrue(store.readPersistedLocked("id:elements", 1));
		assertFalse(store.readPersistedLocked("id:elements", 0));
		assertTrue(store.readPersistedCollapsed("id:elements", TimelineTrackMeta.ROW_AUDIO_GROUP));
		assertEquals(Boolean.FALSE, store.readPersistedVisible("id:elements", "row-a"));
		assertEquals(Boolean.TRUE, store.readPersistedVisible("id:elements", "row-b"));

		TimelineUiStateStore reloaded = new TimelineUiStateStore(uiFile);
		TimelineTrackListState loaded = new TimelineTrackListState();
		reloaded.loadTrackListState(project, loaded);
		assertEquals("Stage A", loaded.getCustomNameOrNull(0));
		assertNull(loaded.getCustomNameOrNull(1));
		assertEquals("Camera", loaded.getCustomNameOrNull(2));
		assertTrue(loaded.isLocked(1));
		assertTrue(loaded.isGroupCollapsed(TimelineTrackMeta.ROW_AUDIO_GROUP));
		assertFalse(loaded.isRowVisibleById("row-a", -1));
		assertTrue(loaded.isRowVisibleById("row-b", -1));
	}
}