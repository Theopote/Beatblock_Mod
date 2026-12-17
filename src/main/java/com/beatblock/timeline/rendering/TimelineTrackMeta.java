package com.beatblock.timeline.rendering;

import com.beatblock.ui.i18n.BBTexts;

/**
 * 轨道行元数据：默认名称、层级（一级轨道 / 子轨道），与 TimelineLayout.CONTENT_ROW_COUNT 对应。
 *
 * <p>音频子轨支持最多 {@link #MAX_AUDIO_SUB_ROWS} 条动态轨道（由 TrackRegistry 填充）。
 * 固定分组顺序：音频组 -> 节奏特征组 -> 动作组。</p>
 */
public final class TimelineTrackMeta {

	public static final int NO_PARENT = -1;

	/** 音频子轨最大槽数（动态分配，实际使用数由 TrackRegistry 决定）。 */
	public static final int MAX_AUDIO_SUB_ROWS = 16;

	// ── 固定行索引 ──────────────────────────────────────────────────────────
	public static final int ROW_AUDIO_GROUP     = 0;
	/** 动态音频子轨占据行 1 … 1+MAX_AUDIO_SUB_ROWS-1 */
	public static final int ROW_AUDIO_SUBS_START = 1;
	public static final int ROW_AUDIO_SUBS_END   = ROW_AUDIO_SUBS_START + MAX_AUDIO_SUB_ROWS - 1;

	public static final int ROW_ANIMATION_GROUP = ROW_AUDIO_SUBS_END + 1;
	public static final int MAX_ANIMATION_SUB_ROWS = 16;
	public static final int ROW_ANIM_FEATURES_START = ROW_ANIMATION_GROUP + 1;
	public static final int ROW_ANIM_FEATURES_END = ROW_ANIM_FEATURES_START + MAX_ANIMATION_SUB_ROWS - 1;
	public static final int ROW_ACTION_GROUP    = ROW_ANIM_FEATURES_END + 1;
	public static final int ROW_ANIM_BLOCK      = ROW_ACTION_GROUP + 1;
	public static final int ROW_ANIM_AUTO       = ROW_ANIM_BLOCK + 1;
	/** EE.1: user animation tracks (document-backed {@link com.beatblock.timeline.DynamicAnimationTrackSupport}). */
	public static final int MAX_DYNAMIC_ANIMATION_ROWS = 32;
	public static final int ROW_DYNAMIC_ANIM_START = ROW_ANIM_AUTO + 1;
	public static final int ROW_DYNAMIC_ANIM_END = ROW_DYNAMIC_ANIM_START + MAX_DYNAMIC_ANIMATION_ROWS - 1;
	/** 动态建造图层轨槽位（最多 {@link #MAX_BUILD_LAYER_ROWS} 条）。 */
	public static final int MAX_BUILD_LAYER_ROWS = 16;
	public static final int ROW_BUILD_LAYER_START = ROW_DYNAMIC_ANIM_END + 1;
	public static final int ROW_BUILD_LAYER_END   = ROW_BUILD_LAYER_START + MAX_BUILD_LAYER_ROWS - 1;
	public static final int ROW_CAMERA          = ROW_BUILD_LAYER_END + 1;
	public static final int ROW_GLOBAL_EVENT    = ROW_CAMERA + 1;

	/** 总行槽数（最大值，含所有音频子轨槽位）。 */
	private static final int ROW_COUNT = ROW_GLOBAL_EVENT + 1;

	private static final String[] DEFAULT_NAME_KEYS = new String[ROW_COUNT];
	/** 父行索引，NO_PARENT 表示一级轨道（或组标题） */
	private static final int[] PARENT_ROW = new int[ROW_COUNT];

	static {
		DEFAULT_NAME_KEYS[ROW_AUDIO_GROUP]     = "beatblock.track.default.audio_clips";
		DEFAULT_NAME_KEYS[ROW_ANIMATION_GROUP] = "beatblock.track.default.rhythm_features";
		DEFAULT_NAME_KEYS[ROW_ACTION_GROUP]    = "beatblock.track.default.action";
		DEFAULT_NAME_KEYS[ROW_ANIM_BLOCK]      = "beatblock.track.default.block_animation";
		DEFAULT_NAME_KEYS[ROW_ANIM_AUTO]       = "beatblock.track.default.auto_animation";
		for (int i = ROW_BUILD_LAYER_START; i <= ROW_BUILD_LAYER_END; i++) {
			DEFAULT_NAME_KEYS[i] = "beatblock.track.default.build_layer_slot";
		}
		DEFAULT_NAME_KEYS[ROW_CAMERA]          = "beatblock.track.default.camera";
		DEFAULT_NAME_KEYS[ROW_GLOBAL_EVENT]    = "beatblock.track.default.events";

		PARENT_ROW[ROW_AUDIO_GROUP] = NO_PARENT;
		for (int i = ROW_AUDIO_SUBS_START; i <= ROW_AUDIO_SUBS_END; i++) {
			PARENT_ROW[i] = ROW_AUDIO_GROUP;
		}
		PARENT_ROW[ROW_ANIMATION_GROUP] = NO_PARENT;
		for (int i = ROW_ANIM_FEATURES_START; i <= ROW_ANIM_FEATURES_END; i++) {
			PARENT_ROW[i] = ROW_ANIMATION_GROUP;
		}
		PARENT_ROW[ROW_ACTION_GROUP]    = NO_PARENT;
		PARENT_ROW[ROW_ANIM_BLOCK]      = ROW_ACTION_GROUP;
		PARENT_ROW[ROW_CAMERA]          = ROW_ACTION_GROUP;
		PARENT_ROW[ROW_ANIM_AUTO]       = ROW_ACTION_GROUP;
		for (int i = ROW_DYNAMIC_ANIM_START; i <= ROW_DYNAMIC_ANIM_END; i++) {
			PARENT_ROW[i] = ROW_ACTION_GROUP;
			DEFAULT_NAME_KEYS[i] = "beatblock.track.default.dynamic_animation_slot";
		}
		for (int i = ROW_BUILD_LAYER_START; i <= ROW_BUILD_LAYER_END; i++) {
			PARENT_ROW[i] = ROW_ACTION_GROUP;
		}
		PARENT_ROW[ROW_GLOBAL_EVENT]    = NO_PARENT;
	}

