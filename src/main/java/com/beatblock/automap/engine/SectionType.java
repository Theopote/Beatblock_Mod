package com.beatblock.automap.engine;

/**
 * 音乐段落类型：由结构分析（novelty / 自相似 / 重复度）得出。
 */
public enum SectionType {
	INTRO,
	VERSE,
	PRE_CHORUS,
	CHORUS,
	BRIDGE,
	BUILD,
	DROP,
	BREAK,
	OUTRO,
	/** Analyzer could not label the segment; not a fake VERSE. */
	UNKNOWN
}
