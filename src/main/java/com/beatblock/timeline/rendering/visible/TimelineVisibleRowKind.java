package com.beatblock.timeline.rendering.visible;

/** EE.2.1: logical visible-row category (not the same as {@link com.beatblock.timeline.TrackType}). */
public enum TimelineVisibleRowKind {
	/** Collapsible section header; no clip lane (may still bind a group track id). */
	GROUP_HEADER,
	/** Document-backed timeline track (core or user animation). */
	DOCUMENT_TRACK,
	/** Registry-derived analysis / feature lane (waveform, impulse, block feature control). */
	FEATURE_SUBTRACK,
	/** Build-layer document track row. */
	BUILD_LAYER_TRACK,
}