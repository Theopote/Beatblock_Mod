package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4.2: EE-220/221/222/223 persistence hardening. */
class Ee242PersistenceHardeningTest {

	@TempDir
	Path tempDir;

	@Test
	void retryPendingClearsViaSyncWithoutConcurrentModification() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "retry-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "retry-b");

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(355f);
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(b, state);
		assertTrue(store.hasPendingSnapshot("id:retry-a"));

		store.setSimulateWriteFailure(false);
		store.syncAndFlush(b, state);

		assertFalse(store.hasPendingSnapshot("id:retry-a"));
		assertEquals(355f, store.readPersistedTrackHeaderWidth("id:retry-a"), 0.01f);
	}

	@Test
	void multiplePendingSnapshotsRetryInOneSyncPass() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "multi-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "multi-b");
		Timeline c = Timeline.createDefault();
		c.setMetadata("projectId", "multi-c");

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(275f);
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(b, state);
		assertTrue(store.hasPendingSnapshot("id:multi-a"));

		state.setTrackHeaderWidth(333f);
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(c, state);
		assertTrue(store.hasPendingSnapshot("id:multi-b"));

		store.setSimulateWriteFailure(false);
		store.syncAndFlush(b, state);
		assertFalse(store.hasPendingSnapshot("id:multi-a"));
		assertFalse(store.hasPendingSnapshot("id:multi-b"));
		assertEquals(275f, store.readPersistedTrackHeaderWidth("id:multi-a"), 0.01f);
		assertEquals(333f, store.readPersistedTrackHeaderWidth("id:multi-b"), 0.01f);
	}

	@Test
	void transientReadFailureDoesNotMoveConfigFile() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		String original = "{\"projects\":{}}";
		Files.writeString(uiFile, original);
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		store.setTestSimulateDiskReadFailure(true);
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("projectId", "read-fail");
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(timeline, state);
		assertTrue(Files.exists(uiFile));
		assertEquals(original.replaceAll("\\s", ""), Files.readString(uiFile).replaceAll("\\s", ""));
	}

	@Test
	void projectsNullJsonDoesNotCrashLoad() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Files.writeString(uiFile, "{\"projects\":null}");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("projectId", "null-projects");
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(timeline, state);
		assertEquals(TimelineLayout.TRACK_LABEL_WIDTH, state.getTrackHeaderWidth(), 0.01f);
	}

	@Test
	void firstSaveIdentityUpgradePreservesInMemoryUiState() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline unsaved = Timeline.createDefault();
		store.loadTrackListState(unsaved, state);
		String sessionKey = store.currentProjectKeyForTests();
		assertTrue(sessionKey.startsWith("session:"));
		state.setTrackHeaderWidth(412f);

		unsaved.setMetadata("projectId", "saved-once");
		store.syncAndFlush(unsaved, state);

		assertEquals("id:saved-once", store.currentProjectKeyForTests());
		assertEquals(412f, state.getTrackHeaderWidth(), 0.01f);
		assertEquals(412f, store.readPersistedTrackHeaderWidth("id:saved-once"), 0.01f);
	}

	@Test
	void backupFailureKeepsOriginalCorruptFile() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Files.writeString(uiFile, "{bad");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		store.setTestSimulateBackupMoveFailure(true);
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("projectId", "no-backup");
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(timeline, state);
		assertTrue(Files.exists(uiFile));
		assertEquals("{bad", Files.readString(uiFile));
	}
}