package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** EE-212: project switch persists unsynced UI changes; failed writes keep dirty retry path. */
class Ee212UiStatePersistReliabilityTest {

	@TempDir
	Path tempDir;

	@Test
	void immediateSwitchAfterChangePersistsWithoutDebounce() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline projectA = Timeline.createDefault();
		projectA.setMetadata("projectId", "ee212-a");
		Timeline projectB = Timeline.createDefault();
		projectB.setMetadata("projectId", "ee212-b");

		store.loadTrackListState(projectA, state);
		state.setTrackHeaderWidth(312f);
		store.syncAndFlush(projectB, state);

		assertEquals(312f, store.readPersistedTrackHeaderWidth("id:ee212-a"), 0.01f);
		assertEquals(220f, state.getTrackHeaderWidth(), 0.01f);

		store.syncAndFlush(projectA, state);
		assertEquals(312f, state.getTrackHeaderWidth(), 0.01f);
	}

	@Test
	void writeFailureDoesNotDropUnsavedChanges() throws Exception {
		Path uiFile = tempDir.resolve("locked.json");
		Files.writeString(uiFile, "{}");
		org.junit.jupiter.api.Assertions.assertTrue(uiFile.toFile().setWritable(false));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		Timeline projectA = Timeline.createDefault();
		projectA.setMetadata("projectId", "fail-a");
		store.loadTrackListState(projectA, state);
		state.setTrackHeaderWidth(401f);

		assertFalse(store.writeStateToProjectKey("id:fail-a", state));
		assertEquals(401f, state.getTrackHeaderWidth(), 0.01f);

		uiFile.toFile().setWritable(true);
		org.junit.jupiter.api.Assertions.assertTrue(store.writeStateToProjectKey("id:fail-a", state));
		assertEquals(401f, store.readPersistedTrackHeaderWidth("id:fail-a"), 0.01f);
	}

	@Test
	void outgoingWriteUsesOutgoingKeyNotIncoming() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "key-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "key-b");

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(250f);
		store.syncAndFlush(b, state);
		state.setTrackHeaderWidth(180f);
		store.syncAndFlush(a, state);

		assertEquals(250f, store.readPersistedTrackHeaderWidth("id:key-a"), 0.01f);
		assertEquals(180f, store.readPersistedTrackHeaderWidth("id:key-b"), 0.01f);
	}
}