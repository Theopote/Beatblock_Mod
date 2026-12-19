package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowIds;

import java.util.*;

import imgui.type.ImString;
import org.jspecify.annotations.Nullable;

/**
 * 轨道列表左侧状态：每行的「可见」「锁定」、可自定义轨道名称，与 TimelineLayout.CONTENT_ROW_COUNT 对应。
 */
public final class TimelineTrackListState {

	@FunctionalInterface
	public interface DocumentTrackFlagHandler {
		void apply(String trackId, boolean enabled, boolean muted, boolean soloed, boolean locked);
	}

	@FunctionalInterface
	public interface DocumentTrackRenameHandler {
		void rename(String trackId, String newName);
	}

	private static final int RENAME_BUFFER_SIZE = 64;

	private final boolean[] visible = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
	private final boolean[] locked = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
	private final boolean[] muted = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
	private final boolean[] soloed = new boolean[TimelineLayout.CONTENT_ROW_COUNT];
	private final Map<Integer, String> customNames = new HashMap<>();
	/** 正在编辑名称的行，-1 表示未在编辑 */
	private int editingRowIndex = -1;
	/** EE-116 / EE-205: document-backed rename target; null for row-index custom names. */
	private @Nullable String editingTrackId;
	/** EE-205: stable row id for rename UI widgets (extension rows). */
	private @Nullable String editingRowId;
	/** EE-207: per stable row id UI visibility (extension / id-backed rows). */
	private final Map<String, Boolean> visibleByRowId = new HashMap<>();
	private final ImString renameBuffer = new ImString(RENAME_BUFFER_SIZE);

	/** 轨道头区域宽度（可拖动分割线调整），像素 */
	private float trackHeaderWidthPx = 220f;
	private static final float TRACK_HEADER_WIDTH_MIN = 160f;
	private static final float TRACK_HEADER_WIDTH_MAX = 420f;
	/** Matches {@link TimelineUiStateStore} persisted audio-row height floor. */
	private static final float AUDIO_ROW_HEIGHT_MIN = 16f;
	private static final float AUDIO_ROW_HEIGHT_MAX = 64f;
	private static final float AUDIO_ROW_HEIGHT_DEFAULT = TimelineLayout.ROW_HEIGHT;

	/** Content-row height (audio, camera, animation, VFX). Group headers stay fixed. */
	private float audioRowHeightPx = TimelineLayout.ROW_HEIGHT;

	/** 已折叠的组轨道行号（0=音频，5=动画），折叠后其子轨道不显示 */
	private final Set<Integer> collapsedGroupRows = new HashSet<>();

	private List<DynamicRowBinding> frameDynamicRows = List.of();
	private @Nullable DocumentTrackFlagHandler documentTrackFlagHandler;

	private record DynamicRowBinding(
		String trackId,
		boolean enabled,
		boolean muted,
		boolean soloed,
		boolean locked
	) {}
	private @Nullable DocumentTrackRenameHandler documentTrackRenameHandler;

	public TimelineTrackListState() {
        Arrays.fill(visible, true);
	}

	/** EE-210: factory-default UI before any project-specific persisted state is applied. */
	public void resetToFreshUiDefaults() {
		cancelEditingSession();
		Arrays.fill(visible, true);
		Arrays.fill(locked, false);
		Arrays.fill(muted, false);
		Arrays.fill(soloed, false);
		customNames.clear();
		collapsedGroupRows.clear();
		visibleByRowId.clear();
		trackHeaderWidthPx = 220f;
		audioRowHeightPx = AUDIO_ROW_HEIGHT_DEFAULT;
		frameDynamicRows = List.of();
	}

	public void setDocumentTrackFlagHandler(@Nullable DocumentTrackFlagHandler handler) {
		this.documentTrackFlagHandler = handler;
	}

	public void setDocumentTrackRenameHandler(@Nullable DocumentTrackRenameHandler handler) {
		this.documentTrackRenameHandler = handler;
	}

