package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.4.1: EE-214/215/216 reliability closure tests. */
class Ee241FinalReliabilityTest {

	@TempDir
	Path tempDir;

	@Test
	void switchWriteFailureKeepsOutgoingPendingAndRestoresOnReturn() {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();

		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "ee241-a");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "ee241-b");
		Timeline c = Timeline.createDefault();
		c.setMetadata("projectId", "ee241-c");

		store.loadTrackListState(a, state);
		state.setTrackHeaderWidth(333f);
		store.setSimulateWriteFailure(true);
		store.syncAndFlush(b, state);

		assertTrue(store.hasPendingSnapshot("id:ee241-a"));
		assertEquals(TimelineLayout.TRACK_LABEL_WIDTH, state.getTrackHeaderWidth(), 0.01f);

		store.syncAndFlush(c, state);
		assertTrue(store.hasPendingSnapshot("id:ee241-a"));

		store.syncAndFlush(a, state);
		assertEquals(333f, state.getTrackHeaderWidth(), 0.01f);

		store.setSimulateWriteFailure(false);
		assertTrue(store.writeStateToProjectKey("id:ee241-a", state));
		assertFalse(store.hasPendingSnapshot("id:ee241-a"));
		assertEquals(333f, store.readPersistedTrackHeaderWidth("id:ee241-a"), 0.01f);
	}

	@Test
	void sameAudioDifferentProjectIdsUseDistinctUiKeys() {
		Timeline a = Timeline.createDefault();
		a.setMetadata("projectId", "show-a");
		a.setMetadata("audioPath", "assets/music.wav");
		Timeline b = Timeline.createDefault();
		b.setMetadata("projectId", "show-b");
		b.setMetadata("audioPath", "assets/music.wav");

		assertNotEquals(
			TimelineUiStateStore.projectKeyForTimeline(a),
			TimelineUiStateStore.projectKeyForTimeline(b));
		assertEquals("id:show-a", TimelineUiStateStore.projectKeyForTimeline(a));
		assertEquals("id:show-b", TimelineUiStateStore.projectKeyForTimeline(b));
	}

	@Test
	void unsavedTimelinesGetStableSessionKeys() {
		Timeline timeline = Timeline.createDefault();
		String first = TimelineUiStateStore.projectKeyForTimeline(timeline);
		String second = TimelineUiStateStore.projectKeyForTimeline(timeline);
		assertTrue(first.startsWith("session:"));
		assertEquals(first, second);
	}

	@Test
	void corruptUiJsonIsBackedUpAndDefaultsUsed() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Files.writeString(uiFile, "{broken-json");

		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("projectId", "corrupt-test");
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(timeline, state);

		assertEquals(TimelineLayout.TRACK_LABEL_WIDTH, state.getTrackHeaderWidth(), 0.01f);
		try (Stream<Path> backups = Files.list(tempDir)) {
			assertTrue(backups.anyMatch(p -> p.getFileName().toString().contains(".corrupt.")));
		}
	}

	@Test
	void atomicWriteLeavesParsableJson() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "atomic");
		store.loadTrackListState(project, state);
		state.setTrackHeaderWidth(288f);
		assertTrue(store.writeStateToProjectKey("id:atomic", state));
		String onDisk = Files.readString(uiFile);
		assertTrue(onDisk.contains("288"));
		assertFalse(Files.exists(uiFile.resolveSibling("ui.json.tmp")));
	}
}