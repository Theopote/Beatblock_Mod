package com.beatblock.timeline.rendering;

import com.beatblock.audio.AudioPathPolicy;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Bind-time helpers for timeline audio identity.
 * <p>
 * {@code AudioAsset.id} is a runtime identity. Persisted projects keep path references;
 * callers must {@link #rebuildRuntimeBindings(Timeline, Path)} after load once the owning
 * project directory is known. Hot paths must use {@link #resolveBoundAsset(String, String)}
 * only (memory lookups, no filesystem probes).
 */
public final class TimelineAudioBindingSupport {

	/** Metadata key prefix: media in-point (seconds) for a clip. Default {@code 0}. */
	public static final String CLIP_AUDIO_SOURCE_START_PREFIX = "clipAudioSourceStartSeconds_";

	/**
	 * Set when the user deletes all audio clips (or clears the audio root).
	 * Prevents legacy root-clip auto-migration from re-creating a schedule.
	 */
	public static final String AUDIO_CLIPS_USER_CLEARED_METADATA = "audioClipsUserCleared";

	/** Stable id used only for compile-time synthetic legacy schedule (not persisted). */
	public static final String LEGACY_SYNTHETIC_CLIP_ID = "legacy-audio-root";

	private TimelineAudioBindingSupport() {}

	public static double getSourceStartSeconds(@Nullable Timeline timeline, @Nullable String clipId) {
		if (timeline == null || clipId == null || clipId.isBlank()) return 0.0;
		Object raw = timeline.getMetadata(CLIP_AUDIO_SOURCE_START_PREFIX + clipId);
		if (raw instanceof Number number) {
			double value = number.doubleValue();
			return Double.isFinite(value) && value >= 0.0 ? value : 0.0;
		}
		if (raw != null) {
			try {
				double value = Double.parseDouble(String.valueOf(raw).trim());
				return Double.isFinite(value) && value >= 0.0 ? value : 0.0;
			} catch (NumberFormatException ignored) {
				return 0.0;
			}
		}
		return 0.0;
	}

	public static void setSourceStartSeconds(
		@Nullable Timeline timeline,
		@Nullable String clipId,
		double sourceStartSeconds
	) {
		if (timeline == null || clipId == null || clipId.isBlank()) return;
		if (!Double.isFinite(sourceStartSeconds) || sourceStartSeconds <= 0.0) {
			timeline.setMetadata(CLIP_AUDIO_SOURCE_START_PREFIX + clipId, null);
			return;
		}
		timeline.setMetadata(CLIP_AUDIO_SOURCE_START_PREFIX + clipId, sourceStartSeconds);
	}

	/**
	 * Local media time for a timeline playhead inside a clip:
	 * {@code sourceStart + (timelineTime - clipStart)}.
	 */
	public static double timelineToSourceSeconds(
		@Nullable Clip clip,
		double timelineTimeSeconds,
		double sourceStartSeconds
	) {
		if (clip == null) return Math.max(0.0, sourceStartSeconds);
		double local = timelineTimeSeconds - clip.getStartTimeSeconds();
		double clampedLocal = Math.max(0.0, Math.min(local, clip.getDurationSeconds()));
		double sourceStart = Double.isFinite(sourceStartSeconds) && sourceStartSeconds > 0.0
			? sourceStartSeconds
			: 0.0;
		return sourceStart + clampedLocal;
	}

	/**
	 * Inverse of {@link #timelineToSourceSeconds}: map a media time into timeline seconds.
	 * {@code t_timeline = clipStart + t_source - sourceStart}.
	 */
	public static double sourceToTimelineSeconds(
		@Nullable Clip clip,
		double sourceTimeSeconds,
		double sourceStartSeconds
	) {
		double clipStart = clip != null ? clip.getStartTimeSeconds() : 0.0;
		double sourceStart = Double.isFinite(sourceStartSeconds) && sourceStartSeconds > 0.0
			? sourceStartSeconds
			: 0.0;
		return clipStart + sourceTimeSeconds - sourceStart;
	}

	/**
	 * Absolute next sourceStart after a bounds change (left-edge trim advances; move/right keep).
	 * Does not clamp timeline start — use {@link #clampAudioClipTiming} for asset-zero left-expand.
	 */
	public static double nextSourceStartForBoundsChange(
		double previousSourceStart,
		double oldStartSeconds,
		double oldEndSeconds,
		double newStartSeconds,
		double newEndSeconds
	) {
		double startDelta = newStartSeconds - oldStartSeconds;
		double endDelta = newEndSeconds - oldEndSeconds;
		double previous = Double.isFinite(previousSourceStart) && previousSourceStart > 0.0
			? previousSourceStart
			: 0.0;
		if (Math.abs(startDelta) <= 1e-12 || Math.abs(endDelta) > 1e-12) {
			return previous;
		}
		return Math.max(0.0, previous + startDelta);
	}

	/** Leftmost timeline start that keeps media mapping: {@code max(0, oldStart - sourceStart)}. */
	public static double minimumTimelineStartForSource(
		double oldStartSeconds,
		double previousSourceStart
	) {
		double previous = Double.isFinite(previousSourceStart) && previousSourceStart > 0.0
			? previousSourceStart
			: 0.0;
		return Math.max(0.0, oldStartSeconds - previous);
	}

	/**
	 * When clip bounds change: left-edge trim (start moves, end unchanged) advances source start
	 * by the same delta. Pure move (duration preserved) and right-edge trim leave source start alone.
	 */
	public static void adjustSourceStartForBoundsChange(
		@Nullable Timeline timeline,
		@Nullable String clipId,
		double oldStartSeconds,
		double oldEndSeconds,
		double newStartSeconds,
		double newEndSeconds
	) {
		if (timeline == null || clipId == null || clipId.isBlank()) return;
		setSourceStartSeconds(
			timeline,
			clipId,
			nextSourceStartForBoundsChange(
				getSourceStartSeconds(timeline, clipId),
				oldStartSeconds,
				oldEndSeconds,
				newStartSeconds,
				newEndSeconds
			)
		);
	}

	/** Resolved asset duration for a clip binding; {@code 0} when unknown. */
	public static double resolveAssetDurationSeconds(
		@Nullable Timeline timeline,
		@Nullable String clipId
	) {
		if (timeline == null || clipId == null || clipId.isBlank()) return 0.0;
		Object assetIdObj = timeline.getMetadata("clipAudioAssetId_" + clipId);
		Object keyObj = timeline.getMetadata("clipAudioKey_" + clipId);
		String assetId = assetIdObj != null ? String.valueOf(assetIdObj) : null;
		String key = keyObj != null ? String.valueOf(keyObj) : null;
		if (key == null || key.isBlank()) {
			Object pathObj = timeline.getMetadata("clipAudioPath_" + clipId);
			if (pathObj != null) {
				key = TimelineAudioFeatureFillSupport.normalizeAudioPath(String.valueOf(pathObj));
			}
		}
		AudioAsset asset = resolveBoundAsset(assetId, key);
		if (asset == null) return 0.0;
		double duration = asset.getDurationSeconds();
		return Double.isFinite(duration) && duration > 0.0 ? duration : 0.0;
	}

	/**
	 * Clamp proposed audio clip timing so left-expand cannot cross source zero
	 * ({@code minimumStart = max(0, oldStart - sourceStart)}) and
	 * {@code sourceStart + duration ≤ assetDuration} when asset duration is known.
	 * Preserves already-audible media mapping on left-expand.
	 */
	public static double[] clampAudioClipTiming(
		double oldStart,
		double oldEnd,
		double requestedStart,
		double requestedEnd,
		double previousSourceStart,
		double assetDurationSeconds
	) {
		double previous = Double.isFinite(previousSourceStart) && previousSourceStart > 0.0
			? previousSourceStart
			: 0.0;
		double start = Math.max(0.0, requestedStart);
		double end = requestedEnd;
		if (!(end > start)) {
			end = start + Math.max(0.01, oldEnd - oldStart);
		}
		double startDelta = start - oldStart;
		double endDelta = end - oldEnd;
		boolean leftEdgeOnly = Math.abs(startDelta) > 1e-12 && Math.abs(endDelta) <= 1e-12;
		if (leftEdgeOnly) {
			double minStart = minimumTimelineStartForSource(oldStart, previous);
			if (start < minStart) {
				start = minStart;
			}
		}
		double sourceStart = nextSourceStartForBoundsChange(
			previous, oldStart, oldEnd, start, end);
		double duration = end - start;
		if (assetDurationSeconds > 0.0) {
			double maxDuration = Math.max(0.01, assetDurationSeconds - sourceStart);
			if (duration > maxDuration + 1e-12) {
				if (leftEdgeOnly) {
					// End fixed: pull start right so window fits remaining media.
					start = Math.max(start, end - maxDuration);
					sourceStart = nextSourceStartForBoundsChange(
						previous, oldStart, oldEnd, start, end);
					duration = end - start;
				} else {
					end = start + maxDuration;
					duration = maxDuration;
				}
			}
			if (sourceStart + duration > assetDurationSeconds + 1e-12) {
				sourceStart = Math.max(0.0, assetDurationSeconds - duration);
			}
		}
		return new double[] { start, end, sourceStart };
	}

	/**
	 * Memory-only consistent resolve.
	 * <ul>
	 *   <li>ID and path agree → asset</li>
	 *   <li>ID missing/stale, path hits → path asset (caller may rewrite ID)</li>
	 *   <li>ID and path point at different live assets → {@code null} (reject conflict)</li>
	 *   <li>Only ID (no path key) → asset</li>
	 *   <li>Only path → path asset</li>
	 *   <li>Valid ID + non-blank path that matches no known asset → {@code null}
	 *       (unverified new path; do not accept ID alone)</li>
	 * </ul>
	 */
	public static @Nullable AudioAsset resolveBoundAsset(@Nullable String assetId, @Nullable String audioKey) {
		AudioAsset byId = null;
		if (assetId != null && !assetId.isBlank()) {
			byId = AudioAssetManager.getInstance().findById(assetId);
		}
		boolean hasPathKey = audioKey != null && !audioKey.isBlank();
		AudioAsset byKey = hasPathKey ? TimelineAudioFeatureFillSupport.findAssetByAudioKey(audioKey) : null;
		if (byId != null && byKey != null) {
			return Objects.equals(byId.getId(), byKey.getId()) ? byId : null;
		}
		if (byId != null && hasPathKey && byKey == null) {
			return null;
		}
		if (byId != null) return byId;
		return byKey;
	}

	public static void bindMainAudio(
		@Nullable Timeline timeline,
		@Nullable AudioAsset asset,
		@Nullable String rawPath,
		@Nullable String rootClipId,
		boolean explicitImport
	) {
		if (timeline == null || asset == null) return;
		String path = rawPath != null && !rawPath.isBlank()
			? rawPath
			: (asset.getPath() != null ? asset.getPath().toString() : null);
		if (path == null || path.isBlank()) return;

		timeline.setMetadata("audioPath", path);
		timeline.setMetadata("audioAssetId", asset.getId());
		if (rootClipId != null && !rootClipId.isBlank()) {
			timeline.setMetadata("audioRootClipId", rootClipId);
		}
		timeline.setMetadata(
			AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA,
			explicitImport ? Boolean.TRUE : null
		);
		registerAliases(asset, path);
		String key = TimelineAudioFeatureFillSupport.buildAudioAssetKey(asset);
		if (key != null) {
			AudioAssetManager.getInstance().registerPathAlias(asset, key);
		}
	}

	public static void bindClipAudio(
		@Nullable Timeline timeline,
		@Nullable String clipId,
		@Nullable AudioAsset asset,
		@Nullable String rawPath,
		boolean explicitImport
	) {
		if (timeline == null || clipId == null || clipId.isBlank() || asset == null) return;
		String path = rawPath != null && !rawPath.isBlank()
			? rawPath
			: (asset.getPath() != null ? asset.getPath().toString() : null);
		if (path == null || path.isBlank()) return;

		timeline.setMetadata("clipAudioPath_" + clipId, path);
		timeline.setMetadata("clipAudioAssetId_" + clipId, asset.getId());
		timeline.setMetadata(
			"clipAudioPathExplicitImport_" + clipId,
			explicitImport ? Boolean.TRUE : null
		);
		String key = TimelineAudioFeatureFillSupport.buildAudioAssetKey(asset);
		if (key != null) {
			timeline.setMetadata("clipAudioKey_" + clipId, key);
			AudioAssetManager.getInstance().registerPathAlias(asset, key);
		}
		registerAliases(asset, path);
	}

	/**
	 * Promote an existing audio clip to main binding (delete-root reassignment).
	 * Copies clip path/id/key into timeline main fields; clears awaiting analysis.
	 */
	public static void bindMainAudioFromClip(@Nullable Timeline timeline, @Nullable Clip clip) {
		if (timeline == null || clip == null) return;
		String clipId = clip.getId();
		Object pathObj = timeline.getMetadata("clipAudioPath_" + clipId);
		Object assetIdObj = timeline.getMetadata("clipAudioAssetId_" + clipId);
		Object keyObj = timeline.getMetadata("clipAudioKey_" + clipId);
		Object explicitObj = timeline.getMetadata("clipAudioPathExplicitImport_" + clipId);

		String path = pathObj != null ? String.valueOf(pathObj) : null;
		String assetId = assetIdObj != null ? String.valueOf(assetIdObj) : null;
		String key = keyObj != null
			? String.valueOf(keyObj)
			: TimelineAudioFeatureFillSupport.normalizeAudioPath(path);
		boolean explicit = explicitObj instanceof Boolean b && b
			|| "true".equalsIgnoreCase(String.valueOf(explicitObj));

		AudioAsset asset = resolveBoundAsset(assetId, key);
		if (asset == null && path != null && explicit) {
			asset = ensureAssetForExplicitPath(path);
		}
		timeline.setMetadata("audioRootClipId", clipId);
		timeline.setMetadata("awaitingAnalyzedBeatmap", null);
		if (asset != null) {
			bindMainAudio(timeline, asset, path != null ? path : asset.getPath().toString(), clipId, explicit);
		} else if (path != null) {
			timeline.setMetadata("audioPath", path);
			timeline.setMetadata("audioAssetId", null);
			timeline.setMetadata(
				AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA,
				explicit ? Boolean.TRUE : null
			);
		} else {
			timeline.setMetadata("audioPath", null);
			timeline.setMetadata("audioAssetId", null);
			timeline.setMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA, null);
		}
	}

	/**
	 * After project load: rebuild runtime asset IDs and path aliases from persisted paths
	 * using the owning project directory and {@link AudioPathPolicy#resolveEmbedded}.
	 * Does not restore explicit-import privileges from disk.
	 * <p>
	 * Also migrates legacy projects that have {@code audioPath} but no audio-track clips
	 * (unless {@link #AUDIO_CLIPS_USER_CLEARED_METADATA} is set).
	 */
	public static void rebuildRuntimeBindings(@Nullable Timeline timeline, @Nullable Path projectRoot) {
		if (timeline == null) return;
		if (projectRoot == null) {
			clearRuntimeAssetIds(timeline);
			return;
		}
		Object mainPathObj = timeline.getMetadata("audioPath");
		String mainPath = mainPathObj != null ? String.valueOf(mainPathObj) : null;
		if (mainPath != null && !mainPath.isBlank()) {
			AudioAsset main = ensureAssetForEmbeddedPath(mainPath, projectRoot);
			if (main != null) {
				ensureLegacyRootAudioClip(timeline, main, mainPath, false);
				Object rootClip = timeline.getMetadata("audioRootClipId");
				String rootClipId = rootClip != null ? String.valueOf(rootClip) : null;
				bindMainAudio(timeline, main, mainPath, rootClipId, false);
			} else {
				timeline.setMetadata("audioAssetId", null);
			}
		} else {
			timeline.setMetadata("audioAssetId", null);
		}
		timeline.setMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA, null);

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return;
		for (Clip clip : audioTrack.getClips()) {
			if (clip == null) continue;
			String clipId = clip.getId();
			Object pathObj = timeline.getMetadata("clipAudioPath_" + clipId);
			if (pathObj == null) {
				timeline.setMetadata("clipAudioAssetId_" + clipId, null);
				timeline.setMetadata("clipAudioPathExplicitImport_" + clipId, null);
				continue;
			}
			String path = String.valueOf(pathObj);
			AudioAsset asset = ensureAssetForEmbeddedPath(path, projectRoot);
			if (asset != null) {
				bindClipAudio(timeline, clipId, asset, path, false);
			} else {
				timeline.setMetadata("clipAudioAssetId_" + clipId, null);
			}
			timeline.setMetadata("clipAudioPathExplicitImport_" + clipId, null);
		}
	}

	/** True when the user intentionally cleared audio clips (do not auto-migrate). */
	public static boolean isAudioClipsUserCleared(@Nullable Timeline timeline) {
		if (timeline == null) return false;
		Object raw = timeline.getMetadata(AUDIO_CLIPS_USER_CLEARED_METADATA);
		return raw instanceof Boolean b && b
			|| "true".equalsIgnoreCase(String.valueOf(raw));
	}

	public static void markAudioClipsUserCleared(@Nullable Timeline timeline) {
		if (timeline == null) return;
		timeline.setMetadata(AUDIO_CLIPS_USER_CLEARED_METADATA, Boolean.TRUE);
	}

	public static void clearAudioClipsUserCleared(@Nullable Timeline timeline) {
		if (timeline == null) return;
		timeline.setMetadata(AUDIO_CLIPS_USER_CLEARED_METADATA, null);
	}

	/**
	 * Whether legacy migration / compile synthesis should create a root schedule:
	 * {@code audioPath} present, audio track empty, user did not clear clips.
	 */
	public static boolean needsLegacyRootAudioClip(@Nullable Timeline timeline) {
		if (timeline == null || isAudioClipsUserCleared(timeline)) return false;
		Object pathObj = timeline.getMetadata("audioPath");
		String path = pathObj != null ? String.valueOf(pathObj).trim() : "";
		if (path.isBlank()) return false;
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		return audioTrack == null || audioTrack.getClips().isEmpty();
	}

	/**
	 * Ensure a formal root audio clip exists for {@code audioPath}.
	 * Used by manual import and legacy project open. Clears {@link #AUDIO_CLIPS_USER_CLEARED_METADATA}.
	 *
	 * @return the root clip, or null when creation was skipped / failed
	 */
	public static @Nullable Clip ensureMainAudioClip(
		@Nullable Timeline timeline,
		@Nullable AudioAsset asset,
		@Nullable String rawPath,
		boolean explicitImport
	) {
		if (timeline == null || asset == null) return null;
		String path = rawPath != null && !rawPath.isBlank()
			? rawPath.trim()
			: (asset.getPath() != null ? asset.getPath().toString() : null);
		if (path == null || path.isBlank()) return null;
		clearAudioClipsUserCleared(timeline);
		double mediaDuration = asset.getDurationSeconds() > 0
			? asset.getDurationSeconds()
			: Math.max(0.1, timeline.getDurationSeconds());
		Clip created = ensureLegacyRootAudioClip(timeline, asset, path, explicitImport, mediaDuration);
		if (created != null) {
			bindMainAudio(timeline, asset, path, created.getId(), explicitImport);
			return created;
		}
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return null;
		Object rootIdObj = timeline.getMetadata("audioRootClipId");
		if (rootIdObj != null) {
			Clip root = audioTrack.getClip(String.valueOf(rootIdObj));
			if (root != null) {
				clampRootClipToMedia(timeline, root, mediaDuration);
				bindClipAudio(timeline, root.getId(), asset, path, explicitImport);
				bindMainAudio(timeline, asset, path, root.getId(), explicitImport);
				return root;
			}
		}
		if (!audioTrack.getClips().isEmpty()) {
			Clip first = audioTrack.getClips().getFirst();
			if (first != null) {
				// Multi-clip edits: rebind path only; do not wipe sibling clips (BB-388).
				if (audioTrack.getClips().size() == 1) {
					clampRootClipToMedia(timeline, first, mediaDuration);
				}
				bindClipAudio(timeline, first.getId(), asset, path, explicitImport);
				bindMainAudio(timeline, asset, path, first.getId(), explicitImport);
				return first;
			}
		}
		return null;
	}

	/**
	 * Create a root clip spanning media length when {@link #needsLegacyRootAudioClip(Timeline)}.
	 * No-op when clips already exist or the user cleared them.
	 */
	public static @Nullable Clip ensureLegacyRootAudioClip(
		@Nullable Timeline timeline,
		@Nullable AudioAsset asset,
		@Nullable String rawPath,
		boolean explicitImport
	) {
		double mediaHint = asset != null && asset.getDurationSeconds() > 0
			? asset.getDurationSeconds()
			: -1;
		return ensureLegacyRootAudioClip(timeline, asset, rawPath, explicitImport, mediaHint);
	}

	/**
	 * @param mediaDurationSeconds media length when known (&gt;0); otherwise falls back carefully
	 */
	public static @Nullable Clip ensureLegacyRootAudioClip(
		@Nullable Timeline timeline,
		@Nullable AudioAsset asset,
		@Nullable String rawPath,
		boolean explicitImport,
		double mediaDurationSeconds
	) {
		if (!needsLegacyRootAudioClip(timeline) || timeline == null) return null;
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return null;
		String path = rawPath != null ? rawPath.trim() : "";
		if (path.isBlank()) {
			Object pathObj = timeline.getMetadata("audioPath");
			path = pathObj != null ? String.valueOf(pathObj).trim() : "";
		}
		if (path.isBlank()) return null;

		// BB-388: clip schedule follows media length, not the whole project duration.
		double media = mediaDurationSeconds > 0
			? mediaDurationSeconds
			: (asset != null && asset.getDurationSeconds() > 0
				? asset.getDurationSeconds()
				: Math.max(0.1, timeline.getDurationSeconds()));
		double clipDuration = Math.max(0.1, media);
		Clip rootClip = com.beatblock.timeline.TimelineOperations.addClip(audioTrack, 0.0, clipDuration);
		if (rootClip == null) return null;
		timeline.setDurationSeconds(Math.max(timeline.getDurationSeconds(), clipDuration));
		timeline.setMetadata(
			CLIP_AUDIO_SOURCE_START_PREFIX + rootClip.getId(),
			0.0
		);
		if (asset != null) {
			String label = null;
			if (asset.getPath() != null) {
				label = asset.getPath().getFileName().toString();
				int dot = label.lastIndexOf('.');
				if (dot > 0) label = label.substring(0, dot);
			}
			if (label != null && !label.isBlank()) {
				timeline.setMetadata("clipLabel_" + rootClip.getId(), label);
			}
			bindClipAudio(timeline, rootClip.getId(), asset, path, explicitImport);
			bindMainAudio(timeline, asset, path, rootClip.getId(), explicitImport);
		} else {
			timeline.setMetadata("clipAudioPath_" + rootClip.getId(), path);
			timeline.setMetadata("audioRootClipId", rootClip.getId());
			timeline.setMetadata("audioPath", path);
			timeline.setMetadata(
				AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA,
				explicitImport ? Boolean.TRUE : null
			);
			timeline.setMetadata(
				"clipAudioPathExplicitImport_" + rootClip.getId(),
				explicitImport ? Boolean.TRUE : null
			);
		}
		return rootClip;
	}

	/** Shrink/grow a single root clip's timeline window to the media length (BB-388). */
	private static void clampRootClipToMedia(
		@Nullable Timeline timeline,
		@Nullable Clip root,
		double mediaDurationSeconds
	) {
		if (timeline == null || root == null || !(mediaDurationSeconds > 0)) return;
		double end = root.getStartTimeSeconds() + mediaDurationSeconds;
		root.setEndTimeSeconds(end);
		timeline.setDurationSeconds(Math.max(timeline.getDurationSeconds(), end));
	}

	/**
	 * Resolve project containment root from timeline metadata (same rules as GlobalTrackCompiler).
	 */
	public static @Nullable Path resolveProjectRoot(@Nullable Timeline timeline) {
		if (timeline == null) return null;
		Object root = timeline.getMetadata(AudioPathPolicy.PROJECT_AUDIO_ROOT_METADATA);
		if (root instanceof String value && !value.isBlank()) {
			try {
				return Path.of(value.trim()).toAbsolutePath().normalize();
			} catch (RuntimeException ignored) {
				return null;
			}
		}
		Object projectPath = timeline.getMetadata("projectPath");
		if (projectPath instanceof String value && !value.isBlank()) {
			try {
				Path path = Path.of(value).toAbsolutePath().normalize();
				Path parent = path.getParent();
				if (parent != null && value.toLowerCase().endsWith(".osc")) {
					return parent;
				}
				// projectPath may already be a directory in some tests
				if (java.nio.file.Files.isDirectory(path)) {
					return path;
				}
				return parent;
			} catch (RuntimeException ignored) {
				return null;
			}
		}
		return null;
	}

	/**
	 * Check whether an audio path exists using {@link AudioPathPolicy} (never bare relative Path.of).
	 */
	public static boolean audioFileExists(
		@Nullable String rawPath,
		@Nullable Path projectRoot,
		boolean explicitImport
	) {
		if (rawPath == null || rawPath.isBlank()) return false;
		try {
			if (explicitImport) {
				Path resolved = AudioPathPolicy.resolveImport(rawPath);
				return java.nio.file.Files.isRegularFile(resolved);
			}
			if (projectRoot != null) {
				Path resolved = AudioPathPolicy.resolveEmbedded(rawPath, projectRoot);
				return java.nio.file.Files.isRegularFile(resolved);
			}
			Path parsed = AudioPathPolicy.parseLocalPath(rawPath);
			Path absolute = parsed.toAbsolutePath().normalize();
			return absolute.isAbsolute() && java.nio.file.Files.isRegularFile(absolute);
		} catch (Exception ignored) {
			return false;
		}
	}

	public static boolean isExplicitMainImport(@Nullable Timeline timeline) {
		if (timeline == null) return false;
		Object explicit = timeline.getMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA);
		return explicit instanceof Boolean b && b
			|| "true".equalsIgnoreCase(String.valueOf(explicit));
	}

	public static void copyClipAudioMetadata(
		@Nullable Timeline timeline,
		@Nullable String fromClipId,
		@Nullable String toClipId
	) {
		if (timeline == null || fromClipId == null || toClipId == null) return;
		if (fromClipId.isBlank() || toClipId.isBlank() || fromClipId.equals(toClipId)) return;
		for (String prefix : clipAudioPrefixes()) {
			Object value = timeline.getMetadata(prefix + fromClipId);
			timeline.setMetadata(prefix + toClipId, value);
		}
	}

	public static void clearClipAudioMetadata(@Nullable Timeline timeline, @Nullable String clipId) {
		if (timeline == null || clipId == null || clipId.isBlank()) return;
		for (String prefix : clipAudioPrefixes()) {
			timeline.setMetadata(prefix + clipId, null);
		}
	}

		public static List<String> clipAudioPrefixes() {
		List<String> prefixes = new ArrayList<>(6);
		prefixes.add("clipLabel_");
		prefixes.add("clipAudioPath_");
		prefixes.add("clipAudioKey_");
		prefixes.add("clipAudioAssetId_");
		prefixes.add("clipAudioPathExplicitImport_");
		prefixes.add(CLIP_AUDIO_SOURCE_START_PREFIX);
		return prefixes;
	}

	private static void clearRuntimeAssetIds(@Nullable Timeline timeline) {
		if (timeline == null) return;
		timeline.setMetadata("audioAssetId", null);
		timeline.setMetadata(AudioPathPolicy.EXPLICIT_AUDIO_IMPORT_METADATA, null);
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		if (audioTrack == null) return;
		for (Clip clip : audioTrack.getClips()) {
			if (clip == null) continue;
			timeline.setMetadata("clipAudioAssetId_" + clip.getId(), null);
			timeline.setMetadata("clipAudioPathExplicitImport_" + clip.getId(), null);
		}
	}

	private static void registerAliases(@Nullable AudioAsset asset, @Nullable String rawPath) {
		if (asset == null || rawPath == null || rawPath.isBlank()) return;
		String normalized = TimelineAudioFeatureFillSupport.normalizeAudioPath(rawPath);
		if (normalized != null) {
			AudioAssetManager.getInstance().registerPathAlias(asset, normalized);
		}
	}

	/** Explicit user import path (edit-time); may live outside the project. */
	private static @Nullable AudioAsset ensureAssetForExplicitPath(@Nullable String rawPath) {
		if (rawPath == null || rawPath.isBlank()) return null;
		String key = TimelineAudioFeatureFillSupport.normalizeAudioPath(rawPath);
		AudioAsset existing = TimelineAudioFeatureFillSupport.findAssetByAudioKey(key);
		if (existing != null) return existing;
		return AudioAssetManager.getInstance().addFromPath(rawPath);
	}

	/** Project-load path: must pass {@link AudioPathPolicy#resolveEmbedded}. */
	private static @Nullable AudioAsset ensureAssetForEmbeddedPath(
		@Nullable String rawPath,
		@Nullable Path projectRoot
	) {
		if (rawPath == null || rawPath.isBlank() || projectRoot == null) return null;
		try {
			Path resolved = AudioPathPolicy.resolveEmbedded(rawPath, projectRoot);
				String resolvedKey = TimelineAudioFeatureFillSupport.normalizeAudioPath(resolved.toString());
				AudioAsset existing = TimelineAudioFeatureFillSupport.findAssetByAudioKey(resolvedKey);
				if (existing != null) {
					registerAliases(existing, rawPath);
					return existing;
				}
				// Only reuse assets hit by the resolved real path — never rawKey fallback.
				return AudioAssetManager.getInstance().addFromEmbeddedPath(rawPath, projectRoot);
		} catch (Exception ex) {
			return null;
		}
	}
}
