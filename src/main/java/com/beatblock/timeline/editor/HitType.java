package com.beatblock.timeline.editor;

/**
 * HitTest 结果类型。
 */
public enum HitType {
	EVENT,
	/** Musical Impact diamond on an animation duration bar (AE.1.3). */
	IMPACT_MARKER,
	CLIP,
	TRACK,
	EMPTY,
	TIME_HEADER
}
