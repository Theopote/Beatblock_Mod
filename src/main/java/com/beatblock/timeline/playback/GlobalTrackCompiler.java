package com.beatblock.timeline.playback;

import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.GlobalEvent;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import org.jspecify.annotations.Nullable;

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
		boolean explicit = TimelineAudioBindingSupport.isExplicitMainImport(document);
		Path projectRoot = TimelineAudioBindingSupport.resolveProjectRoot(document);
		boolean exists = present && TimelineAudioBindingSupport.audioFileExists(path, projectRoot, explicit);
		Object assetRaw = document.getMetadata("audioAssetId");
		String assetId = assetRaw != null ? String.valueOf(assetRaw).trim() : null;
		if (assetId != null && assetId.isBlank()) {
			assetId = null;
		}
		double duration = Math.max(0, document.getDurationSeconds());
		List<CompiledAudioClip> clips = compileAudioClips(document);
		return new CompiledAudioReference(path, present, exists, duration, assetId, clips);
	}

	static List<CompiledAudioClip> compileAudioClips(Timeline document) {
		if (document == null) return List.of();
		Track audioTrack = document.getTrack(Timeline.TRACK_ID_AUDIO);
		String projectContainmentRoot = resolveProjectContainmentRoot(document);
		if (audioTrack != null && !audioTrack.getClips().isEmpty()) {
			List<CompiledAudioClip> out = new ArrayList<>();
			for (Clip clip : audioTrack.getClips()) {
				if (clip == null) continue;
				String clipId = clip.getId();
				Object pathObj = document.getMetadata("clipAudioPath_" + clipId);
				Object assetObj = document.getMetadata("clipAudioAssetId_" + clipId);
				String clipPath = pathObj != null ? String.valueOf(pathObj).trim() : "";
				String clipAssetId = assetObj != null ? String.valueOf(assetObj).trim() : null;
				if (clipAssetId != null && clipAssetId.isBlank()) clipAssetId = null;
				boolean explicitImport = isExplicitClipImport(document, clipId);
				String containmentRoot = containmentRootForClip(clipPath, explicitImport, projectContainmentRoot);
				double sourceStart = TimelineAudioBindingSupport.getSourceStartSeconds(document, clipId);
				double timelineStart = clip.getStartTimeSeconds();
				double timelineEnd = clip.getEndTimeSeconds();
				double sourceEnd = sourceStart + Math.max(0.0, clip.getDurationSeconds());
				out.add(new CompiledAudioClip(
					clipId,
					clipPath,
					clipAssetId,
					timelineStart,
					timelineEnd,
					sourceStart,
					sourceEnd,
					explicitImport,
					containmentRoot
				));
			}
			out.sort(Comparator
				.comparingDouble(CompiledAudioClip::timelineStartSeconds)
				.thenComparing(CompiledAudioClip::clipId));
			return List.copyOf(out);
		}
		// Legacy: audioPath present, no clips, user did not clear — synthesize schedule (BB-384).
		if (TimelineAudioBindingSupport.needsLegacyRootAudioClip(document)) {
			Object pathRaw = document.getMetadata("audioPath");
			String path = pathRaw != null ? String.valueOf(pathRaw).trim() : "";
			Object assetRaw = document.getMetadata("audioAssetId");
			String assetId = assetRaw != null ? String.valueOf(assetRaw).trim() : null;
			if (assetId != null && assetId.isBlank()) assetId = null;
			boolean explicit = TimelineAudioBindingSupport.isExplicitMainImport(document);
			double duration = Math.max(0.1, document.getDurationSeconds());
			return List.of(new CompiledAudioClip(
				TimelineAudioBindingSupport.LEGACY_SYNTHETIC_CLIP_ID,
				path,
				assetId,
				0.0,
				duration,
				0.0,
				duration,
				explicit,
				containmentRootForClip(path, explicit, projectContainmentRoot)
			));
		}
		return List.of();
	}

	/**
	 * Virtual schemes ({@code golden://}, {@code synthetic://}, …) do not use filesystem
	 * containment. Baking {@code projectPath}-derived roots into the compiled snapshot made
	 * save→reload fingerprints unstable (save rewrites projectPath to an absolute temp path).
	 */
	private static @Nullable String containmentRootForClip(
		String path,
		boolean explicitImport,
		@Nullable String projectContainmentRoot
	) {
		if (explicitImport || isVirtualAudioScheme(path)) {
			return null;
		}
		return projectContainmentRoot;
	}

	private static boolean isVirtualAudioScheme(@Nullable String path) {
		if (path == null || path.isBlank()) {
			return false;
		}
		String value = path.trim();
		if (value.regionMatches(true, 0, "file:", 0, 5)) {
			return false;
		}
		int colon = value.indexOf(':');
		if (colon <= 0) {
			return false;
		}
		// Windows drive letter "C:\..." is not a URI scheme.
		if (colon == 1 && Character.isLetter(value.charAt(0))) {
			return false;
		}
		return true;
	}

	private static boolean isExplicitClipImport(Timeline document, String clipId) {
		Object explicit = document.getMetadata("clipAudioPathExplicitImport_" + clipId);
		return explicit instanceof Boolean value && value;
	}

	private static @Nullable String resolveProjectContainmentRoot(Timeline document) {
		Object root = document.getMetadata(AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA);
		if (root instanceof String value && !value.isBlank()) {
			return value.trim();
		}
		Object projectPath = document.getMetadata("projectPath");
		if (projectPath instanceof String value && !value.isBlank()) {
			try {
				Path path = Path.of(value).toAbsolutePath().normalize();
				Path parent = path.getParent();
				if (parent != null) {
					return parent.toString();
				}
			} catch (RuntimeException ignored) {
				// Leave null — MusicPlayer will reject unsafe embedded loads.
			}
		}
		return null;
	}
}
