package com.beatblock.timeline.rendering;

import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.ProjectSessionController;
import com.beatblock.timeline.project.ProjectSessionState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4.4: EE-235..239 blocked-read recovery and state protection. */
class Ee244RecoveryProtectionTest {

	@TempDir
	Path tempDir;

	@BeforeEach
	void resetSession() {
		ProjectSessionState.resetForTests();
	}

	@AfterEach
	void clearSession() {
		ProjectSessionState.resetForTests();
	}

	@Test
	void ioFailNoCacheNoEditRestoresDiskOnRecovery() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prep = new TimelineTrackListState();
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "nocache");
		writer.loadTrackListState(project, prep);
		prep.setTrackHeaderWidth(350f);
		prep.setAudioRowHeight(48f);
		assertTrue(writer.writeStateToProjectKey("id:nocache", prep));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		assertTrue(store.isPersistBlockedForTests("id:nocache"));
		assertFalse(store.isDirtyForTests());
		assertEquals(TimelineLayout.TRACK_LABEL_WIDTH, state.getTrackHeaderWidth(), 0.01f);

		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(project, state);
		assertFalse(store.isPersistBlockedForTests("id:nocache"));
		assertEquals(350f, state.getTrackHeaderWidth(), 0.01f);
		assertEquals(48f, state.getAudioRowHeight(), 0.01f);
		assertFalse(store.isDirtyForTests());
	}

	@Test
	void ioFailNoCacheSingleFieldEditMergesOntoDisk() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prep = new TimelineTrackListState();
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "merge");
		writer.loadTrackListState(project, prep);
		prep.setTrackHeaderWidth(350f);
		prep.setAudioRowHeight(48f);
		assertTrue(writer.writeStateToProjectKey("id:merge", prep));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		state.setTrackHeaderWidth(180f);

		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(project, state);
		assertEquals(180f, state.getTrackHeaderWidth(), 0.01f);
		assertEquals(48f, state.getAudioRowHeight(), 0.01f);
		assertEquals(180f, store.readPersistedTrackHeaderWidth("id:merge"), 0.01f);
	}

	@Test
	void editWhileBlockedThenSwitchAndReturnKeepsEdits() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "sw-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "sw-b");

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(350f);
		assertTrue(store.writeStateToProjectKey("id:sw-a", state));

		store.syncAndFlush(b, state);
		store.setTestSimulateDiskReadFailure(true);
		store.syncAndFlush(a, state);
		assertTrue(store.isPersistBlockedForTests("id:sw-a"));
		state.setTrackHeaderWidth(275f);
		store.syncAndFlush(b, state);
		assertTrue(store.hasPendingSnapshot("id:sw-a"));

		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(a, state);
		assertEquals(275f, state.getTrackHeaderWidth(), 0.01f);
	}

	@Test
	void notFoundAfterIoBlockClearsBlock() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "gone");

		Files.writeString(uiFile, "{\"projects\":{}}");
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		assertTrue(store.isPersistBlockedForTests("id:gone"));

		Files.deleteIfExists(uiFile);
		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(project, state);
		assertFalse(store.isPersistBlockedForTests("id:gone"));
	}

	@Test
	void readBackoffLimitsDiskAttempts() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Files.writeString(uiFile, "{\"projects\":{}}");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		AtomicLong clock = new AtomicLong(1_000L);
		store.setClockMsForTests(clock::get);
		TimelineTrackListState state = new TimelineTrackListState();
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "backoff-read");

		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		assertTrue(store.isPersistBlockedForTests("id:backoff-read"));
		store.resetTestDiskReadAttempts();
		store.syncAndFlush(project, state);
		store.syncAndFlush(project, state);
		store.syncAndFlush(project, state);
		assertEquals(0, store.testDiskReadAttempts());

		clock.addAndGet(2_100L);
		store.syncAndFlush(project, state);
		assertEquals(1, store.testDiskReadAttempts());
	}

	@Test
	void pendingRetireSurvivesDirectWriteOnSwitch() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline unsaved = Timeline.createDefault();
		store.loadTrackListState(unsaved, state);
		String sessionKey = store.currentProjectKeyForTests();
		state.setTrackHeaderWidth(300f);
		assertTrue(store.writeStateToProjectKey(sessionKey, state));
		assertTrue(Files.readString(uiFile).contains(sessionKey));

		unsaved.setMetadata("projectId", "stable-after-fail");
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(unsaved, state);
		assertEquals(sessionKey, store.pendingRetireKeyForTests("id:stable-after-fail"));

		store.setSimulateWriteFailure(false);
		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "peer");
		store.syncAndFlush(other, state);
		assertFalse(Files.readString(uiFile).contains(sessionKey));
		assertEquals(300f, store.readPersistedTrackHeaderWidth("id:stable-after-fail"), 0.01f);
	}

	@Test
	void realSaveAsAndNewProjectIsolateUiState() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		ProjectSessionController controller = new ProjectSessionController(
			() -> timeline,
			() -> editor,
			() -> layers,
			() -> null,
			() -> null
		);
		ProjectSessionState.get().bindFromTimeline(timeline);

		store.loadTrackListState(timeline, state);
		state.setTrackHeaderWidth(301f);
		Path oscA = tempDir.resolve("show-a.osc");
		assertTrue(controller.saveAs(oscA.toString()).ok());
		String idA = String.valueOf(timeline.getMetadata("projectId"));
		store.syncAndFlush(timeline, state);
		Thread.sleep(400);
		store.syncAndFlush(timeline, state);

		assertTrue(controller.newProject().ok());
		store.syncAndFlush(timeline, state);
		state.setTrackHeaderWidth(401f);
		Path oscB = tempDir.resolve("show-b.osc");
		assertTrue(controller.saveAs(oscB.toString()).ok());
		String idB = String.valueOf(timeline.getMetadata("projectId"));
		assertNotEquals(idA, idB);
		store.syncAndFlush(timeline, state);
		Thread.sleep(400);
		store.syncAndFlush(timeline, state);

		assertEquals(301f, store.readPersistedTrackHeaderWidth("id:" + idA), 0.01f);
		assertEquals(401f, store.readPersistedTrackHeaderWidth("id:" + idB), 0.01f);
	}
}