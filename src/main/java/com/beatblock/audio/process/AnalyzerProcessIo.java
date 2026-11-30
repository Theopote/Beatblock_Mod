package com.beatblock.audio.process;

import com.beatblock.audio.AnalysisProgressCallback;
import com.beatblock.audio.AnalysisSummary;
import com.beatblock.util.BoundedJsonReader;
import com.google.gson.JsonObject;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;

/**
 * Python analyze.py 的 stdout 协议解析（PROGRESS / RESULT / ERROR）。
 */
public final class AnalyzerProcessIo {

	private static final Logger LOGGER = LoggerFactory.getLogger(AnalyzerProcessIo.class);
	private static final BoundedJsonReader.Limits SUMMARY_LIMITS = new BoundedJsonReader.Limits(
		ProcessIo.MAX_LINE_BYTES, 32, 4_096, 128, 256);

	public record StdoutParseResult(String resultJson, String errorText) {}

	private AnalyzerProcessIo() {}

	public static @NonNull String consumeStdout(
		@NonNull InputStream stdout,
		@NonNull AnalysisProgressCallback onProgress
	) throws IOException {
		return consumeStdout(stdout, null, onProgress, new ProcessIo.OutputBudget(ProcessIo.MAX_OUTPUT_BYTES));
	}

	/**
	 * Consume stdout with a byte budget shared with stderr. On overflow the process tree is aborted
	 * and the exception carries a bounded tail of the raw protocol stream.
	 */
	public static @NonNull String consumeStdout(
		@NonNull InputStream stdout,
		@Nullable Process process,
		@NonNull AnalysisProgressCallback onProgress,
		ProcessIo.@NonNull OutputBudget budget
	) throws IOException {
		String resultJson = null;
		ProcessIo.BoundedOutput errorBuf = new ProcessIo.BoundedOutput();
		ProcessIo.BoundedOutput rawTail = new ProcessIo.BoundedOutput();
		try (ProcessIo.LineReader reader = new ProcessIo.LineReader(stdout)) {
			String line;
			while ((line = reader.readLine(budget, rawTail)) != null) {
				rawTail.append(line).append("\n");
				if (line.startsWith("PROGRESS ")) {
					String[] parts = line.split(" ", 3);
					if (parts.length == 3) {
						try {
							String step = parts[1];
							int pct = Integer.parseInt(parts[2].trim());
							onProgress.onProgress(step, pct);
						} catch (NumberFormatException e) {
							LOGGER.debug("Malformed PROGRESS line: {}", line, e);
						}
					}
				} else if (line.startsWith("RESULT ")) {
					resultJson = line.substring("RESULT ".length());
				} else if (line.startsWith("ERROR ")) {
					errorBuf.append(line.substring("ERROR ".length())).append("\n");
				}
			}
		} catch (ProcessIo.ProcessOutputException ex) {
			ProcessIo.abortProcess(process);
			throw ex;
		}
		return toStdoutResult(resultJson, errorBuf.text());
	}

	public static @NonNull StdoutParseResult parseStdoutResult(@Nullable String raw) {
		if (raw == null) return new StdoutParseResult("", "");
		int sep = raw.indexOf('\u001f');
		if (sep < 0) return new StdoutParseResult(raw, "");
		String result = raw.substring(0, sep);
		String error = sep + 1 < raw.length() ? raw.substring(sep + 1) : "";
		return new StdoutParseResult(result, error);
	}

	public static @Nullable AnalysisSummary parseResultSummary(@Nullable String resultJson) {
		if (resultJson == null || resultJson.isBlank()) return null;
		try {
			JsonObject o = BoundedJsonReader.parseObject(resultJson, SUMMARY_LIMITS);
			float bpm = o.has("bpm") ? o.get("bpm").getAsFloat() : 0f;
			int beatCount = o.has("beat_count") ? o.get("beat_count").getAsInt() : 0;
			int sectionCount = o.has("section_count") ? o.get("section_count").getAsInt() : 0;
			long durationMs = o.has("duration_ms") ? o.get("duration_ms").getAsLong() : 0L;
			String separationMode = o.has("separation_mode") ? o.get("separation_mode").getAsString() : "basic";
			String cacheSource = o.has("cache_source") ? o.get("cache_source").getAsString() : "fresh";
			return new AnalysisSummary(
				bpm, beatCount, sectionCount, durationMs, separationMode, cacheSource);
		} catch (RuntimeException e) {
			LOGGER.debug("Failed to parse analysis result summary JSON", e);
			return null;
		}
	}

	private static String toStdoutResult(String resultJson, String errorText) {
		String result = resultJson == null ? "" : resultJson.replace("\u001f", " ");
		String error = errorText == null ? "" : errorText.replace("\u001f", " ");
		return result + "\u001f" + error;
	}
}
