package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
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
import java.util.function.LongSupplier;

/**
 * 时间线 UI 状态存储：保存/恢复轨道列表状态（折叠、名称、宽度等）。
 *
 * <p>存储路径：config/beatblock/ui.json
 */
public final class TimelineUiStateStore {

	enum UiStateLoadStatus {
		FOUND,
		NOT_FOUND,
		IO_FAILED,
		CORRUPT_RECOVERED
	}

	private record PersistedRead(UiStateLoadStatus status, @org.jspecify.annotations.Nullable TrackListData data) {}

	private record FileReadResult(UiStateLoadStatus status, UiConfig config) {}

	/**
	 * {@code ready == false} is a blocked delta: {@code snapshot} is the temporary UI and
	 * {@code blockedBaseline} is the display baseline. It must be merged with disk before write.
	 */
	private record PendingUiWrite(
		boolean ready,
		TrackListData snapshot,
		@org.jspecify.annotations.Nullable TrackListData blockedBaseline,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {}

	private static final Logger LOGGER = LoggerFactory.getLogger("beatblock-timeline-ui-state");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final long SAVE_DEBOUNCE_MS = 350L;
	private static final long WRITE_RETRY_BACKOFF_MS = 5_000L;
	private static final long READ_RETRY_BACKOFF_MS = 2_000L;
	private static final String PROJECT_KEY_DEFAULT = "default";
	static final String META_UI_SESSION_KEY = "uiSessionKey";
	private static final float MIN_TRACK_HEADER_WIDTH_PX = 48f;
	private static final float MAX_TRACK_HEADER_WIDTH_PX = 720f;
	private static final float MIN_AUDIO_ROW_HEIGHT_PX = 16f;
	private static final float MAX_AUDIO_ROW_HEIGHT_PX = 256f;

	private final Path filePath;
	private LongSupplier clockMs = System::currentTimeMillis;
	private int lastStateHash = Integer.MIN_VALUE;
	private int lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
	private long lastChangeAtMs = 0L;
	private long lastWriteFailureAtMs = 0L;
	private long lastReadFailureAtMs = 0L;
	private long lastReadFailureLogAtMs = 0L;
	/** EE-235: user-edited UI only; never set solely because of IO block. */
	private boolean dirty;
	private String currentProjectKey = PROJECT_KEY_DEFAULT;
	private final Map<String, PendingUiWrite> pendingWrites = new java.util.LinkedHashMap<>();
	private final Map<String, TrackListData> lastKnownDiskByKey = new HashMap<>();
	private final Set<String> persistBlockedKeys = new HashSet<>();
	/**
	 * EE-235: temporary UI shown after IO_FAILED (defaults or cache).
	 * User dirty only when live state diverges from this baseline while blocked.
	 */
	private final Map<String, TrackListData> blockedDisplayBaseline = new HashMap<>();

	private boolean testSimulateWriteFailure;
	private boolean testSimulateDiskReadFailure;
	private boolean testSimulateBackupMoveFailure;
	private boolean testThrowDuringAtomicWrite;
	private int testDiskWritesToFail;
	/** Succeed this many real writes, then fail the next one. {@code -1} disables. */
	private int testWritesBeforeFailure = -1;
	private int testDiskPersistAttempts;
	private int testDiskReadAttempts;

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
		loadStateForProjectKey(state, currentProjectKey);
		finishLoadHashTracking(currentProjectKey, state);
	}

	public void syncAndFlush(Timeline timeline, TimelineTrackListState state) {
		if (state == null) return;
		attemptRecoverIoBlockedProject(state);
		retryPendingDiskWrites();
		String key = resolveProjectKey(timeline);
		if (!key.equals(currentProjectKey)) {
			switchToProjectKey(timeline, state, key);
		}
		long hashStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
		int hash = hashState(state);
		if (hashStart != 0L) {
			TimelinePerfSampler.recordHash(System.nanoTime() - hashStart);
		}
		long now = nowMs();
		if (hash != lastStateHash) {
			lastStateHash = hash;
			lastChangeAtMs = now;
			dirty = true;
		}
		if (hasUnsavedUserEdits(hash)
			&& canWriteProjectKey(currentProjectKey)
			&& now - lastChangeAtMs >= SAVE_DEBOUNCE_MS) {
			tryPersistCurrentProject(state, hash);
		}
	}

