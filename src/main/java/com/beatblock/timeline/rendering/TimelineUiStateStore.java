package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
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
 */
public final class TimelineUiStateStore {

	private static final Logger LOGGER = LoggerFactory.getLogger("beatblock-timeline-ui-state");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final long SAVE_DEBOUNCE_MS = 350L;
	private static final long WRITE_RETRY_BACKOFF_MS = 5_000L;
	private static final String PROJECT_KEY_DEFAULT = "default";
	static final String META_UI_SESSION_KEY = "uiSessionKey";
	private static final float MIN_TRACK_HEADER_WIDTH_PX = 48f;
	private static final float MAX_TRACK_HEADER_WIDTH_PX = 720f;
	private static final float MIN_AUDIO_ROW_HEIGHT_PX = 16f;
	private static final float MAX_AUDIO_ROW_HEIGHT_PX = 256f;

	private final Path filePath;
	private int lastStateHash = Integer.MIN_VALUE;
	private int lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
	private long lastChangeAtMs = 0L;
	private long lastWriteFailureAtMs = 0L;
	private boolean dirty;
	private String currentProjectKey = PROJECT_KEY_DEFAULT;
	private final Map<String, TrackListData> pendingSnapshots = new HashMap<>();
	/** EE-223: remove stale session bucket after persisting under stable id/path. */
	private @org.jspecify.annotations.Nullable String identityMigrationRetireKey;

	private boolean testSimulateWriteFailure;
	private boolean testSimulateDiskReadFailure;
	private boolean testSimulateBackupMoveFailure;
	private int testDiskWritesToFail;

	public TimelineUiStateStore() {
		Path configRoot = FabricLoader.getInstance().getConfigDir();
		this.filePath = configRoot.resolve("beatblock").resolve("ui.json");
	}

	TimelineUiStateStore(Path filePath) {
		this.filePath = filePath;
	}

	public void loadTrackListState(Timeline timeline, TimelineTrackListState state) {
		if (state == null) return;
		state.cancelEditingSession();
		currentProjectKey = resolveProjectKey(timeline);
		identityMigrationRetireKey = null;
		loadStateForProjectKey(state, currentProjectKey);
		finishLoadHashTracking(currentProjectKey, state);
	}

