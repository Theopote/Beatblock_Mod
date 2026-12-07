package com.beatblock.timeline.playback;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import org.jspecify.annotations.Nullable;

/**
 * Lightweight compile-input revisions for snapshot freshness.
 * Not a content fingerprint — counters / cheap folds only, safe each preview tick.
 */
public record CompileDependencyStamp(
	String projectId,
	long documentRevision,
	long stageObjectRevision,
	long buildLayerRevision,
	long presetCatalogRevision,
	long audioBindingRevision,
	int compilerVersion
) {
	public CompileDependencyStamp {
		projectId = projectId != null ? projectId : "";
	}

	public static CompileDependencyStamp unknown() {
		return new CompileDependencyStamp("", -1, -1, -1, -1, -1, 0);
	}

	public static CompileDependencyStamp capture(
		@Nullable Timeline document,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layerManager,
		int compilerVersion
	) {
		if (document == null) {
			return unknown();
		}
		Object projectRaw = document.getMetadata("projectId");
		String projectId = projectRaw != null ? String.valueOf(projectRaw) : "";
		long stageRev = 0L;
		long presetRev = 0L;
		if (engine != null) {
			if (engine.getStageObjectSystem() != null) {
				stageRev = engine.getStageObjectSystem().getContentRevision();
			}
			if (engine.getAnimationLibrary() != null) {
				presetRev = engine.getAnimationLibrary().getCatalogRevision();
			}
		}
		long layerRev = layerManager != null ? layerManager.getContentRevision() : 0L;
		return new CompileDependencyStamp(
			projectId,
			document.getDocumentGeneration(),
			stageRev,
			layerRev,
			presetRev,
			audioBindingRevision(document),
			compilerVersion
		);
	}

	/** Cheap fold of audio clip schedule — not SHA-256 of the whole project. */
	public static long audioBindingRevision(@Nullable Timeline document) {
		if (document == null) {
			return 1L;
		}
		long h = 1L;
		for (CompiledAudioClip clip : GlobalTrackCompiler.compileAudioClips(document)) {
			String clipId = clip.clipId();
			String path = clip.path();
			String assetId = clip.assetId();
			h = 31L * h + (clipId != null ? clipId.hashCode() : 0);
			h = 31L * h + (path != null ? path.hashCode() : 0);
			h = 31L * h + (assetId != null ? assetId.hashCode() : 0);
			h = 31L * h + Double.doubleToLongBits(clip.timelineStartSeconds());
			h = 31L * h + Double.doubleToLongBits(clip.timelineEndSeconds());
			h = 31L * h + Double.doubleToLongBits(clip.sourceStartSeconds());
			h = 31L * h + Double.doubleToLongBits(clip.sourceEndSeconds());
			h = 31L * h + (clip.explicitImport() ? 1 : 0);
			String root = clip.containmentRoot();
			h = 31L * h + (root != null ? root.hashCode() : 0);
		}
		return h;
	}

	public boolean matches(@Nullable CompileDependencyStamp other) {
		return other != null
			&& compilerVersion == other.compilerVersion
			&& documentRevision == other.documentRevision
			&& stageObjectRevision == other.stageObjectRevision
			&& buildLayerRevision == other.buildLayerRevision
			&& presetCatalogRevision == other.presetCatalogRevision
			&& audioBindingRevision == other.audioBindingRevision
			&& projectId.equals(other.projectId);
	}
}
