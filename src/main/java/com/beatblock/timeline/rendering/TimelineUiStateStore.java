package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 时间线 UI 状态存储：保存/恢复轨道列表状态（折叠、名称、宽度等）。
 *
 * <p>存储路径：config/beatblock/ui.json
 * <p>EE-214/215: pending per-project snapshots on failed writes; atomic safe file persistence.
 * <p>EE-216: project identity uses stable {@code projectId}, not audio assets.
 */
public final class TimelineUiStateStore {

	private static final Logger LOGGER = LoggerFactory.getLogger("beatblock-timeline-ui-state");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final long SAVE_DEBOUNCE_MS = 350L;
	private static final long WRITE_RETRY_BACKOFF_MS = 5_000L;
	private static final String PROJECT_KEY_DEFAULT = "default";
	private static final String META_UI_SESSION_KEY = "uiSessionKey";

	private final Path filePath;
	private int lastStateHash = Integer.MIN_VALUE;
	/** Hash last successfully written for {@link #currentProjectKey} (EE-212). */
	private int lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
	private long lastChangeAtMs = 0L;
	private long lastWriteFailureAtMs = 0L;
	private boolean dirty;
	private String currentProjectKey = PROJECT_KEY_DEFAULT;
	/** EE-214: unsaved snapshots keyed by outgoing {@code projectKey}. */
	private final Map<String, TrackListData> pendingSnapshots = new HashMap<>();

