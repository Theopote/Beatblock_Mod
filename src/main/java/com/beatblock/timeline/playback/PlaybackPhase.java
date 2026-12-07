package com.beatblock.timeline.playback;

/**
 * Conceptual transport phases for {@link PlaybackSession}.
 * Not a parallel engine hierarchy — session maps these onto clock + audio + restore.
 */
public enum PlaybackPhase {
	STOPPED,
	PREPARING,
	PLAYING_AUDIO,
	PLAYING_SILENT,
	PAUSED,
	RECONSTRUCTING,
	FAILED
}
