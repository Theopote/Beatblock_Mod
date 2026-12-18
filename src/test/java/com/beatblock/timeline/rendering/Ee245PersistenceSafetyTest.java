package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4.5: blocked deltas must not overwrite unread disk fields. */
class Ee245PersistenceSafetyTest {

	@TempDir
	Path tempDir;

	@Test
	void coldReadFailureSwitchKeepsUneditedDiskFields() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "cold-a");
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		prepared.setTrackHeaderWidth(350f);
		prepared.setAudioRowHeight(48f);
		prepared.setCustomName(0, "Main Stage");
		prepared.setCustomName(1, "Lighting");
		assertTrue(writer.writeStateToProjectKey("id:cold-a", prepared));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		assertTrue(store.isPersistBlockedForTests("id:cold-a"));
		state.setTrackHeaderWidth(275f);

		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "cold-b");
		store.syncAndFlush(other, state);
		assertTrue(store.isPersistBlockedForTests("id:cold-a"));
		assertTrue(store.hasPendingSnapshot("id:cold-a"));
		assertTrue(Files.readString(uiFile).contains("350"));
		assertTrue(Files.readString(uiFile).contains("Main Stage"));

		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(other, state);
		String saved = Files.readString(uiFile);
		assertTrue(saved.contains("275"));
		assertTrue(saved.contains("48"));
		assertTrue(saved.contains("Main Stage"));
		assertTrue(saved.contains("Lighting"));
	}

	@Test
	void renamingOneTrackKeepsOtherCustomNames() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "names");
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		prepared.setCustomName(0, "Main Stage");
		prepared.setCustomName(1, "Lighting");
		prepared.setCustomName(3, "Bass Effect");
		assertTrue(writer.writeStateToProjectKey("id:names", prepared));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		state.setCustomName(2, "Camera 01");
		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "names-b");
		store.syncAndFlush(other, state);
		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(other, state);
		String saved = Files.readString(uiFile);
		assertTrue(saved.contains("Main Stage"));
		assertTrue(saved.contains("Lighting"));
		assertTrue(saved.contains("Camera 01"));
		assertTrue(saved.contains("Bass Effect"));
	}

	@Test
	void firstSaveWhileBlockedRetiresSessionOnlyAfterMerge() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline unsaved = Timeline.createDefault();
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(unsaved, prepared);
		String sessionKey = writer.currentProjectKeyForTests();
		prepared.setTrackHeaderWidth(350f);
		prepared.setAudioRowHeight(48f);
		assertTrue(writer.writeStateToProjectKey(sessionKey, prepared));

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(unsaved, state);
		state.setTrackHeaderWidth(275f);
		unsaved.setMetadata("projectId", "saved-id");
		store.syncAndFlush(unsaved, state);
		assertTrue(store.isPersistBlockedForTests("id:saved-id"));
		assertTrue(Files.readString(uiFile).contains(sessionKey));

		Timeline other = Timeline.createDefault();
		other.setMetadata("projectId", "peer");
		store.syncAndFlush(other, state);
		store.setTestSimulateDiskReadFailure(false);
		store.syncAndFlush(other, state);
		String saved = Files.readString(uiFile);
		assertFalse(saved.contains(sessionKey));
		assertTrue(saved.contains("275"));
		assertTrue(saved.contains("48"));
	}

	@Test
	void ioExceptionIsNotTreatedAsMissingFile() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "io-not-missing");
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		assertTrue(store.isPersistBlockedForTests("id:io-not-missing"));
		assertFalse(store.isDirtyForTests());
	}
}