	/** Binds document track flags for the current render frame (dynamic animation rows). */
	public void beginDocumentFrame(@Nullable Timeline timeline, @Nullable List<TrackDefinition> dynamicTracks) {
		if (timeline == null || dynamicTracks == null || dynamicTracks.isEmpty()) {
			frameDynamicRows = List.of();
			pruneVisibleByRowIdForTracks(List.of());
			if (editingTrackId != null) {
				cancelEditingSession();
			}
			return;
		}
		List<DynamicRowBinding> bindings = new ArrayList<>();
		for (TrackDefinition def : dynamicTracks) {
			String id = def.getKey();
			Track track = id != null ? timeline.getTrack(id) : null;
			if (track == null || !DynamicAnimationTrackSupport.isDynamicAnimationTrack(track)) {
				continue;
			}
			bindings.add(new DynamicRowBinding(
				track.getId(), track.isEnabled(), track.isMuted(), track.isSoloed(), track.isLocked()));
		}
		frameDynamicRows = List.copyOf(bindings);
		java.util.List<String> dynamicIds = new java.util.ArrayList<>(bindings.size());
		for (DynamicRowBinding b : bindings) {
			dynamicIds.add(b.trackId());
		}
		pruneVisibleByRowIdForTracks(dynamicIds);
		if (editingTrackId != null && !isEditingTrackStillBound()) {
			cancelEditingSession();
		}
	}

	/** Project switch / empty timeline: drop rename UI without renaming. */
	public void cancelEditingSession() {
		editingRowIndex = -1;
		editingTrackId = null;
		editingRowId = null;
		renameBuffer.set("");
	}

	private boolean isEditingTrackStillBound() {
		if (editingTrackId == null) {
			return editingRowIndex >= 0;
		}
		if (bindingForTrackId(editingTrackId) == null) {
			return false;
		}
		if (editingRowIndex >= 0 && TimelineTrackMeta.isDynamicAnimationSubRow(editingRowIndex)) {
			DynamicRowBinding atRow = bindingForDynamicRow(editingRowIndex);
			return atRow != null && editingTrackId.equals(atRow.trackId());
		}
		return true;
	}

	private @Nullable DynamicRowBinding bindingForTrackId(@Nullable String trackId) {
		if (trackId == null) {
			return null;
		}
		for (DynamicRowBinding binding : frameDynamicRows) {
			if (trackId.equals(binding.trackId())) {
				return binding;
			}
		}
		return null;
	}

	private @Nullable DynamicRowBinding bindingForDynamicRow(int rowIndex) {
		if (!TimelineTrackMeta.isDynamicAnimationSubRow(rowIndex)) {
			return null;
		}
		int slot = TimelineTrackMeta.dynamicAnimationSubRowSlot(rowIndex);
		if (slot < 0 || slot >= frameDynamicRows.size()) {
			return null;
		}
		return frameDynamicRows.get(slot);
	}