	private void switchToProjectKey(Timeline timeline, TimelineTrackListState state, String newKey) {
		String outgoingKey = currentProjectKey;
		int outgoingHash = hashState(state);
		boolean identityMigration = isSessionToStableMigration(outgoingKey, newKey, timeline);
		if (hasUnsavedUserEdits(outgoingHash) && !identityMigration) {
			rememberOutgoingEdits(outgoingKey, TrackListData.fromState(state));
		}
		state.cancelEditingSession();
		currentProjectKey = newKey;
		if (identityMigration) {
			migrateIdentityProtection(outgoingKey, newKey, TrackListData.fromState(state));
			finishLoadHashTracking(newKey, state);
			if (!persistBlockedKeys.contains(newKey)) {
				tryPersistCurrentProject(state, hashState(state));
			}
		} else {
			loadStateForProjectKey(state, newKey);
			finishLoadHashTracking(newKey, state);
		}
	}

	/** EE-240: do not drop persist protection until a disk-backed snapshot exists. */
	private void rememberOutgoingEdits(String outgoingKey, TrackListData live) {
		String retire = retireKeyFor(outgoingKey);
		if (persistBlockedKeys.contains(outgoingKey)) {
			TrackListData baseline = blockedDisplayBaseline.get(outgoingKey);
			TrackListData disk = lastKnownDiskByKey.get(outgoingKey);
			if (baseline != null && disk != null) {
				TrackListData merged = mergeUserEditsOntoDisk(baseline, live, disk);
				clearPersistBlock(outgoingKey);
				persistOutgoingSnapshot(outgoingKey, merged, retire);
			} else {
				queueBlockedDelta(outgoingKey, live, baseline != null ? baseline : live, retire);
			}
			return;
		}
		persistOutgoingSnapshot(outgoingKey, live, retire);
	}

	/** EE-242: move block, baseline, and retire binding with the new project id. */
	private void migrateIdentityProtection(String oldKey, String newKey, TrackListData live) {
		migratePendingWriteKey(oldKey, newKey, oldKey);
		boolean blocked = persistBlockedKeys.remove(oldKey);
		TrackListData baseline = blockedDisplayBaseline.remove(oldKey);
		if (blocked) {
			persistBlockedKeys.add(newKey);
			TrackListData keptBaseline = baseline != null ? baseline : live;
			blockedDisplayBaseline.put(newKey, keptBaseline);
			queueBlockedDelta(newKey, live, keptBaseline, oldKey);
			return;
		}
		queuePendingWrite(newKey, live, oldKey);
	}

	private void persistOutgoingSnapshot(
		String projectKey,
		TrackListData snapshot,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		if (!canWriteProjectKey(projectKey)) {
			queuePendingWrite(projectKey, snapshot, retireProjectKey);
			return;
		}
		if (persistProjectEntryToDisk(projectKey, snapshot, retireProjectKey)) {
			clearPendingWrite(projectKey);
			clearRetiredIdentityCaches(retireProjectKey);
		} else {
			queuePendingWrite(projectKey, snapshot, retireProjectKey);
		}
	}

