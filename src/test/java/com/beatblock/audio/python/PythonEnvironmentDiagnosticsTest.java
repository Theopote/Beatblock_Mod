package com.beatblock.audio.python;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonEnvironmentDiagnosticsTest {

	@TempDir
	Path temp;

	@Test
	void explainPythonErrorDetectsDemucsMissing() {
		String hint = PythonEnvironmentDiagnostics.explainPythonError("ModuleNotFoundError: No module named demucs");
		assertFalse(hint.isBlank());
		assertTrue(hint.contains("Demucs"));
	}

	@Test
	void explainPythonErrorDetectsWinError32() {
		String hint = PythonEnvironmentDiagnostics.explainPythonError("OSError: [WinError 32] file in use");
		assertFalse(hint.isBlank());
		assertTrue(hint.contains("WinError 32") || hint.contains("占用"));
	}

	@Test
	void readRequirementPackagesSkipsComments() throws Exception {
		Path file = temp.resolve("requirements.txt");
		Files.writeString(file, """
			librosa>=0.10.1
			# comment
			numpy>=1.26
			""");
		var pkgs = PythonEnvironmentDiagnostics.readRequirementPackages(file);
		assertEquals(2, pkgs.size());
		assertTrue(pkgs.contains("librosa>=0.10.1"));
	}

	@Test
	void requirementReadsAreBoundedByBytesAndLineCount() throws Exception {
		Path oversized = temp.resolve("oversized.txt");
		Files.writeString(oversized, "x".repeat(1024 * 1024 + 1));
		IOException tooLarge = assertThrows(IOException.class,
			() -> PythonEnvironmentDiagnostics.readRequirementPackages(oversized));
		assertTrue(tooLarge.getMessage().contains("上限"));

		Path tooManyLines = temp.resolve("many.txt");
		Files.writeString(tooManyLines, "numpy\n".repeat(4097));
		IOException tooLong = assertThrows(IOException.class,
			() -> PythonEnvironmentDiagnostics.readRequirementPackages(tooManyLines));
		assertTrue(tooLong.getMessage().contains("行数"));
	}
}
