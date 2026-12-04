package com.beatblock.audio.assets;

import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Maps Python analyzer progress steps to {@link AudioAnalysisPhase}, localized status labels,
 * finished step badges, and user-facing error messages.
 */
final class AudioAssetStepMapper {

	private AudioAssetStepMapper() {}

	static void applyStepProgress(AudioAsset asset, String step, int pct) {
		asset.setAnalysisProgressPercent(pct);
		asset.setProcessingStatusText(stepDisplayName(step));
		asset.setAnalysisPhase(mapPhase(step));
		if (step == null) return;
		switch (step) {
			case "DEPENDENCY_INSTALL", "DEMUCS_SEPARATE" -> {
				// Pre-flight / in-progress steps; do not mark completed step badges.
			}
			case "DEMUCS_DEP_CHECK" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.checking_deps"));
			case "DEMUCS_DEP_INSTALL" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.installing_deps"));
			case "DEMUCS_DEP_INSTALL_SUCCESS" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.deps_ready"));
			case "DEMUCS_DEP_INSTALL_FAILED_NETWORK" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed_network"));
			case "DEMUCS_DEP_INSTALL_FAILED_PERMISSION" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed_permission"));
			case "DEMUCS_DEP_INSTALL_FAILED_VERSION" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed_version"));
			case "DEMUCS_DEP_INSTALL_FAILED_PIP" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed_pip"));
			case "DEMUCS_DEP_INSTALL_FAILED_DLL" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed_dll"));
			case "DEMUCS_DEP_INSTALL_FAILED_UNKNOWN" -> asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed_unknown"));
			case "DEMUCS_DEP_INSTALL_FAILED" -> {
				String currentInfo = asset.getInfoMessage();
				if (currentInfo == null || currentInfo.isBlank()) {
					asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.install_failed"));
				}
			}
			case "BPM_DETECTION" -> asset.markStepFinished(AudioAnalysisStep.BPM_DETECTION);
			case "BEAT_DETECTION" -> {
				asset.markStepFinished(AudioAnalysisStep.BEAT_DETECTION);
				asset.markStepFinished(AudioAnalysisStep.BAND_SPLIT);
			}
			case "SECTION_DETECTION" -> asset.markStepFinished(AudioAnalysisStep.SECTION_DETECTION);
			case "DEMUCS_FALLBACK" -> {
				String info = asset.getInfoMessage();
				String rawSuffix = BBTexts.get("beatblock.audio.demucs_info.fallback_suffix");
				String fallbackSuffix = rawSuffix != null ? rawSuffix : "";
				if (info == null || info.isBlank()) {
					asset.setInfoMessage(BBTexts.get("beatblock.audio.demucs_info.unavailable_basic"));
				} else if (!fallbackSuffix.isBlank() && !info.contains(fallbackSuffix.trim())) {
					asset.setInfoMessage(info + fallbackSuffix);
				}
			}
			case "STEM_ANALYSIS" -> asset.markStepFinished(AudioAnalysisStep.STEM_SEPARATION);
			case "WRITE_BEATMAP" -> asset.markStepFinished(AudioAnalysisStep.WRITE_BEATMAP);
			default -> {
			}
		}
	}

	static AudioAnalysisPhase mapPhase(@Nullable String step) {
		if (step == null || step.isBlank()) return AudioAnalysisPhase.ENVIRONMENT;
		return switch (step) {
			case "DEMUCS_SEPARATE", "DEMUCS_FALLBACK", "STEM_ANALYSIS" -> AudioAnalysisPhase.STEM_SEPARATION;
			case "BPM_DETECTION", "BEAT_DETECTION" -> AudioAnalysisPhase.RHYTHM;
			case "SECTION_DETECTION" -> AudioAnalysisPhase.STRUCTURE;
			case "WAVEFORM" -> AudioAnalysisPhase.WAVEFORM;
			case "WRITE_BEATMAP" -> AudioAnalysisPhase.WRITE_RESULT;
			default -> AudioAnalysisPhase.ENVIRONMENT;
		};
	}