	private void migratePendingWriteKey(
		String oldKey,
		String newKey,
		@org.jspecify.annotations.Nullable String retireIfNew
	) {
		PendingUiWrite pending = pendingWrites.remove(oldKey);
		if (pending != null) {
			String retire = pending.retireProjectKey() != null ? pending.retireProjectKey() : retireIfNew;
			pendingWrites.put(newKey, new PendingUiWrite(
				pending.ready(), pending.snapshot(), pending.blockedBaseline(), retire));
		} else if (retireIfNew != null) {
			PendingUiWrite existing = pendingWrites.get(newKey);
			if (existing != null && existing.retireProjectKey() == null) {
				pendingWrites.put(newKey, new PendingUiWrite(
					existing.ready(), existing.snapshot(), existing.blockedBaseline(), retireIfNew));
			}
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

	/**
	 * EE-230/235: per-project baseline. {@code dirty} only from pending user writes,
	 * never solely from {@link #persistBlockedKeys}.
	 */
	private void finishLoadHashTracking(String key, TimelineTrackListState state) {
		lastStateHash = hashState(state);
		dirty = pendingWrites.containsKey(key);
		if (persistBlockedKeys.contains(key)) {
			blockedDisplayBaseline.putIfAbsent(key, TrackListData.fromState(state));
			lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
		} else {
			blockedDisplayBaseline.remove(key);
			lastSuccessfullyPersistedHash = dirty ? Integer.MIN_VALUE : lastStateHash;
		}
	}

	/** True when live UI diverges from last successful persist or pending write exists. */
	private boolean hasUnsavedUserEdits(int currentHash) {
		if (pendingWrites.containsKey(currentProjectKey)) {
			return true;
		}
		if (persistBlockedKeys.contains(currentProjectKey)) {
			TrackListData baseline = blockedDisplayBaseline.get(currentProjectKey);
			return baseline != null && currentHash != hashTrackListData(baseline);
		}
		return dirty || currentHash != lastSuccessfullyPersistedHash;
	}

	private boolean canWriteProjectKey(String projectKey) {
		return canAttemptWrite() && !persistBlockedKeys.contains(projectKey);
	}

	private void tryPersistCurrentProject(TimelineTrackListState state, int hash) {
		if (!canWriteProjectKey(currentProjectKey)) {
			if (hasUnsavedUserEdits(hash)) {
				TrackListData live = TrackListData.fromState(state);
				if (persistBlockedKeys.contains(currentProjectKey)) {
					TrackListData baseline = blockedDisplayBaseline.get(currentProjectKey);
					queueBlockedDelta(
						currentProjectKey,
						live,
						baseline != null ? baseline : live,
						retireKeyFor(currentProjectKey));
				} else {
					queuePendingWrite(currentProjectKey, live, retireKeyFor(currentProjectKey));
				}
			}
			return;
		}
		if (writeStateToProjectKey(currentProjectKey, state)) {
			lastSuccessfullyPersistedHash = hash;
			lastStateHash = hash;
			dirty = false;
		}
	}

	private void attemptRecoverIoBlockedProject(TimelineTrackListState state) {
		String key = currentProjectKey;
		if (!persistBlockedKeys.contains(key)) {
			return;
		}
		if (isReadBackoffActive()) {
			return;
		}
		TrackListData live = TrackListData.fromState(state);
		PendingUiWrite pending = pendingWrites.get(key);
		TrackListData baseline = pending != null && pending.blockedBaseline() != null
			? pending.blockedBaseline()
			: blockedDisplayBaseline.get(key);
		String retire = pending != null ? pending.retireProjectKey() : null;
		if (pending == null || !pending.ready()) {
			pending = new PendingUiWrite(false, live, baseline != null ? baseline : live, retire);
		}
		TrackListData resolved = resolveBlockedDelta(key, pending);
		if (resolved == null) {
			return;
		}
		commitReadySnapshot(key, resolved, pending.retireProjectKey());
		applyTrackListData(state, resolved);
		lastStateHash = hashState(state);
		dirty = true;
		lastSuccessfullyPersistedHash = Integer.MIN_VALUE;
		if (canAttemptWrite()
			&& persistProjectEntryToDisk(key, resolved, pending.retireProjectKey())) {
			clearPendingWrite(key);
			clearRetiredIdentityCaches(pending.retireProjectKey());
			dirty = false;
			lastSuccessfullyPersistedHash = lastStateHash;
			lastWriteFailureAtMs = 0L;
		}
	}

	/** EE-246: store the merged snapshot before dropping read protection. */
	private void commitReadySnapshot(
		String key,
		TrackListData resolved,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		pendingWrites.put(key, new PendingUiWrite(true, resolved, null, retireProjectKey));
		clearPersistBlock(key);
	}

	/**
	 * Keep disk fields unless the live value differs from the blocked-display baseline
	 * (those differences are treated as intentional user edits).
	 */
	private static TrackListData mergeUserEditsOntoDisk(
		TrackListData baseline,
		TrackListData live,
		TrackListData disk
	) {
		TrackListData out = cloneTrackListData(disk);
		if (Float.compare(live.trackHeaderWidthPx, baseline.trackHeaderWidthPx) != 0) {
			out.trackHeaderWidthPx = live.trackHeaderWidthPx;
		}
		if (Float.compare(live.audioRowHeightPx, baseline.audioRowHeightPx) != 0) {
			out.audioRowHeightPx = live.audioRowHeightPx;
		}
		out.locked = mergeLockedByIndex(baseline.locked, live.locked, out.locked);
		out.customNames = mergeMapDelta(baseline.customNames, live.customNames, out.customNames);
		out.collapsedGroupRows = mergeSetDelta(
			baseline.collapsedGroupRows, live.collapsedGroupRows, out.collapsedGroupRows);
		out.visibleByRowId = mergeStringMapDelta(baseline.visibleByRowId, live.visibleByRowId, out.visibleByRowId);
		return out;
	}

	private static boolean[] mergeLockedByIndex(boolean[] baseline, boolean[] live, boolean[] disk) {
		int n = disk != null ? disk.length : (live != null ? live.length : 0);
		boolean[] out = disk != null ? disk.clone() : new boolean[n];
		if (baseline == null || live == null) {
			return out;
		}
		int limit = Math.min(out.length, Math.min(baseline.length, live.length));
		for (int i = 0; i < limit; i++) {
			if (live[i] != baseline[i]) {
				out[i] = live[i];
			}
		}
		return out;
	}

	private static <T> Map<Integer, T> mergeMapDelta(
		Map<Integer, T> baseline,
		Map<Integer, T> live,
		Map<Integer, T> disk
	) {
		Map<Integer, T> base = baseline != null ? baseline : Map.of();
		Map<Integer, T> now = live != null ? live : Map.of();
		Map<Integer, T> out = disk != null ? new HashMap<>(disk) : new HashMap<>();
		Set<Integer> keys = new HashSet<>();
		keys.addAll(base.keySet());
		keys.addAll(now.keySet());
		for (Integer key : keys) {
			T before = base.get(key);
			T after = now.get(key);
			if (java.util.Objects.equals(before, after)) {
				continue;
			}
			if (after == null) {
				out.remove(key);
			} else {
				out.put(key, after);
			}
		}
		return out;
	}

	private static <T> Map<String, T> mergeStringMapDelta(
		Map<String, T> baseline,
		Map<String, T> live,
		Map<String, T> disk
	) {
		Map<String, T> base = baseline != null ? baseline : Map.of();
		Map<String, T> now = live != null ? live : Map.of();
		Map<String, T> out = disk != null ? new HashMap<>(disk) : new HashMap<>();
		Set<String> keys = new HashSet<>();
		keys.addAll(base.keySet());
		keys.addAll(now.keySet());
		for (String key : keys) {
			T before = base.get(key);
			T after = now.get(key);
			if (java.util.Objects.equals(before, after)) {
				continue;
			}
			if (after == null) {
				out.remove(key);
			} else {
				out.put(key, after);
			}
		}
		return out;
	}

	private static Set<Integer> mergeSetDelta(Set<Integer> baseline, Set<Integer> live, Set<Integer> disk) {
		Set<Integer> base = baseline != null ? baseline : Set.of();
		Set<Integer> now = live != null ? live : Set.of();
		Set<Integer> out = disk != null ? new HashSet<>(disk) : new HashSet<>();
		for (Integer added : now) {
			if (!base.contains(added)) {
				out.add(added);
			}
		}
		for (Integer removed : base) {
			if (!now.contains(removed)) {
				out.remove(removed);
			}
		}
		return out;
	}

	private void clearPersistBlock(String key) {
		persistBlockedKeys.remove(key);
		blockedDisplayBaseline.remove(key);
	}

	private void retryPendingDiskWrites() {
		if (pendingWrites.isEmpty()) {
			return;
		}
		java.util.List<String> retiredAfterLoop = new java.util.ArrayList<>();
		try {
			Iterator<Map.Entry<String, PendingUiWrite>> it = pendingWrites.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<String, PendingUiWrite> entry = it.next();
				String key = entry.getKey();
				if (key.equals(currentProjectKey)) {
					continue;
				}
				PendingUiWrite pending = entry.getValue();
				TrackListData snapshot = pending.snapshot();
				String retire = pending.retireProjectKey();
				if (!pending.ready() || persistBlockedKeys.contains(key)) {
					if (isReadBackoffActive()) {
						return;
					}
					TrackListData resolved = resolveBlockedDelta(key, pending);
					if (resolved == null) {
						return;
					}
					entry.setValue(new PendingUiWrite(true, resolved, null, retire));
					clearPersistBlock(key);
					snapshot = resolved;
					pending = entry.getValue();
				}
				if (!canAttemptWrite()) {
					return;
				}
				if (persistProjectEntryToDisk(key, snapshot, pending.retireProjectKey())) {
					it.remove();
					if (pending.retireProjectKey() != null) {
						retiredAfterLoop.add(pending.retireProjectKey());
					}
					lastWriteFailureAtMs = 0L;
				} else {
					return;
				}
			}
		} finally {
			for (String retireKey : retiredAfterLoop) {
				clearRetiredIdentityCaches(retireKey);
			}
		}
	}

	private @org.jspecify.annotations.Nullable TrackListData resolveBlockedDelta(String key, PendingUiWrite pending) {
		if (pending.ready() && !persistBlockedKeys.contains(key)) {
			return pending.snapshot();
		}
		String readKey = pending.retireProjectKey() != null
			&& pending.retireProjectKey().startsWith("session:")
			? pending.retireProjectKey()
			: key;
		TrackListData disk = lastKnownDiskByKey.get(readKey);
		if (disk == null) {
			disk = lastKnownDiskByKey.get(key);
		}
		if (disk == null) {
			PersistedRead read = readPersistedDataForKeyWithStatus(readKey);
			if (read.status() == UiStateLoadStatus.IO_FAILED) {
				return null;
			}
			if (read.status() == UiStateLoadStatus.FOUND && read.data() != null) {
				disk = read.data();
				cacheLastKnownDisk(readKey, disk);
			} else {
				return pending.snapshot();
			}
		}
		TrackListData baseline = pending.blockedBaseline() != null
			? pending.blockedBaseline()
			: blockedDisplayBaseline.get(key);
		if (baseline == null) {
			return pending.snapshot();
		}
		return mergeUserEditsOntoDisk(baseline, pending.snapshot(), disk);
	}

	private long nowMs() {
		return clockMs.getAsLong();
	}

	private boolean isWriteBackoffActive() {
		return nowMs() - lastWriteFailureAtMs < WRITE_RETRY_BACKOFF_MS;
	}

	private boolean isReadBackoffActive() {
		return nowMs() - lastReadFailureAtMs < READ_RETRY_BACKOFF_MS;
	}

	private boolean canAttemptWrite() {
		return !testSimulateWriteFailure && !isWriteBackoffActive();
	}

	private boolean consumeSimulatedWriteFailure() {
		if (testSimulateWriteFailure) {
			return true;
		}
		if (testDiskWritesToFail > 0) {
			testDiskWritesToFail--;
			return true;
		}
		if (testWritesBeforeFailure >= 0) {
			if (testWritesBeforeFailure == 0) {
				testWritesBeforeFailure = -1;
				return true;
			}
			testWritesBeforeFailure--;
		}
		return false;
	}

	private void recordWriteFailure() {
		lastWriteFailureAtMs = nowMs();
	}

	private void recordReadFailure() {
		lastReadFailureAtMs = nowMs();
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
		if (!canWriteProjectKey(projectKey)) {
			TimelinePerfSampler.recordPersistRequested();
			TimelinePerfSampler.recordPersistDeferred();
			queuePendingWrite(projectKey, data, retireKeyFor(projectKey));
			return false;
		}
		String retire = retireKeyFor(projectKey);
		if (!persistProjectEntryToDisk(projectKey, data, retire)) {
			queuePendingWrite(projectKey, data, retire);
			recordWriteFailure();
			return false;
		}
		clearPendingWrite(projectKey);
		clearRetiredIdentityCaches(retire);
		lastWriteFailureAtMs = 0L;
		return true;
	}

	private @org.jspecify.annotations.Nullable String retireKeyFor(String projectKey) {
		PendingUiWrite pending = pendingWrites.get(projectKey);
		return pending != null ? pending.retireProjectKey() : null;
	}

	private void queuePendingWrite(
		String projectKey,
		TrackListData data,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		PendingUiWrite existing = pendingWrites.get(projectKey);
		String retire = retireProjectKey != null
			? retireProjectKey
			: (existing != null ? existing.retireProjectKey() : null);
		pendingWrites.put(projectKey, new PendingUiWrite(true, data, null, retire));
	}

	private void queueBlockedDelta(
		String projectKey,
		TrackListData live,
		TrackListData baseline,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		PendingUiWrite existing = pendingWrites.get(projectKey);
		String retire = retireProjectKey != null
			? retireProjectKey
			: (existing != null ? existing.retireProjectKey() : null);
		pendingWrites.put(projectKey, new PendingUiWrite(false, live, baseline, retire));
	}

	private void clearPendingWrite(String projectKey) {
		pendingWrites.remove(projectKey);
	}

	private void clearRetiredIdentityCaches(@org.jspecify.annotations.Nullable String retireKey) {
		if (retireKey == null || retireKey.isBlank()) {
			return;
		}
		lastKnownDiskByKey.remove(retireKey);
		persistBlockedKeys.remove(retireKey);
		blockedDisplayBaseline.remove(retireKey);
		pendingWrites.remove(retireKey);
	}

	private boolean persistProjectEntryToDisk(
		String projectKey,
		TrackListData data,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		testDiskPersistAttempts++;
		TimelinePerfSampler.recordPersistRequested();
		long persistStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
		boolean succeeded = false;
		try {
			succeeded = persistProjectEntryToDiskBody(projectKey, data, retireProjectKey);
			return succeeded;
		} finally {
			if (persistStart != 0L) {
				TimelinePerfSampler.recordPersistDuration(System.nanoTime() - persistStart);
			}
			if (succeeded) {
				TimelinePerfSampler.recordPersistSucceeded();
			}
		}
	}

	private boolean persistProjectEntryToDiskBody(
		String projectKey,
		TrackListData data,
		@org.jspecify.annotations.Nullable String retireProjectKey
	) {
		if (!canAttemptWrite() || persistBlockedKeys.contains(projectKey)) {
			TimelinePerfSampler.recordPersistDeferred();
			return false;
		}
		if (consumeSimulatedWriteFailure()) {
			recordWriteFailure();
			TimelinePerfSampler.recordPersistFailed();
			return false;
		}
		try {
			FileReadResult fileRead = readUiConfigFromDiskRaw();
			if (fileRead.status() == UiStateLoadStatus.IO_FAILED) {
				recordWriteFailure();
				TimelinePerfSampler.recordPersistFailed();
				return false;
			}
			UiConfig cfg = fileRead.config();
			cfg.projects.put(projectKey, data);
			if (retireProjectKey != null && !retireProjectKey.isBlank()) {
				cfg.projects.remove(retireProjectKey);
			}
			long diskWriteStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
			boolean wrote = false;
			try {
				persistConfigAtomically(cfg);
				wrote = true;
			} finally {
				if (diskWriteStart != 0L) {
					TimelinePerfSampler.recordDiskWriteAttempt(System.nanoTime() - diskWriteStart, wrote);
				}
			}
			cacheLastKnownDisk(projectKey, data);
			return true;
		} catch (IOException e) {
			LOGGER.warn("写入 timeline UI 状态失败: {}", filePath, e);
			recordWriteFailure();
			TimelinePerfSampler.recordPersistFailed();
			return false;
		}
	}

	private void cacheLastKnownDisk(String projectKey, TrackListData data) {
		if (data != null) {
			lastKnownDiskByKey.put(projectKey, cloneTrackListData(data));
		}
	}

	private static TrackListData cloneTrackListData(TrackListData source) {
		TrackListData d = new TrackListData();
		d.trackHeaderWidthPx = source.trackHeaderWidthPx;
		d.audioRowHeightPx = source.audioRowHeightPx;
		d.locked = source.locked != null ? source.locked.clone() : null;
		d.customNames = source.customNames != null ? new HashMap<>(source.customNames) : new HashMap<>();
		d.collapsedGroupRows = source.collapsedGroupRows != null
			? new HashSet<>(source.collapsedGroupRows) : new HashSet<>();
		d.visibleByRowId = source.visibleByRowId != null
			? new HashMap<>(source.visibleByRowId) : new HashMap<>();
		if (source.visible != null) {
			d.visible = source.visible.clone();
		}
		return d;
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
			if (testThrowDuringAtomicWrite) {
				throw new IOException("testThrowDuringAtomicWrite");
			}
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

	private FileReadResult readUiConfigFromDiskRaw() throws IOException {
		testDiskReadAttempts++;
		return readUiConfigFromDiskRawBody();
	}

	private FileReadResult readUiConfigFromDiskRawBody() throws IOException {
		if (testSimulateDiskReadFailure) {
			recordReadFailure();
			throw new IOException("testSimulateDiskReadFailure");
		}
		String json;
		long readStart = TimelinePerfSampler.isEnabled() ? System.nanoTime() : 0L;
		try {
			json = Files.readString(filePath, StandardCharsets.UTF_8);
		} catch (NoSuchFileException missing) {
			return new FileReadResult(UiStateLoadStatus.NOT_FOUND, new UiConfig());
		} finally {
			if (readStart != 0L) {
				TimelinePerfSampler.recordDiskRead(System.nanoTime() - readStart);
			}
		}
		UiConfig cfg;
		try {
			cfg = GSON.fromJson(json, UiConfig.class);
		} catch (JsonSyntaxException parse) {
			logReadFailureThrottled("解析 timeline UI 状态失败: " + filePath, parse);
			if (!backupCorruptUiFile()) {
				throw new IOException("损坏的 UI 配置文件无法备份，保留原文件", parse);
			}
			return new FileReadResult(UiStateLoadStatus.CORRUPT_RECOVERED, new UiConfig());
		}
		if (cfg == null) {
			logReadFailureThrottled("UI 配置根对象为空: " + filePath, null);
			if (!backupCorruptUiFile()) {
				throw new IOException("损坏的 UI 配置文件无法备份，保留原文件");
			}
			return new FileReadResult(UiStateLoadStatus.CORRUPT_RECOVERED, new UiConfig());
		}
		normalizeUiConfig(cfg);
		return new FileReadResult(UiStateLoadStatus.FOUND, cfg);
	}

	private void logReadFailureThrottled(String message, @org.jspecify.annotations.Nullable Throwable t) {
		long now = nowMs();
		if (now - lastReadFailureLogAtMs >= READ_RETRY_BACKOFF_MS) {
			if (t != null) {
				LOGGER.warn(message, t);
			} else {
				LOGGER.warn(message);
			}
			lastReadFailureLogAtMs = now;
		}
	}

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
				filePath.getFileName() + ".corrupt." + nowMs());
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
		migrateLegacyTimelineTrackList(cfg);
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
		PersistedRead read = readPersistedDataForKeyWithStatus(projectKey);
		return read.data() != null
			? read.data().trackHeaderWidthPx
			: TimelineLayout.TRACK_LABEL_WIDTH;
	}