	public void syncAndFlush(Timeline timeline, TimelineTrackListState state) {
		if (state == null) return;
		retryPendingDiskWrites();
		String key = resolveProjectKey(timeline);
		if (!key.equals(currentProjectKey)) {
			switchToProjectKey(timeline, state, key);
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

	private void switchToProjectKey(Timeline timeline, TimelineTrackListState state, String newKey) {
		String outgoingKey = currentProjectKey;
		int outgoingHash = hashState(state);
		boolean identityMigration = isSessionToStableMigration(outgoingKey, newKey, timeline);
		if (needsPersist(outgoingHash) && !identityMigration) {
			TrackListData snapshot = TrackListData.fromState(state);
			if (persistProjectEntryToDisk(outgoingKey, snapshot, null)) {
				clearPendingSnapshot(outgoingKey);
			} else {
				pendingSnapshots.put(outgoingKey, snapshot);
			}
		}
		state.cancelEditingSession();
		currentProjectKey = newKey;
		if (identityMigration) {
			migratePendingSnapshotKey(outgoingKey, newKey);
			identityMigrationRetireKey = outgoingKey;
			finishLoadHashTracking(newKey, state);
			dirty = true;
			lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
			int migratedHash = hashState(state);
			if (needsPersist(migratedHash)) {
				tryPersistCurrentProject(state, migratedHash);
			}
		} else {
			identityMigrationRetireKey = null;
			loadStateForProjectKey(state, newKey);
			finishLoadHashTracking(newKey, state);
		}
	}

	private void migratePendingSnapshotKey(String oldKey, String newKey) {
		TrackListData pending = pendingSnapshots.remove(oldKey);
		if (pending != null) {
			pendingSnapshots.put(newKey, pending);
		}
	}

	private static boolean isSessionToStableMigration(
		String oldKey,
		String newKey,
		Timeline timeline
	) {
		if (oldKey == null || newKey == null || oldKey.equals(newKey)) return false;
		if (!oldKey.startsWith("session:")) return false;
		if (!newKey.startsWith("id:") && !newKey.startsWith("path:")) return false;
		if (timeline == null) return false;
		String session = oldKey.substring("session:".length());
		Object meta = timeline.getMetadata(META_UI_SESSION_KEY);
		return meta != null && session.equals(String.valueOf(meta).trim());
	}

	private void finishLoadHashTracking(String key, TimelineTrackListState state) {
		lastStateHash = hashState(state);
		if (pendingSnapshots.containsKey(key)) {
			dirty = true;
			lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
		} else if (!dirty) {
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

	/** EE-220: disk retry must not mutate {@link #pendingSnapshots} inside nested writers. */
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
			if (persistProjectEntryToDisk(key, entry.getValue(), null)) {
				it.remove();
				lastWriteFailureAtMs = 0L;
			} else {
				return;
			}
		}
	}

	private boolean canAttemptWrite() {
		return !shouldFailDiskWrite()
			&& System.currentTimeMillis() - lastWriteFailureAtMs >= WRITE_RETRY_BACKOFF_MS;
	}

	private boolean shouldFailDiskWrite() {
		if (testSimulateWriteFailure) {
			return true;
		}
		if (testDiskWritesToFail > 0) {
			testDiskWritesToFail--;
			return true;
		}
		return false;
	}

	private void recordWriteFailure() {
		lastWriteFailureAtMs = System.currentTimeMillis();
	}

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
		String retire = projectKey.equals(currentProjectKey) ? identityMigrationRetireKey : null;
		if (!persistProjectEntryToDisk(projectKey, data, retire)) {
			recordWriteFailure();
			return false;
		}
		clearPendingSnapshot(projectKey);
		if (retire != null) {
			identityMigrationRetireKey = null;
		}
		lastWriteFailureAtMs = 0L;
		return true;
	}

	private void clearPendingSnapshot(String projectKey) {
		pendingSnapshots.remove(projectKey);
	}

	/**
	 * Merge one project entry and atomically persist ui.json.
	 * Does not touch {@link #pendingSnapshots} (EE-220).
	 */
	private boolean persistProjectEntryToDisk(
		String projectKey,
		TrackListData data,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		if (shouldFailDiskWrite()) {
			recordWriteFailure();
			return false;
		}
		try {
			UiConfig cfg = readUiConfigFromDisk();
			cfg.projects.put(projectKey, data);
			if (retireProjectKey != null && !retireProjectKey.isBlank()) {
				cfg.projects.remove(retireProjectKey);
			}
			persistConfigAtomically(cfg);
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
		normalizeUiConfig(cfg);
		String json = GSON.toJson(cfg);
		Path temp = parent != null
			? parent.resolve(filePath.getFileName() + ".tmp")
			: Path.of(filePath.toString() + ".tmp");
		try {
			Files.writeString(temp, json, StandardCharsets.UTF_8);
			try {
				Files.move(temp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, filePath, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			try {
				Files.deleteIfExists(temp);
			} catch (IOException cleanup) {
				LOGGER.debug("清理 UI 状态临时文件失败: {}", temp, cleanup);
			}
			throw e;
		}
	}

	private UiConfig readUiConfigFromDisk() throws IOException {
		if (!Files.exists(filePath)) {
			return new UiConfig();
		}
		if (testSimulateDiskReadFailure) {
			throw new IOException("testSimulateDiskReadFailure");
		}
		String json = Files.readString(filePath, StandardCharsets.UTF_8);
		UiConfig cfg;
		try {
			cfg = GSON.fromJson(json, UiConfig.class);
		} catch (JsonSyntaxException parse) {
			LOGGER.warn("解析 timeline UI 状态失败: {}", filePath, parse);
			if (!backupCorruptUiFile()) {
				throw new IOException("损坏的 UI 配置文件无法备份，保留原文件", parse);
			}
			return new UiConfig();
		}
		if (cfg == null) {
			if (!backupCorruptUiFile()) {
				throw new IOException("损坏的 UI 配置文件无法备份，保留原文件");
			}
			return new UiConfig();
		}
		migrateLegacyTimelineTrackList(cfg);
		normalizeUiConfig(cfg);
		return cfg;
	}

	/** @return true when corrupt file was moved aside */
	private boolean backupCorruptUiFile() {
		if (testSimulateBackupMoveFailure) {
			LOGGER.warn("测试：模拟损坏 UI 状态备份失败: {}", filePath);
			return false;
		}
		try {
			if (!Files.exists(filePath)) {
				return true;
			}
			Path backup = filePath.resolveSibling(
				filePath.getFileName() + ".corrupt." + System.currentTimeMillis());
			Files.move(filePath, backup, StandardCopyOption.REPLACE_EXISTING);
			LOGGER.warn("已备份损坏的 UI 状态至 {}", backup);
			return true;
		} catch (IOException e) {
			LOGGER.warn("备份损坏 UI 状态失败，原文件保留: {}", filePath, e);
			return false;
		}
	}

	static void normalizeUiConfig(UiConfig cfg) {
		if (cfg == null) {
			return;
		}
		if (cfg.projects == null) {
			cfg.projects = new HashMap<>();
		}
		Iterator<Map.Entry<String, TrackListData>> it = cfg.projects.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, TrackListData> entry = it.next();
			String key = entry.getKey();
			if (key == null || key.isBlank()) {
				it.remove();
				continue;
			}
			TrackListData normalized = normalizeTrackListData(entry.getValue());
			if (normalized == null) {
				it.remove();
				continue;
			}
			entry.setValue(normalized);
		}
		migrateLegacyTimelineTrackList(cfg);
	}

	static @org.jspecify.annotations.Nullable TrackListData normalizeTrackListData(
		@org.jspecify.annotations.Nullable TrackListData raw
	) {
		if (raw == null) {
			return null;
		}
		TrackListData d = raw;
		if (!Float.isFinite(d.trackHeaderWidthPx)
			|| d.trackHeaderWidthPx < MIN_TRACK_HEADER_WIDTH_PX
			|| d.trackHeaderWidthPx > MAX_TRACK_HEADER_WIDTH_PX) {
			d.trackHeaderWidthPx = TimelineLayout.TRACK_LABEL_WIDTH;
		}
		if (!Float.isFinite(d.audioRowHeightPx)
			|| d.audioRowHeightPx < MIN_AUDIO_ROW_HEIGHT_PX
			|| d.audioRowHeightPx > MAX_AUDIO_ROW_HEIGHT_PX) {
			d.audioRowHeightPx = TimelineLayout.ROW_HEIGHT;
		}
		d.locked = TimelineTrackUiRowMigration.migrateLockedStates(d.locked);
		d.customNames = TimelineTrackUiRowMigration.migrateCustomNames(d.customNames);
		if (d.customNames == null) {
			d.customNames = new HashMap<>();
		}
		d.collapsedGroupRows = TimelineTrackUiRowMigration.migrateCollapsedGroupRows(d.collapsedGroupRows);
		if (d.collapsedGroupRows == null) {
			d.collapsedGroupRows = new HashSet<>();
		}
		if (d.visibleByRowId == null) {
			d.visibleByRowId = new HashMap<>();
		} else {
			d.visibleByRowId.entrySet().removeIf(
				e -> e.getKey() == null || e.getKey().isBlank() || e.getValue() == null);
		}
		if (d.visible == null || d.visible.length != TimelineLayout.CONTENT_ROW_COUNT) {
			d.visible = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
			for (int i = 0; i < d.visible.length; i++) {
				d.visible[i] = true;
			}
		}
		return d;
	}

	private static void migrateLegacyTimelineTrackList(UiConfig cfg) {
		if (cfg.timelineTrackList != null) {
			TrackListData migrated = normalizeTrackListData(cfg.timelineTrackList);
			if (migrated != null) {
				cfg.projects.putIfAbsent(PROJECT_KEY_DEFAULT, migrated);
			}
			cfg.timelineTrackList = null;
		}
	}

	float readPersistedTrackHeaderWidth(String projectKey) {
		TrackListData d = readPersistedDataForKey(projectKey);
		return d != null ? d.trackHeaderWidthPx : TimelineLayout.TRACK_LABEL_WIDTH;
	}

	boolean hasPendingSnapshot(String projectKey) {
		return pendingSnapshots.containsKey(projectKey);
	}

	void setSimulateWriteFailure(boolean simulate) {
		this.testSimulateWriteFailure = simulate;
		if (!simulate) {
			lastWriteFailureAtMs = 0L;
		}
	}

	void setTestSimulateDiskReadFailure(boolean simulate) {
		this.testSimulateDiskReadFailure = simulate;
	}

	void setTestSimulateBackupMoveFailure(boolean simulate) {
		this.testSimulateBackupMoveFailure = simulate;
	}

	void setTestDiskWritesToFail(int count) {
		this.testDiskWritesToFail = Math.max(0, count);
	}

	String currentProjectKeyForTests() {
		return currentProjectKey;
	}

	static String projectKeyForTimeline(Timeline timeline) {
		return resolveProjectKey(timeline);
	}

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
		TrackListData normalized = normalizeTrackListData(data);
		if (normalized == null) {
			state.resetToFreshUiDefaults();
			return;
		}
		boolean[] locked = normalized.locked;
		var customNames = normalized.customNames;
		state.applyPersistedState(
			normalized.trackHeaderWidthPx,
			normalized.audioRowHeightPx,
			null,
			locked,
			customNames,
			normalized.collapsedGroupRows
		);
		state.applyVisibleByRowId(normalized.visibleByRowId);
	}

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
			return d != null ? normalizeTrackListData(d) : null;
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

	static final class UiConfig {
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