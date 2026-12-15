package com.beatblock.audio.analysis.accent;

/**
 * AE.2.2 phrase-level energy development. Prefer {@link #UNKNOWN} when evidence is weak.
 */
public enum PhraseDevelopment {
	STEADY,
	BUILD_UP,
	CLIMAX,
	RELEASE,
	REST,
	UNKNOWN
}