	boolean hasPendingSnapshot(String projectKey) {
		return pendingWrites.containsKey(projectKey);
	}

	void setSimulateWriteFailure(boolean simulate) {
		this.testSimulateWriteFailure = simulate;
		if (!simulate) {
			lastWriteFailureAtMs = 0L;
		}
	}

	void setTestSimulateDiskReadFailure(boolean simulate) {
		this.testSimulateDiskReadFailure = simulate;
		if (!simulate) {
			lastReadFailureAtMs = 0L;
		}
	}

	void setTestThrowDuringAtomicWrite(boolean simulate) {
		this.testThrowDuringAtomicWrite = simulate;
	}

	void setTestSimulateBackupMoveFailure(boolean simulate) {
		this.testSimulateBackupMoveFailure = simulate;
	}

	void setTestDiskWritesToFail(int count) {
		this.testDiskWritesToFail = Math.max(0, count);
	}

	void setTestWritesBeforeFailure(int count) {
		this.testWritesBeforeFailure = count;
	}

	boolean isPendingReadyForTests(String projectKey) {
		PendingUiWrite pending = pendingWrites.get(projectKey);
		return pending != null && pending.ready();
	}

	float readPersistedAudioRowHeight(String projectKey) {
		PersistedRead read = readPersistedDataForKeyWithStatus(projectKey);
		return read.data() != null ? read.data().audioRowHeightPx : TimelineLayout.ROW_HEIGHT;
	}

