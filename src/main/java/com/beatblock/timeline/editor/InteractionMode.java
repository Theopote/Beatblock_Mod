package com.beatblock.timeline.editor;

/**
 * 交互状态机：当前正在进行的操作。
 */
public enum InteractionMode {
	NONE,
	DRAG_EVENT,
	/** Drag Impact marker on Musical animation bar; Start/End fixed. */
	DRAG_IMPACT_MARKER,
	/** Musical animation-bar L/R trim (event payload SoT, BB-354). */
	RESIZE_ANIMATION_EVENT,
	DRAG_CLIP,
	RESIZE_CLIP,
	PAN_VIEW,
	BOX_SELECT,
	SCRUB_TIME,
	MARKER_DRAG,
	LOOP_IN_DRAG,
	LOOP_OUT_DRAG,
	/** 拖动轨道头与内容区之间的分割线 */
	RESIZE_HEADER,
	/** 拖动编舞计划段落边界 */
	SECTION_BOUNDARY_DRAG
}