	/** Tests: force the next disk write to fail without touching the filesystem. */
	private boolean testSimulateWriteFailure;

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
		finishLoadHashTracking(currentProjectKey, state);
	}

	/**
	 * 每帧调用：检测状态变化并在防抖窗口后写盘。
	 */
	public void syncAndFlush(Timeline timeline, TimelineTrackListState state) {
		if (state == null) return;
		retryPendingDiskWrites();
		String key = resolveProjectKey(timeline);
		if (!key.equals(currentProjectKey)) {
			switchToProjectKey(state, key);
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

	private void switchToProjectKey(TimelineTrackListState state, String newKey) {
		int outgoingHash = hashState(state);
		if (needsPersist(outgoingHash)) {
			TrackListData snapshot = TrackListData.fromState(state);
			if (!writeStateToProjectKey(currentProjectKey, snapshot)) {
				pendingSnapshots.put(currentProjectKey, snapshot);
			}
		}
		state.cancelEditingSession();
		currentProjectKey = newKey;
		loadStateForProjectKey(state, currentProjectKey);
		finishLoadHashTracking(currentProjectKey, state);
	}

	private void finishLoadHashTracking(String key, TimelineTrackListState state) {
		lastStateHash = hashState(state);
		if (pendingSnapshots.containsKey(key)) {
			dirty = true;
			lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
		} else {
			dirty = false;
			lastSuccessfullyPersistedHash = lastStateHash;
		}
	}

	private boolean needsPersist(int currentHash) {
		return dirty || currentHash != lastSuccessfullyPersistedHash;
	}

	private void tryPersistCurrentProject(TimelineTrackListState state, int hash) {
		if (writeStateToProjectKey(currentProjectKey, state)) {
			lastSuccessfullyPersistedHash = hash;
			lastStateHash = hash;
			dirty = false;
		}
	}

	private void retryPendingDiskWrites() {
		if (!canAttemptWrite() || pendingSnapshots.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<String, TrackListData>> it = pendingSnapshots.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, TrackListData> entry = it.next();
			String key = entry.getKey();
			if (key.equals(currentProjectKey)) {
				continue;
			}
			if (writeStateToProjectKey(key, entry.getValue())) {
				it.remove();
			} else {
				return;
			}
		}
	}

	private boolean canAttemptWrite() {
		return !testSimulateWriteFailure
			&& System.currentTimeMillis() - lastWriteFailureAtMs >= WRITE_RETRY_BACKOFF_MS;
	}

	private void recordWriteFailure() {
		lastWriteFailureAtMs = System.currentTimeMillis();
	}

	/**
	 * @return {@code true} when state was written to disk for {@code projectKey}
	 */
	boolean writeStateToProjectKey(String projectKey, TimelineTrackListState state) {
		if (state == null || projectKey == null || projectKey.isBlank()) {
			return false;
		}
		return writeStateToProjectKey(projectKey, TrackListData.fromState(state));
	}

	boolean writeStateToProjectKey(String projectKey, TrackListData data) {
		if (data == null || projectKey == null || projectKey.isBlank()) {
			return false;
		}
		if (!canAttemptWrite()) {
			return false;
		}
		try {
			UiConfig cfg = readUiConfigFromDisk();
			cfg.projects.put(projectKey, data);
			persistConfigAtomically(cfg);
			pendingSnapshots.remove(projectKey);
			lastWriteFailureAtMs = 0L;
			return true;
		} catch (IOException e) {
			LOGGER.warn("写入 timeline UI 状态失败: {}", filePath, e);
			recordWriteFailure();
			return false;
		}
	}

	private void persistConfigAtomically(UiConfig cfg) throws IOException {
		Path parent = filePath.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		String json = GSON.toJson(cfg);
		Path temp = parent != null
			? parent.resolve(filePath.getFileName() + ".tmp")
			: Path.of(filePath.toString() + ".tmp");
		Files.writeString(temp, json, StandardCharsets.UTF_8);
		try {
			Files.move(temp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temp, filePath, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private UiConfig readUiConfigFromDisk() throws IOException {
		if (!Files.exists(filePath)) {
			return new UiConfig();
		}
		String json;
		try {
			json = Files.readString(filePath, StandardCharsets.UTF_8);
		} catch (IOException e) {
			backupCorruptUiFile();
			throw e;
		}
		try {
			UiConfig cfg = GSON.fromJson(json, UiConfig.class);
			if (cfg == null) {
				cfg = new UiConfig();
			}
			migrateLegacyTimelineTrackList(cfg);
			return cfg;
		} catch (Exception parse) {
			LOGGER.warn("解析 timeline UI 状态失败，已备份损坏文件: {}", filePath, parse);
			backupCorruptUiFile();
			return new UiConfig();
		}
	}

	private void backupCorruptUiFile() {
		try {
			if (!Files.exists(filePath)) {
				return;
			}
			Path backup = filePath.resolveSibling(
				filePath.getFileName() + ".corrupt." + System.currentTimeMillis());
			Files.move(filePath, backup, StandardCopyOption.REPLACE_EXISTING);
			LOGGER.warn("已备份损坏的 UI 状态至 {}", backup);
		} catch (IOException e) {
			LOGGER.warn("备份损坏 UI 状态失败: {}", filePath, e);
		}
	}

	private static void migrateLegacyTimelineTrackList(UiConfig cfg) {
		if (cfg.timelineTrackList != null) {
			cfg.projects.putIfAbsent(PROJECT_KEY_DEFAULT, cfg.timelineTrackList);
			cfg.timelineTrackList = null;
		}
	}

	/** Tests: read persisted header width for a project key. */
	float readPersistedTrackHeaderWidth(String projectKey) {
		TrackListData d = readPersistedDataForKey(projectKey);
		return d != null ? d.trackHeaderWidthPx : TimelineLayout.TRACK_LABEL_WIDTH;
	}

	/** Tests (EE-214): pending snapshot retained after failed outgoing persist. */
	boolean hasPendingSnapshot(String projectKey) {
		return pendingSnapshots.containsKey(projectKey);
	}

	/** Tests: inject write failures without OS-level file locks. */
	void setSimulateWriteFailure(boolean simulate) {
		this.testSimulateWriteFailure = simulate;
		if (!simulate) {
			lastWriteFailureAtMs = 0L;
		}
	}

	/** Tests (EE-216): resolved isolation key for a timeline. */
	static String projectKeyForTimeline(Timeline timeline) {
		return resolveProjectKey(timeline);
	}

	/**
	 * EE-216 项目标识优先级：
	 * 1) metadata["projectId"]
	 * 2) metadata["projectPath"]
	 * 3) 未保存工程的稳定 uiSessionKey（写入 metadata，不随音频或名称变化）
	 * 4) default
	 */
	static String resolveProjectKey(Timeline timeline) {
		if (timeline == null) return PROJECT_KEY_DEFAULT;
		Object id = timeline.getMetadata("projectId");
		if (id != null) {
			String s = String.valueOf(id).trim();
			if (!s.isEmpty()) return "id:" + s;
		}
		Object path = timeline.getMetadata("projectPath");
		if (path != null) {
			String s = String.valueOf(path).trim();
			if (!s.isEmpty()) return "path:" + s;
		}
		return ensureUnsavedSessionKey(timeline);
	}

	private static String ensureUnsavedSessionKey(Timeline timeline) {
		Object existing = timeline.getMetadata(META_UI_SESSION_KEY);
		if (existing != null) {
			String s = String.valueOf(existing).trim();
			if (!s.isEmpty()) return "session:" + s;
		}
		String sessionId = UUID.randomUUID().toString();
		timeline.setMetadata(META_UI_SESSION_KEY, sessionId);
		return "session:" + sessionId;
	}

	private void loadStateForProjectKey(TimelineTrackListState state, String key) {
		if (state == null) {
			return;
		}
		state.cancelEditingSession();
		TrackListData pending = pendingSnapshots.get(key);
		if (pending != null) {
			applyTrackListData(state, pending);
			return;
		}
		TrackListData data = readPersistedDataForKey(key);
		if (data != null) {
			applyTrackListData(state, data);
			return;
		}
		state.resetToFreshUiDefaults();
	}

	private static void applyTrackListData(TimelineTrackListState state, TrackListData data) {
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
			UiConfig cfg = readUiConfigFromDisk();
			TrackListData d = cfg.projects.get(key);
			if (d == null && PROJECT_KEY_DEFAULT.equals(key)) {
				d = cfg.projects.get(PROJECT_KEY_DEFAULT);
			}
			return d;
		} catch (IOException e) {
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

	static final class TrackListData {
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