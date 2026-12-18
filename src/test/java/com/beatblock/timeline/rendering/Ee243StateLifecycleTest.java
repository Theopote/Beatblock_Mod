package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.project.OscProjectStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4.3: EE-230..234 state lifecycle closure. */
class Ee243StateLifecycleTest {

	@TempDir
	Path tempDir;

	@Test
	void dirtyOutgoingDoesNotLeaveIncomingProjectDirty() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "dirty-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "clean-b");

		store.loadTrackListState(b, state);
		state.setTrackHeaderWidth(280f);
		store.writeStateToProjectKey("id:clean-b", state);

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(360f);
		store.syncAndFlush(a, state);

		store.syncAndFlush(b, state);
		assertFalse(store.isDirtyForTests());
		assertEquals(280f, state.getTrackHeaderWidth(), 0.01f);
	}

	@Test
	void ioFailureOnLoadBlocksOverwriteUntilRecovery() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "io-b");
		store.loadTrackListState(b, state);
		state.setTrackHeaderWidth(350f);
		store.writeStateToProjectKey("id:io-b", state);

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "io-a");
		store.syncAndFlush(a, state);
		store.setTestSimulateDiskReadFailure(true);
		store.syncAndFlush(b, state);
		assertTrue(store.isPersistBlockedForTests("id:io-b"));

		store.resetTestDiskPersistAttempts();
		state.setTrackHeaderWidth(180f);
		store.syncAndFlush(b, state);
		assertEquals(0, store.testDiskPersistAttempts());

		store.setTestSimulateDiskReadFailure(false);
		assertEquals(350f, store.readPersistedTrackHeaderWidth("id:io-b"), 0.01f);
		store.syncAndFlush(b, state);
		assertFalse(store.isPersistBlockedForTests("id:io-b"));
		assertEquals(180f, state.getTrackHeaderWidth(), 0.01f);
		store.syncAndFlush(b, state);
		Thread.sleep(400);
		store.syncAndFlush(b, state);
		assertEquals(180f, store.readPersistedTrackHeaderWidth("id:io-b"), 0.01f);
	}

	@Test
	void legacyProjectsNullWithTimelineTrackListMigrates() {
		TimelineUiStateStore.UiConfig cfg = new com.google.gson.Gson().fromJson(
			"{\"projects\":null,\"timelineTrackList\":{\"trackHeaderWidthPx\":350}}",
			TimelineUiStateStore.UiConfig.class);
		TimelineUiStateStore.normalizeUiConfig(cfg);
		assertEquals(350f, cfg.projects.get("default").trackHeaderWidthPx, 0.01f);

		TimelineUiStateStore.normalizeUiConfig(cfg);
		assertEquals(350f, cfg.projects.get("default").trackHeaderWidthPx, 0.01f);
	}

	@Test
	void firstSaveFailSwitchRetryRetiresSessionKey() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline unsaved = Timeline.createDefault();
		store.loadTrackListState(unsaved, state);
		String sessionKey = store.currentProjectKeyForTests();
		state.setTrackHeaderWidth(412f);
		unsaved.setMetadata("projectId", "migrated-id");

		store.setSimulateWriteFailure(true);
		store.syncAndFlush(unsaved, state);
		assertTrue(sessionKey.startsWith("session:"));
		assertEquals(sessionKey, store.pendingRetireKeyForTests("id:migrated-id"));

		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "other-proj");
		store.syncAndFlush(other, state);
		assertEquals("id:other-proj", store.currentProjectKeyForTests());
		assertTrue(store.hasPendingSnapshot("id:migrated-id"));

		store.setSimulateWriteFailure(false);
		store.syncAndFlush(other, state);
		assertFalse(store.hasPendingSnapshot("id:migrated-id"));
		assertFalse(Files.readString(uiFile).contains(sessionKey));
		assertEquals(412f, store.readPersistedTrackHeaderWidth("id:migrated-id"), 0.01f);
	}

	@Test
	void writeBackoffSkipsDiskDuringProjectSwitchBurst() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "backoff-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "backoff-b");
		Timeline c = Timeline.createDefault();
		c.setMetadata("projectId", "backoff-c");

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(300f);
		store.setTestDiskWritesToFail(1);
		store.syncAndFlush(b, state);
		assertTrue(store.hasPendingSnapshot("id:backoff-a"));

		store.resetTestDiskPersistAttempts();
		state.setTrackHeaderWidth(310f);
		store.syncAndFlush(c, state);
		assertEquals(0, store.testDiskPersistAttempts());
		assertTrue(store.hasPendingSnapshot("id:backoff-b"));
	}

	@Test
	void saveAsAssignsDistinctProjectId(@TempDir Path oscDir) throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline original = Timeline.createDefault();
		original.setMetadata("projectId", "orig-ui");
		store.loadTrackListState(original, state);
		state.setTrackHeaderWidth(301f);

		Path oscA = oscDir.resolve("a.osc");
		OscProjectStore.save(oscA, original);

		Timeline copy = Timeline.createDefault();
		OscProjectStore.load(oscA, null, copy);
		copy.setMetadata("projectId", "copy-ui");
		store.syncAndFlush(copy, state);
		state.setTrackHeaderWidth(401f);
		store.syncAndFlush(copy, state);
		Thread.sleep(400);
		store.syncAndFlush(copy, state);

		assertEquals(301f, store.readPersistedTrackHeaderWidth("id:orig-ui"), 0.01f);
		assertEquals(401f, store.readPersistedTrackHeaderWidth("id:copy-ui"), 0.01f);
	}
}