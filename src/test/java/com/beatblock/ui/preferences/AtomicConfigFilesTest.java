package com.beatblock.ui.preferences;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtomicConfigFilesTest {

	@TempDir
	Path tempDir;

	@Test
	void writeAtomicallyCreatesParentDirsAndReplacesExistingContent() throws IOException {
		Path target = tempDir.resolve("nested/dir/ui.json");
		AtomicConfigFiles.writeAtomically(target, "{\"v\":1}");
		assertTrue(Files.isRegularFile(target));
		assertEquals("{\"v\":1}", Files.readString(target, StandardCharsets.UTF_8));

		AtomicConfigFiles.writeAtomically(target, "{\"v\":2}");
		assertEquals("{\"v\":2}", Files.readString(target, StandardCharsets.UTF_8));

		try (var stream = Files.list(target.getParent())) {
			long leftoverTemps = stream.filter(p -> p.getFileName().toString().endsWith(".tmp")).count();
			assertEquals(0, leftoverTemps);
		}
	}

	@Test
	void writeAtomicallyRejectsNullTarget() {
		assertThrows(IOException.class, () -> AtomicConfigFiles.writeAtomically(null, "{}"));
	}
}
