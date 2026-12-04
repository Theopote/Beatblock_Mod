package com.beatblock.audio.python;

import com.beatblock.audio.ffmpeg.FfmpegService;
import org.jspecify.annotations.Nullable;

/**
 * Probes FFmpeg availability for runtime health diagnostics.
 */
final class FfmpegProbe {

	private FfmpegProbe() {}

	static PythonEnvironmentDiagnostics.HealthItem probeHealth() {
		return probeHealth(FfmpegService.resolveExecutable());
	}

	static PythonEnvironmentDiagnostics.HealthItem probeHealth(@Nullable String executable) {
		if (executable == null || executable.isBlank()) {
			return new PythonEnvironmentDiagnostics.HealthItem("missing", "未找到");
		}
		return new PythonEnvironmentDiagnostics.HealthItem("ok", executable);
	}
}
