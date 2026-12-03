package com.beatblock.ui.util;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeFileDialogsTest {

	@TempDir
	Path tempDir;

	@AfterEach
	void tearDown() {
		NativeFileDialogs.resetForTests();
	}

	@Test
	void openAsyncEnforcesSingleFlightAndDeliversCallbackOnDispatcher() {
		List<Runnable> workers = new ArrayList<>();
		List<Runnable> callbacks = new ArrayList<>();
		AtomicReference<String> selected = new AtomicReference<>();

		NativeFileDialogs.setExecutorsForTests(
			req -> "C:/music/track.wav",
			workers::add,
			callbacks::add
		);

		assertTrue(NativeFileDialogs.openAudioFileAsync("", selected::set, null));
		assertTrue(NativeFileDialogs.isDialogOpen());
		// Second concurrent request must be rejected while first dialog is active
		assertFalse(NativeFileDialogs.openAudioFileAsync("", selected::set, null));
		assertEquals(1, workers.size());

		// Execute worker thread task
		workers.removeFirst().run();
		assertFalse(NativeFileDialogs.isDialogOpen());
		assertNull(selected.get());
		assertEquals(1, callbacks.size());

		// Execute client-thread callback
		callbacks.removeFirst().run();
		assertEquals("C:/music/track.wav", selected.get());
	}

	@Test
	void saveDialogsEnsureCanonicalExtension() {
		AtomicReference<String> projectOut = new AtomicReference<>();
		AtomicReference<String> videoOut = new AtomicReference<>();

		NativeFileDialogs.setExecutorsForTests(
			req -> req.filterPatterns().contains("*.osc") ? "C:/proj/demo" : "C:/out/show",
			Runnable::run,
			Runnable::run
		);

		assertTrue(NativeFileDialogs.saveProjectFileAsync(null, projectOut::set, null));
		assertEquals("C:/proj/demo.osc", projectOut.get());

		assertTrue(NativeFileDialogs.saveVideoFileAsync(null, videoOut::set, null));
		assertEquals("C:/out/show.mp4", videoOut.get());

		assertEquals("C:/out/already.MP4", NativeFileDialogs.ensureExtension("C:/out/already.MP4", ".mp4"));
	}

	@Test
	void runnerExceptionInvokesErrorCallbackAndReleasesLock() {
		AtomicReference<String> error = new AtomicReference<>();
		AtomicReference<String> selected = new AtomicReference<>();

		NativeFileDialogs.setExecutorsForTests(
			req -> { throw new IllegalStateException("dialog backend unavailable"); },
			Runnable::run,
			Runnable::run
		);

		assertTrue(NativeFileDialogs.openAudioFileAsync(null, selected::set, error::set));
		assertFalse(NativeFileDialogs.isDialogOpen());
		assertNull(selected.get());
		assertTrue(error.get() != null && !error.get().isBlank());
	}

	@Test
	void normalizeInitialPathFallsBackToParentDirectoryForMissingOpenTarget() throws Exception {
		Path missingFile = tempDir.resolve("missing.wav");
		String normalized = NativeFileDialogs.normalizeInitialPath(
			missingFile.toString(),
			NativeFileDialogs.DialogKind.OPEN_FILE
		);
		assertTrue(normalized != null && normalized.startsWith(tempDir.toAbsolutePath().toString()));

		Path existing = Files.writeString(tempDir.resolve("exists.osc"), "{}");
		assertEquals(
			existing.toAbsolutePath().toString(),
			NativeFileDialogs.normalizeInitialPath(existing.toString(), NativeFileDialogs.DialogKind.OPEN_FILE)
		);
	}
}
