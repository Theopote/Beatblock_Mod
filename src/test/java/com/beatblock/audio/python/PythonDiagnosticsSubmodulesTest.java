package com.beatblock.audio.python;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PythonDiagnosticsSubmodulesTest {

	@TempDir
	Path tempDir;

	@Test
	void locatorNormalizesQuotesFiltersInkscapeAndReadsRequirements() throws Exception {
		assertEquals("C:\\Python312\\python.exe",
			PythonExecutableLocator.normalizePythonCandidate("  \"C:\\Python312\\python.exe\"  "));
		assertTrue(PythonExecutableLocator.isBlockedAutoPython("C:\\Program Files\\Inkscape\\bin\\python.exe"));
		assertFalse(PythonExecutableLocator.isBlockedAutoPython("C:\\Python312\\python.exe"));

		Path req = tempDir.resolve("requirements.txt");
		Files.writeString(req, "# comment\n\nnumpy==1.26.4\n  librosa==0.10.2  \n");
		assertEquals(List.of("numpy==1.26.4", "librosa==0.10.2"),
			PythonExecutableLocator.readRequirementPackages(req));

		List<String> defaults = PythonExecutableLocator.defaultSystemCandidates("C:\\Users\\Demo\\AppData\\Local");
		assertTrue(defaults.contains("python"));
		assertTrue(defaults.contains("python3"));
		assertTrue(defaults.stream().anyMatch(p -> p.contains("Python312")));
	}

	@Test
	void ffmpegProbeClassifiesMissingAndPresentExecutable() {
		var missing = FfmpegProbe.probeHealth(null);
		assertEquals("missing", missing.state());
		var blank = FfmpegProbe.probeHealth("   ");
		assertEquals("missing", blank.state());
		var ok = FfmpegProbe.probeHealth("C:\\ffmpeg\\bin\\ffmpeg.exe");
		assertEquals("ok", ok.state());
		assertEquals("C:\\ffmpeg\\bin\\ffmpeg.exe", ok.detail());
	}

	@Test
	void formatterClassifiesHealthAndDemucsFailureSteps() {
		PythonProbeInfo okInfo = PythonProbeInfo.ok(3, 11, 8, true, "/usr/bin/python3.11");
		assertEquals("ok", EnvironmentReportFormatter.formatPythonHealth(okInfo).state());
		assertEquals("ok", EnvironmentReportFormatter.formatPipHealth(okInfo).state());
		assertTrue(EnvironmentReportFormatter.formatRuntimeSummary("python3", okInfo).contains("3.11.8"));

		PythonProbeInfo unsupportedInfo = PythonProbeInfo.ok(3, 13, 0, false, "/usr/bin/python3.13");
		assertEquals("warn", EnvironmentReportFormatter.formatPythonHealth(unsupportedInfo).state());
		assertEquals("missing", EnvironmentReportFormatter.formatPipHealth(unsupportedInfo).state());

		assertEquals("DEMUCS_DEP_INSTALL_FAILED_NETWORK",
			EnvironmentReportFormatter.demucsInstallFailureStep("SSL: CERTIFICATE_VERIFY_FAILED"));
		assertEquals("DEMUCS_DEP_INSTALL_FAILED_PERMISSION",
			EnvironmentReportFormatter.demucsInstallFailureStep("Permission denied: site-packages"));
		assertEquals("DEMUCS_DEP_INSTALL_FAILED_DLL",
			EnvironmentReportFormatter.demucsInstallFailureStep("ImportError: DLL load failed"));
		assertTrue(EnvironmentReportFormatter.looksLikeDemucsMissing("ModuleNotFoundError: No module named 'demucs'"));
	}
}
