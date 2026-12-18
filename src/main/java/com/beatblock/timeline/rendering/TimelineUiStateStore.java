package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 时间线 UI 状态存储：保存/恢复轨道列表状态（折叠、名称、宽度等）。
 *
 * 存储路径：config/beatblock/ui.json
 */
public final class TimelineUiStateStore {

	private static final Logger LOGGER = LoggerFactory.getLogger("beatblock-timeline-ui-state");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final long SAVE_DEBOUNCE_MS = 350L;
	private static final String PROJECT_KEY_DEFAULT = "default";

	private final Path filePath;
	private int lastStateHash = Integer.MIN_VALUE;
	/** Hash last successfully written for {@link #currentProjectKey} (EE-212). */
	private int lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
	private long lastChangeAtMs = 0L;
	private boolean dirty;
	private String currentProjectKey = PROJECT_KEY_DEFAULT;

	public TimelineUiStateStore() {
		Path configRoot = FabricLoader.getInstance().getConfigDir();
		this.filePath = configRoot.resolve("beatblock").resolve("ui.json");
	}

	/** Tests only: isolated ui.json path. */
	TimelineUiStateStore(Path filePath) {
		this.filePath = filePath;
	}

	/** 初始化时读取并恢复状态。 */
	public void loadTrackListState(Timeline timeline, TimelineTrackListState state) {
		if (state == null) return;
		state.cancelEditingSession();
		currentProjectKey = resolveProjectKey(timeline);
		loadStateForProjectKey(state, currentProjectKey);

		lastStateHash = hashState(state);
		lastSuccessfullyPersistedHash = lastStateHash;
		dirty = false;
	}

	/**
	 * 每帧调用：检测状态变化并在防抖窗口后写盘。
	 */
	public void syncAndFlush(Timeline timeline, TimelineTrackListState state) {
		if (state == null) return;
		String key = resolveProjectKey(timeline);
		if (!key.equals(currentProjectKey)) {
			persistOutgoingProjectState(state);
			state.cancelEditingSession();
			currentProjectKey = key;
			loadStateForProjectKey(state, currentProjectKey);
			lastStateHash = hashState(state);
			lastSuccessfullyPersistedHash = lastStateHash;
			dirty = false;
		}
		int hash = hashState(state);
		long now = System.currentTimeMillis();
		if (hash != lastStateHash) {
			lastStateHash = hash;
			lastChangeAtMs = now;
			dirty = true;
		}
		if (needsPersist(hash) && now - lastChangeAtMs >= SAVE_DEBOUNCE_MS) {
			tryPersistCurrentProject(state, hash);
		}
	}

	private boolean needsPersist(int currentHash) {
		return dirty || currentHash != lastSuccessfullyPersistedHash;
	}

	private void persistOutgoingProjectState(TimelineTrackListState state) {
		int hash = hashState(state);
		if (!needsPersist(hash)) {
			return;
		}
		if (writeStateToProjectKey(currentProjectKey, state)) {
			lastSuccessfullyPersistedHash = hash;
			dirty = false;
		}
	}

	private void tryPersistCurrentProject(TimelineTrackListState state, int hash) {
		if (writeStateToProjectKey(currentProjectKey, state)) {
			lastSuccessfullyPersistedHash = hash;
			lastStateHash = hash;
			dirty = false;
		}
	}