	@org.jspecify.annotations.Nullable String readPersistedCustomName(String projectKey, int row) {
		PersistedRead read = readPersistedDataForKeyWithStatus(projectKey);
		if (read.data() == null || read.data().customNames == null) {
			return null;
		}
		return read.data().customNames.get(row);
	}

	boolean readPersistedLocked(String projectKey, int row) {
		PersistedRead read = readPersistedDataForKeyWithStatus(projectKey);
		if (read.data() == null || read.data().locked == null || row < 0 || row >= read.data().locked.length) {
			return false;
		}
		return read.data().locked[row];
	}

	boolean readPersistedCollapsed(String projectKey, int row) {
		PersistedRead read = readPersistedDataForKeyWithStatus(projectKey);
		return read.data() != null
			&& read.data().collapsedGroupRows != null
			&& read.data().collapsedGroupRows.contains(row);
	}

	@org.jspecify.annotations.Nullable Boolean readPersistedVisible(String projectKey, String rowId) {
		PersistedRead read = readPersistedDataForKeyWithStatus(projectKey);
		if (read.data() == null || read.data().visibleByRowId == null) {
			return null;
		}
		return read.data().visibleByRowId.get(rowId);
	}

	boolean hasPersistedProjectForTests(String projectKey) {
		return readPersistedDataForKeyWithStatus(projectKey).status() == UiStateLoadStatus.FOUND;
	}

