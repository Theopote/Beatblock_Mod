package com.beatblock.timeline.playback;

import com.beatblock.timeline.Track;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Sub-compiler for the camera track: freezes camera clips and events into {@link CompiledCameraTrack}.
 */
final class CameraTrackCompiler {

	private CameraTrackCompiler() {}

	static CompiledCameraTrack compile(@Nullable Track track, @Nullable Set<String> skipEventIds) {
		if (track == null || !track.isEnabled()) {
			return new CompiledCameraTrack(List.of());
		}
		Set<String> skipped = skipEventIds != null ? skipEventIds : Set.of();
		List<CompiledCameraTrack.CameraClip> clips = new ArrayList<>();
		for (var clip : track.getClips()) {
			List<CompiledCameraTrack.CameraEvent> cameraEvents = new ArrayList<>();
			int sourceEventCount = 0;
			for (var event : clip.getEvents()) {
				if (event == null) continue;
				sourceEventCount++;
				if (!event.getId().isBlank() && skipped.contains(event.getId())) continue;
				cameraEvents.add(new CompiledCameraTrack.CameraEvent(
					event.getId(),
					event.getTimeSeconds(),
					event.getType(),
					StageEventCompiler.freezeMap(event.getParameters())
				));
			}
			cameraEvents.sort(Comparator.comparingDouble(CompiledCameraTrack.CameraEvent::timeSeconds)
				.thenComparing(CompiledCameraTrack.CameraEvent::id));
			if (sourceEventCount > 0 && cameraEvents.isEmpty()) continue;
			clips.add(new CompiledCameraTrack.CameraClip(
				clip.getStartTimeSeconds(),
				clip.getEndTimeSeconds(),
				cameraEvents
			));
		}
		clips.sort(Comparator.comparingDouble(CompiledCameraTrack.CameraClip::startTimeSeconds));
		// Overlap is a document error (TimelineValidator). Do not silently drop or rewrite clips here.
		return new CompiledCameraTrack(clips);
	}
}