	public static String getDefaultName(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= DEFAULT_NAME_KEYS.length) return "";
		String key = DEFAULT_NAME_KEYS[rowIndex];
		return key != null && !key.isBlank() ? BBTexts.get(key) : "";
	}

	public static boolean isGroupRow(int rowIndex) {
		return rowIndex == ROW_AUDIO_GROUP || rowIndex == ROW_ANIMATION_GROUP || rowIndex == ROW_ACTION_GROUP;
	}

	/** 是否是动态音频子轨槽位（行 ROW_AUDIO_SUBS_START … ROW_AUDIO_SUBS_END）。 */
	public static boolean isAudioSubRow(int rowIndex) {
		return rowIndex >= ROW_AUDIO_SUBS_START && rowIndex <= ROW_AUDIO_SUBS_END;
	}

	/** 音频子轨的槽序号（0-based），非音频子轨返回 -1。 */
	public static int audioSubRowSlot(int rowIndex) {
		if (!isAudioSubRow(rowIndex)) return -1;
		return rowIndex - ROW_AUDIO_SUBS_START;
	}

	public static boolean isAnimationFeatureSubRow(int rowIndex) {
		return rowIndex >= ROW_ANIM_FEATURES_START && rowIndex <= ROW_ANIM_FEATURES_END;
	}

	public static int animationFeatureSubRowSlot(int rowIndex) {
		if (!isAnimationFeatureSubRow(rowIndex)) return -1;
		return rowIndex - ROW_ANIM_FEATURES_START;
	}

	public static boolean isBuildLayerSubRow(int rowIndex) {
		return rowIndex >= ROW_BUILD_LAYER_START && rowIndex <= ROW_BUILD_LAYER_END;
	}

	public static int buildLayerSubRowSlot(int rowIndex) {
		if (!isBuildLayerSubRow(rowIndex)) return -1;
		return rowIndex - ROW_BUILD_LAYER_START;
	}

	public static boolean isDynamicAnimationSubRow(int rowIndex) {
		return rowIndex >= ROW_DYNAMIC_ANIM_START && rowIndex <= ROW_DYNAMIC_ANIM_END;
	}

	public static int dynamicAnimationSubRowSlot(int rowIndex) {
		if (!isDynamicAnimationSubRow(rowIndex)) return -1;
		return rowIndex - ROW_DYNAMIC_ANIM_START;
	}

	/** 是否有父轨道（是否为子轨道，需要缩进显示） */
	public static boolean hasParent(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= PARENT_ROW.length) return false;
		return PARENT_ROW[rowIndex] != NO_PARENT;
	}

	public static int getParentRowIndex(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= PARENT_ROW.length) return NO_PARENT;
		return PARENT_ROW[rowIndex];
	}

	/**
	 * 轨道「类型」列文案：音频组与子轨、动画组与子轨、摄像机、事件（用于时间线左侧表头）。
	 */
	public static String getCategoryTypeLabel(int rowIndex) {
		if (rowIndex < 0 || rowIndex >= DEFAULT_NAME_KEYS.length) return "";
		if (rowIndex == ROW_AUDIO_GROUP) return BBTexts.get("beatblock.track.type.audio_clip");
		if (isAudioSubRow(rowIndex)) return BBTexts.get("beatblock.track.type.feature");
		if (rowIndex == ROW_ANIMATION_GROUP) return BBTexts.get("beatblock.track.type.feature");
		if (rowIndex == ROW_ACTION_GROUP) return BBTexts.get("beatblock.track.type.action");
		if (rowIndex == ROW_ANIM_BLOCK || rowIndex == ROW_ANIM_AUTO) return BBTexts.get("beatblock.track.type.animation");
		if (isDynamicAnimationSubRow(rowIndex)) return BBTexts.get("beatblock.track.type.animation");
		if (isBuildLayerSubRow(rowIndex)) return BBTexts.get("beatblock.track.type.build_layer");
		if (isAnimationFeatureSubRow(rowIndex)) return BBTexts.get("beatblock.track.type.animation_control");
		if (rowIndex == ROW_CAMERA) return BBTexts.get("beatblock.track.type.camera");
		if (rowIndex == ROW_GLOBAL_EVENT) return BBTexts.get("beatblock.track.type.event");
		return "";
	}
}