	void setClockMsForTests(LongSupplier clock) {
		this.clockMs = clock != null ? clock : System::currentTimeMillis;
	}

	void resetTestDiskPersistAttempts() {
		testDiskPersistAttempts = 0;
	}

	void resetTestDiskReadAttempts() {
		testDiskReadAttempts = 0;
	}

	int testDiskPersistAttempts() {
		return testDiskPersistAttempts;
	}

	int testDiskReadAttempts() {
		return testDiskReadAttempts;
	}

	boolean isDirtyForTests() {
		return dirty;
	}

	boolean isPersistBlockedForTests(String projectKey) {
		return persistBlockedKeys.contains(projectKey);
	}

	@org.jspecify.annotations.Nullable String pendingRetireKeyForTests(String projectKey) {
		PendingUiWrite p = pendingWrites.get(projectKey);
		return p != null ? p.retireProjectKey() : null;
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
		PendingUiWrite pending = pendingWrites.get(key);
		if (pending != null) {
			applyTrackListData(state, pending.snapshot());
			return;
		}
		PersistedRead read = readPersistedDataForKeyWithStatus(key);
		switch (read.status()) {
			case FOUND -> {
				applyTrackListData(state, read.data());
				if (read.data() != null) {
					cacheLastKnownDisk(key, read.data());
				}
				clearPersistBlock(key);
			}
			case NOT_FOUND, CORRUPT_RECOVERED -> {
				state.resetToFreshUiDefaults();
				clearPersistBlock(key);
			}
			case IO_FAILED -> {
				TrackListData cached = lastKnownDiskByKey.get(key);
				if (cached != null) {
					applyTrackListData(state, cached);
				} else {
					state.resetToFreshUiDefaults();
				}
				persistBlockedKeys.add(key);
			}
		}
	}