	/**
	 * @return {@code true} when state was written to disk for {@code projectKey}
	 */
	boolean writeStateToProjectKey(String projectKey, TimelineTrackListState state) {
		if (state == null || projectKey == null || projectKey.isBlank()) {
			return false;
		}
		try {
			Path parent = filePath.getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}

			UiConfig cfg;
			if (Files.exists(filePath)) {
				String oldJson = Files.readString(filePath, StandardCharsets.UTF_8);
				cfg = GSON.fromJson(oldJson, UiConfig.class);
				if (cfg == null) {
					cfg = new UiConfig();
				}
			} else {
				cfg = new UiConfig();
			}

			if (cfg.timelineTrackList != null) {
				cfg.projects.putIfAbsent(PROJECT_KEY_DEFAULT, cfg.timelineTrackList);
				cfg.timelineTrackList = null;
			}

			cfg.projects.put(projectKey, TrackListData.fromState(state));
			String json = GSON.toJson(cfg);
			Files.writeString(filePath, json, StandardCharsets.UTF_8);
			return true;
		} catch (IOException e) {
			LOGGER.warn("写入 timeline UI 状态失败: {}", filePath, e);
			return false;
		}
	}

	/** Tests: read persisted header width for a project key. */
	float readPersistedTrackHeaderWidth(String projectKey) {
		TrackListData d = readPersistedDataForKey(projectKey);
		return d != null ? d.trackHeaderWidthPx : TimelineLayout.TRACK_LABEL_WIDTH;
	}

	/**
	 * 项目标识优先级：
	 * 1) metadata["projectPath"]
	 * 2) metadata["projectId"]
	 * 3) timeline.name
	 * 4) default
	 */
	private static String resolveProjectKey(Timeline timeline) {
		if (timeline == null) return PROJECT_KEY_DEFAULT;
		Object path = timeline.getMetadata("projectPath");
		if (path != null) {
			String s = String.valueOf(path).trim();
			if (!s.isEmpty()) return "path:" + s;
		}
		Object audioPath = timeline.getMetadata("audioPath");
		if (audioPath != null) {
			String s = String.valueOf(audioPath).trim();
			if (!s.isEmpty()) return "audio:" + s;
		}
		Object id = timeline.getMetadata("projectId");
		if (id != null) {
			String s = String.valueOf(id).trim();
			if (!s.isEmpty()) return "id:" + s;
		}
		String name = timeline.getName();
		if (name != null) {
			String s = name.trim();
			if (!s.isEmpty()) return "name:" + s;
		}
		return PROJECT_KEY_DEFAULT;
	}

	private void loadStateForProjectKey(TimelineTrackListState state, String key) {
		if (state == null) {
			return;
		}
		state.cancelEditingSession();
		TrackListData data = readPersistedDataForKey(key);
		if (data != null) {
			boolean[] locked = TimelineTrackUiRowMigration.migrateLockedStates(data.locked);
			var customNames = TimelineTrackUiRowMigration.migrateCustomNames(data.customNames);
			state.applyPersistedState(
				data.trackHeaderWidthPx,
				data.audioRowHeightPx,
				null,
				locked,
				customNames,
				TimelineTrackUiRowMigration.migrateCollapsedGroupRows(data.collapsedGroupRows)
			);
			state.applyVisibleByRowId(data.visibleByRowId);
			return;
		}
		state.resetToFreshUiDefaults();
	}

	/**
	 * EE-210: per-project entry only. {@code default} bucket is used only when the active key is
	 * {@link #PROJECT_KEY_DEFAULT}, not as a silent fallback for other projects.
	 */
	private @org.jspecify.annotations.Nullable TrackListData readPersistedDataForKey(String key) {
		if (!Files.exists(filePath)) {
			return null;
		}
		try {
			String json = Files.readString(filePath, StandardCharsets.UTF_8);
			UiConfig cfg = GSON.fromJson(json, UiConfig.class);
			if (cfg == null) {
				cfg = new UiConfig();
			}
			if (cfg.timelineTrackList != null) {
				cfg.projects.putIfAbsent(PROJECT_KEY_DEFAULT, cfg.timelineTrackList);
				cfg.timelineTrackList = null;
			}
			TrackListData d = cfg.projects.get(key);
			if (d == null && PROJECT_KEY_DEFAULT.equals(key)) {
				d = cfg.projects.get(PROJECT_KEY_DEFAULT);
			}
			return d;
		} catch (Exception e) {
			LOGGER.warn("读取 timeline UI 状态失败: {}", filePath, e);
			return null;
		}
	}

	static int hashState(TimelineTrackListState state) {
		int h = Float.hashCode(state.getTrackHeaderWidth());
		h = 31 * h + Float.hashCode(state.getAudioRowHeight());
		h = 31 * h + Arrays.hashCode(state.copyLockedStates());
		h = 31 * h + state.copyCustomNames().hashCode();
		h = 31 * h + state.copyCollapsedGroupRows().hashCode();
		h = 31 * h + state.copyVisibleByRowId().hashCode();
		return h;
	}

	private static final class UiConfig {
		TrackListData timelineTrackList;
		Map<String, TrackListData> projects = new HashMap<>();
	}

	private static final class TrackListData {
		float trackHeaderWidthPx = TimelineLayout.TRACK_LABEL_WIDTH;
		float audioRowHeightPx = TimelineLayout.ROW_HEIGHT;
		boolean[] visible = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
		boolean[] locked = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
		Map<Integer, String> customNames = new HashMap<>();
		Set<Integer> collapsedGroupRows = new HashSet<>();
		Map<String, Boolean> visibleByRowId = new HashMap<>();

		TrackListData() {
			for (int i = 0; i < visible.length; i++) visible[i] = true;
		}

		static TrackListData fromState(TimelineTrackListState state) {
			TrackListData d = new TrackListData();
			d.trackHeaderWidthPx = state.getTrackHeaderWidth();
			d.audioRowHeightPx = state.getAudioRowHeight();
			d.locked = state.copyLockedStates();
			d.customNames = state.copyCustomNames();
			d.collapsedGroupRows = state.copyCollapsedGroupRows();
			d.visibleByRowId = state.copyVisibleByRowId();
			return d;
		}
	}
}