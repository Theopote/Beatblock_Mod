package com.beatblock.timeline.project;

import com.beatblock.BeatBlock;
import com.beatblock.timeline.MarkerEditState;
import com.beatblock.timeline.MarkerOrigin;
import com.beatblock.timeline.MarkerType;
import com.beatblock.engine.StageObjectPersistence;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerBindingSupport;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.BuildLayerPersistence;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.project.migration.OscProjectMigration;
import com.beatblock.timeline.project.migration.OscSchemaVersions;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.util.BoundedJsonReader;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * .osc 项目文件读写。
 *
 * <p>存储项目身份、时间线基础信息、animationTracks（含音频轨 clips）、
 * clipMetadata（音频片段标签/路径等）、建造图层与编舞计划。
 * <p>
 * Transactional open uses {@link #readRoot(Path)} then {@link #applyRoot} on a scratch
 * document before committing to the live Timeline / BuildLayerManager.
 */
public final class OscProjectStore {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private OscProjectStore() {}

	public static void save(Path filePath, Timeline timeline) throws IOException {
		save(filePath, timeline, null);
	}

	public static void save(Path filePath, Timeline timeline, @Nullable BuildLayerManager layerManager) throws IOException {
		if (filePath == null) throw new IOException("保存失败：文件路径为空");
		if (timeline == null) throw new IOException("保存失败：Timeline 为空");

		Path abs = filePath.toAbsolutePath().normalize();
		Path parent = abs.getParent();
		if (parent != null) Files.createDirectories(parent);

		String projectId = stringMeta(timeline, "projectId");
		if (projectId.isBlank()) projectId = UUID.randomUUID().toString();

		JsonObject root = toRoot(timeline, layerManager, abs.toString(), projectId);
		writeAtomically(abs, GSON.toJson(root));

		// 回写到 timeline，确保后续 UI 隔离键稳定。
		timeline.setMetadata("projectId", projectId);
		timeline.setMetadata("projectPath", abs.toString());
		String audioPath = stringMeta(timeline, "audioPath");
		if (!audioPath.isBlank()) timeline.setMetadata("audioPath", audioPath);
	}

	/**
	 * Serialize the live document to a JSON root (deep-copyable via {@link #copyRoot}).
	 * Used for in-memory backup before commit and for Save.
	 */
	public static JsonObject toRoot(
		Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		@Nullable String projectPathOverride,
		@Nullable String projectIdOverride
	) {
		if (timeline == null) {
			throw new IllegalArgumentException("timeline must not be null");
		}
		String projectId = projectIdOverride != null && !projectIdOverride.isBlank()
			? projectIdOverride
			: stringMeta(timeline, "projectId");
		if (projectId.isBlank()) projectId = UUID.randomUUID().toString();
		String projectPath = projectPathOverride != null
			? projectPathOverride
			: stringMeta(timeline, "projectPath");
		String audioPath = stringMeta(timeline, "audioPath");

		JsonObject root = new JsonObject();
		root.addProperty("format", OscSchemaVersions.FORMAT);
		root.addProperty("schemaVersion", OscSchemaVersions.CURRENT);
		root.addProperty("projectId", projectId);
		root.addProperty("projectPath", projectPath);
		root.addProperty("timelineName", timeline.getName());
		root.addProperty("audioPath", audioPath);
		root.addProperty("durationSeconds", timeline.getDurationSeconds());
		root.addProperty("bpm", timeline.getBpm());
		JsonArray markers = new JsonArray();
		for (TimelineMarker marker : timeline.getMarkers()) {
			if (marker == null) continue;
			JsonObject markerObj = new JsonObject();
			markerObj.addProperty("id", marker.getId());
			markerObj.addProperty("timeSeconds", marker.getTimeSeconds());
			markerObj.addProperty("name", marker.getName());
			markerObj.addProperty("type", marker.getType().name());
			markerObj.addProperty("origin", marker.getOrigin().name());
			markerObj.addProperty("editState", marker.getEditState().name());
			markers.add(markerObj);
		}
		root.add("markers", markers);
		if (layerManager != null) {
			root.add("buildLayers", BuildLayerPersistence.toJsonV5(layerManager));
			root.add("buildLayerGroups", BuildLayerPersistence.groupsToJson(layerManager));
			JsonArray stageObjects = StageObjectPersistence.toJsonAll(
				layerManager.getStageObjectSystem(), layerManager);
			if (!stageObjects.isEmpty()) {
				root.add("stageObjects", stageObjects);
			}
		}
		root.add("animationTracks", TimelineAnimationPersistence.toJson(timeline));
		JsonObject clipMetadata = TimelineClipMetadataPersistence.toJson(timeline);
		if (clipMetadata != null) {
			root.add("clipMetadata", clipMetadata);
		}
		JsonObject choreography = ChoreographyPlanPersistence.toJson(timeline);
		if (choreography != null) root.add("choreography", choreography);
		Object phraseTraces = timeline.getMetadata(
			com.beatblock.automap.choreography.PhraseCompileTraceStore.METADATA_KEY);
		if (phraseTraces != null) {
			String json = String.valueOf(phraseTraces).trim();
			if (!json.isEmpty() && !"null".equals(json)) {
				root.addProperty(
					com.beatblock.automap.choreography.PhraseCompileTraceStore.METADATA_KEY, json);
			}
		}
		return root;
	}

	/** Deep-copy a JSON root for backup / candidate reuse. */
	public static JsonObject copyRoot(JsonObject root) {
		BoundedJsonReader.validateTree(root, BoundedJsonReader.OSC_LIMITS);
		return root.deepCopy();
	}

	/** Read + migrate .osc without mutating any live document. */
	public static JsonObject readRoot(Path filePath) throws IOException {
		if (filePath == null) throw new IOException("打开失败：文件路径为空");
		Path abs = filePath.toAbsolutePath().normalize();
		try {
			return OscProjectMigration.migrateToCurrent(BoundedJsonReader.readObject(abs, BoundedJsonReader.OSC_LIMITS));
		} catch (RuntimeException ex) {
			throw new IOException("打开失败：无效的工程文件 " + abs + ": " + ex.getMessage(), ex);
		}
	}

	/**
	 * Apply a migrated root into Timeline / BuildLayerManager (mutates targets).
	 * Callers that need transactional open must apply to scratch first.
	 */
	public static LoadedProject applyRoot(
		JsonObject root,
		@Nullable BuildLayerManager layerManager,
		@Nullable Timeline timeline
	) throws IOException {
		if (root == null) throw new IOException("打开失败：工程内容为空");
		try {
			BoundedJsonReader.validateTree(root, BoundedJsonReader.OSC_LIMITS);
		} catch (BoundedJsonReader.JsonLimitException ex) {
			throw new IOException("打开失败：工程内容超出安全限制: " + ex.getMessage(), ex);
		}

		String projectId = getString(root, "projectId", "");
		if (projectId.isBlank()) projectId = UUID.randomUUID().toString();

		String projectPath = getString(root, "projectPath", "");
		String timelineName = getString(root, "timelineName", "");
		String audioPath = getString(root, "audioPath", "");
		double durationSeconds = getDouble(root, "durationSeconds", 0.0);
		double bpm = getDouble(root, "bpm", 0.0);
		List<TimelineMarker> markers = parseMarkers(root);
		StageObjectSystem stageObjectSystem = layerManager != null
			? layerManager.getStageObjectSystem() : null;
		if (layerManager != null) {
			layerManager.purgeAllLayers();
		}
		if (stageObjectSystem != null) {
			JsonArray stageObjects = root.has("stageObjects") && root.get("stageObjects").isJsonArray()
				? root.getAsJsonArray("stageObjects")
				: null;
			StageObjectPersistence.loadAllInto(stageObjectSystem, stageObjects);
		}
		if (layerManager != null) {
			JsonArray groupsArr = root.has("buildLayerGroups") && root.get("buildLayerGroups").isJsonArray()
				? root.getAsJsonArray("buildLayerGroups")
				: null;
			JsonArray layersArr = root.has("buildLayers") && root.get("buildLayers").isJsonArray()
				? root.getAsJsonArray("buildLayers")
				: new JsonArray();
			BuildLayerPersistence.loadIntoPreservingStageObjects(
				layerManager, layersArr, groupsArr, stageObjectSystem);
		}
		java.util.ArrayList<BuildLayerBindingSupport.BindingIssue> bindingIssues =
			new java.util.ArrayList<>();
		if (timeline != null) {
			timeline.setName(timelineName);
			timeline.setDurationSeconds(durationSeconds);
			timeline.setMetadata("projectId", projectId);
			timeline.setMetadata("projectPath", projectPath.isBlank() ? null : projectPath);
			timeline.setMetadata("audioPath", audioPath.isBlank() ? null : audioPath);
			timeline.setMetadata("bpm", bpm > 0 ? bpm : null);
			timeline.clearMarkers();
			markers.forEach(timeline::addMarker);
			JsonArray animationTracks = root.has("animationTracks") && root.get("animationTracks").isJsonArray()
				? root.getAsJsonArray("animationTracks")
				: null;
			TimelineAnimationPersistence.loadInto(timeline, animationTracks);
			// Missing, null, and empty persisted sections all replace (and therefore clear) live state.
			TimelineClipMetadataPersistence.loadInto(timeline, root.get("clipMetadata"));
			// Clear runtime-only asset IDs without registering into AudioAssetManager.
			// ProjectSessionController rebuilds bindings after the owning project root is known.
			TimelineAudioBindingSupport.rebuildRuntimeBindings(timeline, null);
			ChoreographyPlanPersistence.loadInto(timeline, root.get("choreography"));
			String tracesKey = com.beatblock.automap.choreography.PhraseCompileTraceStore.METADATA_KEY;
			if (root.has(tracesKey) && root.get(tracesKey).isJsonPrimitive()) {
				timeline.setMetadata(tracesKey, root.get(tracesKey).getAsString());
			} else {
				timeline.setMetadata(tracesKey, null);
			}
			if (layerManager != null) {
				BuildLayerBindingSupport.reconcileBindings(layerManager, timeline, true, bindingIssues);
			}
		} else if (layerManager != null) {
			BuildLayerBindingSupport.reconcileBindings(layerManager, null, true, bindingIssues);
		}

		ProjectTargetIntegrityValidator.Report targetIntegrity =
			ProjectTargetIntegrityValidator.validate(timeline, stageObjectSystem, bindingIssues);
		return new LoadedProject(projectId, projectPath, timelineName, audioPath, markers, targetIntegrity);
	}

	/**
	 * Write {@code content} to {@code target} via a unique sibling temp file, then replace.
	 * Prefers {@link StandardCopyOption#ATOMIC_MOVE}; falls back when the filesystem rejects it.
	 * Temp files are always cleaned up on failure (and no longer exist after a successful move).
	 */
	static void writeAtomically(Path target, String content) throws IOException {
		if (target == null) throw new IOException("保存失败：目标路径为空");
		Path abs = target.toAbsolutePath().normalize();
		Path parent = abs.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}

		Path fileNamePath = abs.getFileName();
		String fileName = fileNamePath != null ? fileNamePath.toString() : "project.osc";
		Path temp = null;
		try {
			temp = parent != null
				? Files.createTempFile(parent, fileName + ".", ".tmp")
				: Files.createTempFile(fileName + ".", ".tmp");
			Files.writeString(temp, content, StandardCharsets.UTF_8);
			moveReplacing(temp, abs);
			temp = null;
		} finally {
			if (temp != null) {
				try {
					Files.deleteIfExists(temp);
				} catch (IOException ignored) {
					// 清理失败不应掩盖主异常
				}
			}
		}
	}

	/** Prefer atomic replace; fall back when the filesystem cannot do ATOMIC_MOVE. */
	static void moveReplacing(Path source, Path target) throws IOException {
		try {
			Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException ignored) {
			Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	public static LoadedProject load(Path filePath) throws IOException {
		return load(filePath, null);
	}

	public static LoadedProject load(Path filePath, @Nullable BuildLayerManager layerManager) throws IOException {
		return load(filePath, layerManager, null);
	}

	public static LoadedProject load(Path filePath, @Nullable BuildLayerManager layerManager, @Nullable Timeline timeline) throws IOException {
		JsonObject root = readRoot(filePath);
		Path abs = filePath.toAbsolutePath().normalize();
		if (getString(root, "projectPath", "").isBlank()) {
			root.addProperty("projectPath", abs.toString());
		}
		return applyRoot(root, layerManager, timeline);
	}

	private static List<TimelineMarker> parseMarkers(JsonObject root) {
		List<TimelineMarker> markers = new ArrayList<>();
		if (root == null || !root.has("markers") || root.get("markers").isJsonNull()) return markers;
		if (!root.get("markers").isJsonArray()) {
			BeatBlock.LOGGER.warn("Invalid markers section in .osc project, expected an array");
			return markers;
		}
		JsonArray arr = root.getAsJsonArray("markers");
		for (int i = 0; i < arr.size(); i++) {
			try {
				JsonObject obj = arr.get(i).getAsJsonObject();
				String id = getString(obj, "id", "");
				double timeSeconds = obj.has("timeSeconds") ? obj.get("timeSeconds").getAsDouble() : 0;
				if (!Double.isFinite(timeSeconds)) {
					throw new IllegalArgumentException("marker timeSeconds must be finite");
				}
				String name = getString(obj, "name", "");
				MarkerType type = MarkerType.fromName(getString(obj, "type", "GENERIC"));
				MarkerOrigin origin = MarkerOrigin.fromValue(getString(obj, "origin", ""));
				MarkerEditState editState = obj.has("editState")
					? MarkerEditState.fromValue(getString(obj, "editState", ""))
					: (origin.isSystemProduced() ? MarkerEditState.GENERATED : MarkerEditState.USER_EDITED);
				if (!obj.has("origin") || getString(obj, "origin", "").isBlank()) {
					origin = MarkerOrigin.MANUAL;
					editState = MarkerEditState.USER_EDITED;
				}
				markers.add(new TimelineMarker(id, timeSeconds, name, type, origin, editState));
			} catch (RuntimeException e) {
				BeatBlock.LOGGER.warn("Failed to parse marker at index {} from .osc project, skipping entry", i, e);
			}
		}
		markers.sort(java.util.Comparator.comparingDouble(TimelineMarker::getTimeSeconds));
		return markers;
	}

	private static double getDouble(JsonObject obj, String key, double def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		try {
			double value = obj.get(key).getAsDouble();
			return Double.isFinite(value) ? value : def;
		} catch (RuntimeException e) {
			BeatBlock.LOGGER.debug("Invalid double for key '{}', using default {}", key, def, e);
			return def;
		}
	}

	private static String getString(JsonObject obj, String key, String def) {
		if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
		try {
			return obj.get(key).getAsString();
		} catch (RuntimeException e) {
			BeatBlock.LOGGER.debug("Invalid string for key '{}', using default", key, e);
			return def;
		}
	}

	private static String stringMeta(Timeline timeline, String key) {
		Object v = timeline.getMetadata(key);
		if (v == null) return "";
		String s = String.valueOf(v);
		return s.trim();
	}

	public static final class LoadedProject {
		private final String projectId;
		private final String projectPath;
		private final String timelineName;
		private final String audioPath;
		private final List<TimelineMarker> markers;
		private final ProjectTargetIntegrityValidator.Report targetIntegrity;

		public LoadedProject(
			String projectId,
			String projectPath,
			String timelineName,
			String audioPath,
			List<TimelineMarker> markers
		) {
			this(projectId, projectPath, timelineName, audioPath, markers, ProjectTargetIntegrityValidator.Report.clean());
		}

		public LoadedProject(
			String projectId,
			String projectPath,
			String timelineName,
			String audioPath,
			List<TimelineMarker> markers,
			ProjectTargetIntegrityValidator.Report targetIntegrity
		) {
			this.projectId = projectId == null ? "" : projectId;
			this.projectPath = projectPath == null ? "" : projectPath;
			this.timelineName = timelineName == null ? "" : timelineName;
			this.audioPath = audioPath == null ? "" : audioPath;
			this.markers = markers != null ? List.copyOf(markers) : List.of();
			this.targetIntegrity = targetIntegrity != null
				? targetIntegrity : ProjectTargetIntegrityValidator.Report.clean();
		}

		public String getProjectId() { return projectId; }
		public String getProjectPath() { return projectPath; }
		public String getTimelineName() { return timelineName; }
		public String getAudioPath() { return audioPath; }
		public List<TimelineMarker> getMarkers() { return markers; }
		public ProjectTargetIntegrityValidator.Report getTargetIntegrity() { return targetIntegrity; }
		public boolean hasBrokenReferences() { return targetIntegrity.hasBrokenReferences(); }
		public boolean hasBindingIssues() { return targetIntegrity.hasBindingIssues(); }
	}
}