	private static void applyTrackListData(TimelineTrackListState state, TrackListData data) {
		TrackListData normalized = normalizeTrackListData(data);
		if (normalized == null) {
			state.resetToFreshUiDefaults();
			return;
		}
		state.applyPersistedState(
			normalized.trackHeaderWidthPx,
			normalized.audioRowHeightPx,
			null,
			normalized.locked,
			normalized.customNames,
			normalized.collapsedGroupRows
		);
		state.applyVisibleByRowId(normalized.visibleByRowId);
	}

	private PersistedRead readPersistedDataForKeyWithStatus(String key) {
		try {
			FileReadResult fileRead = readUiConfigFromDiskRaw();
			if (fileRead.status() == UiStateLoadStatus.CORRUPT_RECOVERED) {
				return new PersistedRead(UiStateLoadStatus.CORRUPT_RECOVERED, null);
			}
			if (fileRead.status() == UiStateLoadStatus.NOT_FOUND) {
				return new PersistedRead(UiStateLoadStatus.NOT_FOUND, null);
			}
			UiConfig cfg = fileRead.config();
			TrackListData d = cfg.projects.get(key);
			if (d == null && PROJECT_KEY_DEFAULT.equals(key)) {
				d = cfg.projects.get(PROJECT_KEY_DEFAULT);
			}
			if (d == null) {
				return new PersistedRead(UiStateLoadStatus.NOT_FOUND, null);
			}
			return new PersistedRead(UiStateLoadStatus.FOUND, normalizeTrackListData(d));
		} catch (IOException e) {
			logReadFailureThrottled("读取 timeline UI 状态失败: " + filePath, e);
			recordReadFailure();
			return new PersistedRead(UiStateLoadStatus.IO_FAILED, null);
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

	static int hashTrackListData(TrackListData d) {
		int h = Float.hashCode(d.trackHeaderWidthPx);
		h = 31 * h + Float.hashCode(d.audioRowHeightPx);
		h = 31 * h + Arrays.hashCode(d.locked);
		h = 31 * h + (d.customNames != null ? d.customNames.hashCode() : 0);
		h = 31 * h + (d.collapsedGroupRows != null ? d.collapsedGroupRows.hashCode() : 0);
		h = 31 * h + (d.visibleByRowId != null ? d.visibleByRowId.hashCode() : 0);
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