	static String stepDisplayName(@Nullable String step) {
		if (step == null || step.isBlank()) return BBTexts.get("beatblock.audio.processing_generic");
		return switch (step) {
			case "DEPENDENCY_INSTALL" -> BBTexts.get("beatblock.audio.step.dependency_install");
			case "DEMUCS_DEP_CHECK" -> BBTexts.get("beatblock.audio.step.demucs_dep_check");
			case "DEMUCS_DEP_INSTALL" -> BBTexts.get("beatblock.audio.step.demucs_dep_install");
			case "DEMUCS_DEP_INSTALL_SUCCESS" -> BBTexts.get("beatblock.audio.step.demucs_dep_ready");
			case "DEMUCS_DEP_INSTALL_FAILED_NETWORK" -> BBTexts.get("beatblock.audio.step.demucs_install_failed_network");
			case "DEMUCS_DEP_INSTALL_FAILED_PERMISSION" -> BBTexts.get("beatblock.audio.step.demucs_install_failed_permission");
			case "DEMUCS_DEP_INSTALL_FAILED_VERSION" -> BBTexts.get("beatblock.audio.step.demucs_install_failed_version");
			case "DEMUCS_DEP_INSTALL_FAILED_PIP" -> BBTexts.get("beatblock.audio.step.demucs_install_failed_pip");
			case "DEMUCS_DEP_INSTALL_FAILED_DLL" -> BBTexts.get("beatblock.audio.step.demucs_install_failed_dll");
			case "DEMUCS_DEP_INSTALL_FAILED_UNKNOWN" -> BBTexts.get("beatblock.audio.step.demucs_install_failed_unknown");
			case "DEMUCS_DEP_INSTALL_FAILED" -> BBTexts.get("beatblock.audio.step.demucs_install_failed");
			case "BPM_DETECTION" -> BBTexts.get("beatblock.audio.step.bpm");
			case "BEAT_DETECTION" -> BBTexts.get("beatblock.audio.step.beat");
			case "DEMUCS_SEPARATE" -> BBTexts.get("beatblock.audio.step.stem");
			case "DEMUCS_FALLBACK" -> BBTexts.get("beatblock.audio.step.demucs_fallback");
			case "STEM_ANALYSIS" -> BBTexts.get("beatblock.audio.step.stem_analysis");
			case "SECTION_DETECTION" -> BBTexts.get("beatblock.audio.step.section");
			case "WAVEFORM" -> BBTexts.get("beatblock.audio.step.waveform_generate");
			case "WRITE_BEATMAP" -> BBTexts.get("beatblock.audio.step.write");
			default -> step;
		};
	}

	static String normalizeErrorMessage(@Nullable Path audioPath, @Nullable String raw) {
		String safe = raw == null ? BBTexts.get("beatblock.audio.error.unknown") : raw.trim();
		if (looksLikeUnsupportedAudioFormat(audioPath, safe)) {
			return BBTexts.get("beatblock.audio.error.unsupported_format");
		}
		return safe;
	}

	static boolean looksLikeUnsupportedAudioFormat(@Nullable Path audioPath, @Nullable String raw) {
		if (raw == null || raw.isBlank()) return false;
		String lower = raw.toLowerCase(Locale.ROOT);
		String ext = AudioAssetPathNormalizer.extensionOf(audioPath);
		if ("wma".equals(ext) || "aac".equals(ext) || "m4a".equals(ext) || lower.contains(".wma")) {
			return true;
		}
		if (lower.contains("unsupported audio")
			|| lower.contains("unsupported format")
			|| lower.contains("format not supported")
			|| lower.contains("unknown format")
			|| lower.contains("invalid format")
			|| lower.contains("cannot load audio")
			|| lower.contains("can't load audio")
			|| lower.contains("could not load audio")
			|| lower.contains("failed to load audio")
			|| lower.contains("no backend")
			|| lower.contains("audioread")) {
			return true;
		}
		return lower.contains("ffmpeg") && (lower.contains("not found") || lower.contains("找不到"));
	}
}
