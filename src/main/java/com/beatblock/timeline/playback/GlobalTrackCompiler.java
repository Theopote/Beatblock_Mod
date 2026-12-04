package com.beatblock.timeline.playback;

import com.beatblock.timeline.EventType;
import com.beatblock.timeline.GlobalEvent;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.Track;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Sub-compiler for global VFX/cue events, timeline markers, and audio reference metadata.
 */
final class GlobalTrackCompiler {

	private GlobalTrackCompiler() {}

	/** Global track → immutable VFX/cue list (sorted by time). Prefer track events for stable ids. */
	static List<CompiledGlobalEvent> compileGlobalEvents(Timeline document) {
		List<CompiledGlobalEvent> out = new ArrayList<>();
		int index = 0;
		Track globalTrack = document.getTrack(Timeline.TRACK_ID_GLOBAL);
		if (globalTrack != null) {
			for (var clip : globalTrack.getClips()) {
				if (clip == null) continue;
				for (var event : clip.getEvents()) {
					if (event == null || event.getType() != EventType.GLOBAL) continue;
					String typeName = String.valueOf(event.getParameters().getOrDefault("type", "SPECIAL"));
					String name = String.valueOf(event.getParameters().getOrDefault("name", ""));
					String id = event.getId() != null && !event.getId().isBlank()
						? event.getId()
						: PlaybackEngine.syntheticGlobalId(event.getTimeSeconds(), typeName, name, index++);
					out.add(new CompiledGlobalEvent(
						id,
						event.getTimeSeconds(),
						GlobalEventPayloadCodec.decode(StageEventCompiler.freezeMap(event.getParameters()))
					));
				}
			}
		}
		if (out.isEmpty()) {
			// Fallback: high-level GlobalEvent API
			for (GlobalEvent ge : document.getGlobalEvents()) {
				if (ge == null) continue;
				String typeName = ge.getType() != null ? ge.getType().name() : "SPECIAL";
				String id = PlaybackEngine.syntheticGlobalId(ge.getTimeSeconds(), typeName, ge.getName(), index++);
				out.add(new CompiledGlobalEvent(
					id,
					ge.getTimeSeconds(),
					GlobalEventPayloadCodec.decode(Map.of("type", typeName, "name", ge.getName()))
				));
			}
		}
		out.sort(Comparator
			.comparingDouble(CompiledGlobalEvent::timeSeconds)
			.thenComparing(CompiledGlobalEvent::id));
		return List.copyOf(out);
	}

	static List<CompiledMarker> compileMarkers(Timeline document) {
		List<CompiledMarker> out = new ArrayList<>();
		for (TimelineMarker marker : document.getMarkers()) {
			MarkerType type = marker.getType();
			out.add(new CompiledMarker(
				marker.getId(),
				marker.getTimeSeconds(),
				marker.getName(),
				type.name()
			));
		}
		out.sort(Comparator
			.comparingDouble(CompiledMarker::timeSeconds)
			.thenComparing(CompiledMarker::id));
		return List.copyOf(out);
	}

	static CompiledAudioReference compileAudio(Timeline document) {
		Object pathRaw = document.getMetadata("audioPath");
		String path = pathRaw != null ? String.valueOf(pathRaw).trim() : "";
		boolean present = !path.isBlank();
		boolean exists = false;
		if (present) {
			try {
				exists = Files.isRegularFile(Path.of(path));
			} catch (RuntimeException ignored) {
				exists = false;
			}
		}
		Object assetRaw = document.getMetadata("audioAssetId");
		String assetId = assetRaw != null ? String.valueOf(assetRaw).trim() : null;
		if (assetId != null && assetId.isBlank()) {
			assetId = null;
		}
		double duration = Math.max(0, document.getDurationSeconds());
		return new CompiledAudioReference(path, present, exists, duration, assetId);
	}
}