	public boolean isVisible(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= visible.length) return true;
		return visible[rowIndex];
	}

	public void setVisible(int rowIndex, boolean v) {
		if (rowIndex >= 0 && rowIndex < visible.length) visible[rowIndex] = v;
	}

	public void toggleVisible(int rowIndex) {
		if (rowIndex >= 0 && rowIndex < visible.length) visible[rowIndex] = !visible[rowIndex];
	}

	public boolean isLocked(int rowIndex) {
		DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
		if (binding != null) {
			return binding.locked();
		}
		if (rowIndex < 0 || rowIndex >= locked.length) return false;
		if (TimelineTrackMeta.isAudioSubRow(rowIndex) && locked[TimelineTrackMeta.ROW_AUDIO_GROUP]) {
			return true;
		}
		if (TimelineTrackMeta.isAnimationFeatureSubRow(rowIndex) && locked[TimelineTrackMeta.ROW_ANIMATION_GROUP]) {
			return true;
		}
		if ((rowIndex == TimelineTrackMeta.ROW_ANIM_BLOCK || rowIndex == TimelineTrackMeta.ROW_ANIM_AUTO)
			&& locked[TimelineTrackMeta.ROW_ACTION_GROUP]) {
			return true;
		}
		return locked[rowIndex];
	}

	public void setLocked(int rowIndex, boolean v) {
		if (rowIndex >= 0 && rowIndex < locked.length) locked[rowIndex] = v;
	}

	public void toggleLocked(int rowIndex) {
		DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
		if (binding != null && documentTrackFlagHandler != null) {
			documentTrackFlagHandler.apply(
				binding.trackId(), binding.enabled(), binding.muted(), binding.soloed(), !binding.locked());
			return;
		}
		if (rowIndex >= 0 && rowIndex < locked.length) locked[rowIndex] = !locked[rowIndex];
	}

	// ── 静音 / 独奏 ────────────────────────────────────────────────────────

	/** 静音或独奏状态变更后调用的回调（可用于通知 StemMixer）。 */
	private Runnable muteChangeListener;

	public void setMuteChangeListener(Runnable listener) {
		this.muteChangeListener = listener;
	}

	private void fireMuteChanged() {
		if (muteChangeListener != null) muteChangeListener.run();
	}

	public boolean isMuted(int rowIndex) {
		DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
		if (binding != null) {
			return binding.muted();
		}
		if (rowIndex < 0 || rowIndex >= muted.length) return false;
		return muted[rowIndex];
	}

	public void setMuted(int rowIndex, boolean v) {
		if (rowIndex >= 0 && rowIndex < muted.length) { muted[rowIndex] = v; fireMuteChanged(); }
	}

	public void toggleMuted(int rowIndex) {
		DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
		if (binding != null && documentTrackFlagHandler != null) {
			documentTrackFlagHandler.apply(
				binding.trackId(), binding.enabled(), !binding.muted(), binding.soloed(), binding.locked());
			return;
		}
		if (rowIndex >= 0 && rowIndex < muted.length) { muted[rowIndex] = !muted[rowIndex]; fireMuteChanged(); }
	}

	public boolean isSoloed(int rowIndex) {
		DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
		if (binding != null) {
			return binding.soloed();
		}
		if (rowIndex < 0 || rowIndex >= soloed.length) return false;
		return soloed[rowIndex];
	}

	public void setSoloed(int rowIndex, boolean v) {
		if (rowIndex >= 0 && rowIndex < soloed.length) { soloed[rowIndex] = v; fireMuteChanged(); }
	}

	public void toggleSoloed(int rowIndex) {
		DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
		if (binding != null && documentTrackFlagHandler != null) {
			documentTrackFlagHandler.apply(
				binding.trackId(), binding.enabled(), binding.muted(), !binding.soloed(), binding.locked());
			return;
		}
		if (rowIndex >= 0 && rowIndex < soloed.length) { soloed[rowIndex] = !soloed[rowIndex]; fireMuteChanged(); }
	}

	/** 是否存在任何一条轨道处于 Solo 状态。 */
	public boolean hasAnySolo() {
		for (DynamicRowBinding binding : frameDynamicRows) {
			if (binding.soloed()) {
				return true;
			}
		}
		for (boolean s : soloed) { if (s) return true; }
		return false;
	}

	/**
	 * 综合判断：轨道是否被「有效静音」。
	 * <ul>
	 *   <li>如果该轨道自身 muted → true</li>
	 *   <li>如果存在任何 solo 轨道，但该轨道不是 solo → true</li>
	 *   <li>否则 → false</li>
	 * </ul>
	 */
	public boolean isEffectivelyMuted(int rowIndex) {
		if (isMuted(rowIndex)) return true;
        return hasAnySolo() && !isSoloed(rowIndex);
    }

	/** 当前显示名称：自定义名优先，否则用 TimelineTrackMeta 的默认名 */
	public String getDisplayName(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= TimelineLayout.CONTENT_ROW_COUNT) return "";
		String custom = customNames.get(rowIndex);
		return custom != null && !custom.isBlank() ? custom.trim() : TimelineTrackMeta.getDefaultName(rowIndex);
	}

	public void setCustomName(int rowIndex, String name) {
		if (rowIndex < 0 || rowIndex >= TimelineLayout.CONTENT_ROW_COUNT) return;
		if (name == null || name.isBlank()) {
			customNames.remove(rowIndex);
		} else {
			customNames.put(rowIndex, name.trim());
		}
	}

	public void clearCustomName(int rowIndex) {
		if (rowIndex >= 0 && rowIndex < TimelineLayout.CONTENT_ROW_COUNT) customNames.remove(rowIndex);
	}

	/** 仅返回用户自定义名；无自定义时返回 null。 */
	public @org.jspecify.annotations.Nullable String getCustomNameOrNull(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= TimelineLayout.CONTENT_ROW_COUNT) return null;
		String custom = customNames.get(rowIndex);
		return custom != null && !custom.isBlank() ? custom.trim() : null;
	}

	public int getEditingRowIndex() { return editingRowIndex; }

	public @org.jspecify.annotations.Nullable String getEditingTrackId() { return editingTrackId; }

	public @org.jspecify.annotations.Nullable String getEditingRowId() { return editingRowId; }

	public boolean isEditingVisibleRow(@Nullable String rowId) {
		return rowId != null && rowId.equals(editingRowId);
	}

	/** EE-205: start rename for a visible row (legacy or extension). */
	public void startEditingDocumentTrack(String trackId, String displayName, int legacyRowIndex) {
		if (trackId == null || !DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId)) {
			return;
		}
		editingRowId = com.beatblock.timeline.rendering.visible.TimelineVisibleRowIds.documentTrack(trackId);
		editingRowIndex = legacyRowIndex;
		editingTrackId = trackId;
		renameBuffer.set(displayName != null ? displayName : "");
	}

	public void startEditingVisibleRow(TimelineVisibleRow row, String displayName) {
		if (row == null) {
			return;
		}
		editingRowId = row.rowId();
		editingRowIndex = row.hasLegacyRowIndex() ? row.legacyRowIndex() : -1;
		editingTrackId = null;
		if (row.renameable() && row.trackId() != null
			&& DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
			editingTrackId = row.trackId();
		}
		if (editingTrackId == null && row.hasLegacyRowIndex()
			&& TimelineTrackMeta.isDynamicAnimationSubRow(row.legacyRowIndex())) {
			DynamicRowBinding binding = bindingForDynamicRow(row.legacyRowIndex());
			editingTrackId = binding != null ? binding.trackId() : null;
		}
		renameBuffer.set(displayName != null ? displayName : "");
	}

	public boolean isRowVisibleById(@Nullable String rowId, int legacyRowIndexFallback) {
		if (rowId != null && visibleByRowId.containsKey(rowId)) {
			return visibleByRowId.get(rowId);
		}
		if (legacyRowIndexFallback >= 0 && legacyRowIndexFallback < visible.length) {
			return visible[legacyRowIndexFallback];
		}
		return true;
	}

	public void toggleRowVisibleById(@Nullable String rowId, int legacyRowIndexFallback) {
		boolean next = !isRowVisibleById(rowId, legacyRowIndexFallback);
		if (rowId != null) {
			visibleByRowId.put(rowId, next);
		}
		if (legacyRowIndexFallback >= 0 && legacyRowIndexFallback < visible.length) {
			visible[legacyRowIndexFallback] = next;
		}
	}

	public Map<String, Boolean> copyVisibleByRowId() {
		return new HashMap<>(visibleByRowId);
	}

	public void applyVisibleByRowId(@Nullable Map<String, Boolean> persisted) {
		visibleByRowId.clear();
		if (persisted != null) {
			for (Map.Entry<String, Boolean> e : persisted.entrySet()) {
				if (e.getKey() != null && e.getValue() != null) {
					visibleByRowId.put(e.getKey(), e.getValue());
				}
			}
		}
	}

	/** Drop UI visibility entries for removed dynamic document tracks. */
	public void pruneVisibleByRowIdForTracks(java.util.Collection<String> activeDynamicTrackIds) {
		java.util.Set<String> active = activeDynamicTrackIds != null
			? new java.util.HashSet<>(activeDynamicTrackIds)
			: java.util.Set.of();
		visibleByRowId.entrySet().removeIf(e -> {
			String rowId = e.getKey();
			if (rowId == null || !rowId.startsWith("doc:")) {
				return false;
			}
			String trackId = rowId.substring(4);
			return DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId) && !active.contains(trackId);
		});
	}

	public boolean isDocumentDynamicTrackMuted(@Nullable String trackId) {
		DynamicRowBinding binding = bindingForTrackId(trackId);
		return binding != null && binding.muted();
	}

	public boolean isDocumentDynamicTrackSoloed(@Nullable String trackId) {
		DynamicRowBinding binding = bindingForTrackId(trackId);
		return binding != null && binding.soloed();
	}

	public boolean isDocumentDynamicTrackLocked(@Nullable String trackId) {
		DynamicRowBinding binding = bindingForTrackId(trackId);
		return binding != null && binding.locked();
	}

	public void toggleDocumentDynamicTrackMuted(@Nullable String trackId) {
		DynamicRowBinding binding = bindingForTrackId(trackId);
		if (binding != null && documentTrackFlagHandler != null) {
			documentTrackFlagHandler.apply(
				binding.trackId(), binding.enabled(), !binding.muted(), binding.soloed(), binding.locked());
		}
	}

	public void toggleDocumentDynamicTrackSoloed(@Nullable String trackId) {
		DynamicRowBinding binding = bindingForTrackId(trackId);
		if (binding != null && documentTrackFlagHandler != null) {
			documentTrackFlagHandler.apply(
				binding.trackId(), binding.enabled(), binding.muted(), !binding.soloed(), binding.locked());
		}
	}

	public void toggleDocumentDynamicTrackLocked(@Nullable String trackId) {
		DynamicRowBinding binding = bindingForTrackId(trackId);
		if (binding != null && documentTrackFlagHandler != null) {
			documentTrackFlagHandler.apply(
				binding.trackId(), binding.enabled(), binding.muted(), binding.soloed(), !binding.locked());
		}
	}

	public void startEditing(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= TimelineLayout.CONTENT_ROW_COUNT) return;
		editingRowIndex = rowIndex;
		editingTrackId = null;
		editingRowId = null;
		if (TimelineTrackMeta.isDynamicAnimationSubRow(rowIndex)) {
			DynamicRowBinding binding = bindingForDynamicRow(rowIndex);
			editingTrackId = binding != null ? binding.trackId() : null;
			if (editingTrackId != null) {
				editingRowId = TimelineVisibleRowIds.documentTrack(editingTrackId);
			}
		}
		renameBuffer.set(getDisplayName(rowIndex));
	}

	public void finishEditing(boolean save) {
		if (save && (editingRowId != null || (editingRowIndex >= 0 && editingRowIndex < TimelineLayout.CONTENT_ROW_COUNT))) {
			if (editingTrackId != null && !isEditingTrackStillBound()) {
				cancelEditingSession();
				return;
			}
			String s = renameBuffer.get();
			String trimmed = s == null ? "" : s.trim();
			if (editingTrackId != null && documentTrackRenameHandler != null && !trimmed.isBlank()) {
				documentTrackRenameHandler.rename(editingTrackId, trimmed);
			} else if (editingTrackId == null && editingRowIndex >= 0) {
				setCustomName(editingRowIndex, s == null ? "" : s);
			}
		}
		cancelEditingSession();
	}

	public ImString getRenameBuffer() { return renameBuffer; }

	public float getTrackHeaderWidth() {
		return trackHeaderWidthPx;
	}

	public void setTrackHeaderWidth(float width) {
		trackHeaderWidthPx = Math.max(TRACK_HEADER_WIDTH_MIN, Math.min(TRACK_HEADER_WIDTH_MAX, width));
	}

	public float getAudioRowHeight() {
		return audioRowHeightPx;
	}

	public float getAudioRowHeightMin() {
		return AUDIO_ROW_HEIGHT_MIN;
	}

	public float getAudioRowHeightMax() {
		return AUDIO_ROW_HEIGHT_MAX;
	}

	public float getAudioRowHeightDefault() {
		return AUDIO_ROW_HEIGHT_DEFAULT;
	}

	public void setAudioRowHeight(float height) {
		audioRowHeightPx = Math.max(AUDIO_ROW_HEIGHT_MIN, Math.min(AUDIO_ROW_HEIGHT_MAX, height));
	}

	public void adjustAudioRowHeight(float delta) {
		setAudioRowHeight(audioRowHeightPx + delta);
	}

	public void resetAudioRowHeight() {
		audioRowHeightPx = AUDIO_ROW_HEIGHT_DEFAULT;
	}

	public boolean isAudioRowHeightDefault() {
		return Math.abs(audioRowHeightPx - AUDIO_ROW_HEIGHT_DEFAULT) < 0.001f;
	}

	/** 组轨道是否已折叠（仅对组行 ROW_AUDIO_GROUP、ROW_ANIMATION_GROUP、ROW_ACTION_GROUP 有效） */
	public boolean isGroupCollapsed(int groupRowIndex) {
		return collapsedGroupRows.contains(groupRowIndex);
	}

	public void setGroupCollapsed(int groupRowIndex, boolean collapsed) {
		if (groupRowIndex == TimelineTrackMeta.ROW_AUDIO_GROUP
			|| groupRowIndex == TimelineTrackMeta.ROW_ANIMATION_GROUP
			|| groupRowIndex == TimelineTrackMeta.ROW_ACTION_GROUP) {
			if (collapsed) collapsedGroupRows.add(groupRowIndex);
			else collapsedGroupRows.remove(groupRowIndex);
		}
	}

	public void toggleGroupCollapsed(int groupRowIndex) {
		if (groupRowIndex == TimelineTrackMeta.ROW_AUDIO_GROUP
			|| groupRowIndex == TimelineTrackMeta.ROW_ANIMATION_GROUP
			|| groupRowIndex == TimelineTrackMeta.ROW_ACTION_GROUP) {
			if (collapsedGroupRows.contains(groupRowIndex)) collapsedGroupRows.remove(groupRowIndex);
			else collapsedGroupRows.add(groupRowIndex);
		}
	}

	/** 可持久化：复制可见状态数组。 */
	public boolean[] copyVisibleStates() {
		return visible.clone();
	}

	/** 可持久化：复制锁定状态数组。 */
	public boolean[] copyLockedStates() {
		return locked.clone();
	}

	/** 可持久化：复制自定义名称映射。 */
	public Map<Integer, String> copyCustomNames() {
		return new HashMap<>(customNames);
	}

	/** 可持久化：复制组折叠状态。 */
	public Set<Integer> copyCollapsedGroupRows() {
		return new HashSet<>(collapsedGroupRows);
	}

	/**
	 * 应用外部持久化状态。
	 *
	 * @param widthPx 轨道头宽度
	 * @param visibleStates 可见状态（长度不足时忽略超出部分）
	 * @param lockedStates 锁定状态（长度不足时忽略超出部分）
	 * @param names 自定义名称
	 * @param collapsedRows 折叠组行（仅接受组轨道行）
	 */
	public void applyPersistedState(
		float widthPx,
		float audioRowHeight,
		boolean[] visibleStates,
		boolean[] lockedStates,
		Map<Integer, String> names,
		Set<Integer> collapsedRows
	) {
		setTrackHeaderWidth(widthPx);
		setAudioRowHeight(audioRowHeight > 0f ? audioRowHeight : TimelineLayout.ROW_HEIGHT);

		if (visibleStates != null) {
			int n = Math.min(visible.length, visibleStates.length);
			for (int i = 0; i < n; i++) visible[i] = visibleStates[i];
		}

		if (lockedStates != null) {
			int n = Math.min(locked.length, lockedStates.length);
			for (int i = 0; i < n; i++) locked[i] = lockedStates[i];
		}

		customNames.clear();
		if (names != null) {
			for (Map.Entry<Integer, String> e : names.entrySet()) {
				Integer idx = e.getKey();
				if (idx != null && idx >= 0 && idx < TimelineLayout.CONTENT_ROW_COUNT) {
					setCustomName(idx, e.getValue());
				}
			}
		}

		collapsedGroupRows.clear();
		if (collapsedRows != null) {
			for (Integer row : collapsedRows) {
				if (row != null) setGroupCollapsed(row, true);
			}
		}
	}
}
