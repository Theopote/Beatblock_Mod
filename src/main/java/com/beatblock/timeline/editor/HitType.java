package com.beatblock.timeline.editor;

/**
 * HitTest 结果类型。
 */
public enum HitType {
	EVENT,
	/** Musical Impact diamond on an animation duration bar (AE.1.3). */
	IMPACT_MARKER,
	/** Musical animation-bar left edge trim (BB-354). */
	ANIMATION_TRIM_LEFT,
	/** Musical animation-bar right edge trim (BB-354). */
	ANIMATION_TRIM_RIGHT,
	CLIP,
	TRACK,
	EMPTY,
	TIME_HEADER
}
