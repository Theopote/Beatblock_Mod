package com.beatblock.timeline.playback;

import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;

import java.nio.file.Path;

final class AudioReferenceValidator implements TimelineValidationRule {
	@Override
	public void validate(TimelineCompileContext context, DiagnosticCollector diagnostics) {
		Object raw = context.document().getMetadata("audioPath");
		String path = raw != null ? String.valueOf(raw).trim() : "";
		if (context.animationEventCount() > 0 && path.isBlank()) {
			diagnostics.add(TimelineDiagnostic.warning(TimelineValidator.RULE_MISSING_AUDIO,
				"No audio asset path bound to the timeline", null, Double.NaN));
			return;
		}
		if (path.isBlank()) return;

		boolean explicit = TimelineAudioBindingSupport.isExplicitMainImport(context.document());
		Path projectRoot = TimelineAudioBindingSupport.resolveProjectRoot(context.document());
		boolean exists = TimelineAudioBindingSupport.audioFileExists(path, projectRoot, explicit);
		if (!exists) {
			String detail = projectRoot != null
				? "Audio path does not exist on disk (resolved against project): " + path
				: "Audio path does not exist on disk: " + path;
			diagnostics.add(TimelineDiagnostic.warning(TimelineValidator.RULE_AUDIO_FILE_MISSING,
				detail, null, Double.NaN));
		}
	}
}
