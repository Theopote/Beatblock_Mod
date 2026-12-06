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

	private TimelineAudioBindingSupport() {}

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

	static List<String> clipAudioPrefixes() {
		List<String> prefixes = new ArrayList<>(5);
		prefixes.add("clipLabel_");
		prefixes.add("clipAudioPath_");
		prefixes.add("clipAudioKey_");
		prefixes.add("clipAudioAssetId_");
		prefixes.add("clipAudioPathExplicitImport_");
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
			String rawKey = TimelineAudioFeatureFillSupport.normalizeAudioPath(rawPath);
			existing = TimelineAudioFeatureFillSupport.findAssetByAudioKey(rawKey);
			if (existing != null) {
				registerAliases(existing, rawPath);
				registerAliases(existing, resolved.toString());
				return existing;
			}
			return AudioAssetManager.getInstance().addFromEmbeddedPath(rawPath, projectRoot);
		} catch (Exception ex) {
			return null;
		}
	}
}
