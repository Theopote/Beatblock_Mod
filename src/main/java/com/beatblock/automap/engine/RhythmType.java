package com.beatblock.automap.engine;

/**
 * 节奏事件类型：Kick 低频、Snare 中频、HiHat 高频；
 * {@link #UNKNOWN} 表示缺少可靠频带证据（不得伪造成 KICK）。
 */
public enum RhythmType {
	KICK,
	SNARE,
	HIHAT,
	UNKNOWN
}
