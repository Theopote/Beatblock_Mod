package com.beatblock.timeline.playback;

import com.beatblock.timeline.TimelineAnimationEvent;
import org.jspecify.annotations.Nullable;

/**
 * Shared BUILD operation classification for digest math and {@code BuildSequencer.schedule}
 * (BB-253/254). Layer presence wins over a conflicting dissolve flag.
 */
public enum BuildOpKind {
	/** Progressive place of a solid / place-block target. */
	PLACE_BUILD,
	/** Progressive clear of an existing target. */
	DISSOLVE,
	/** Progressive reveal of a captured BuildLayer (per-block captured states). */
	LAYER_REVEAL;

	/** True when visibility uses the remaining suffix (cleared prefix). */
	public boolean usesDissolveVisibility() {
		return this == DISSOLVE;
	}

	/** True when the sequencer instance should emit dissolve-style VFX. */
	public boolean usesDissolveVfx() {
		return this == DISSOLVE || this == LAYER_REVEAL;
	}

	public static BuildOpKind resolve(@Nullable CompiledStageEvent compiled) {
		if (compiled == null || compiled.event() == null) {
			return PLACE_BUILD;
		}
		if (compiled.buildLayer() != null) {
			return LAYER_REVEAL;
		}
		return resolve(compiled.event(), false);
	}

	/**
	 * @param layerPresent whether a live / compiled BuildLayer is bound for this event
	 */
	public static BuildOpKind resolve(@Nullable TimelineAnimationEvent event, boolean layerPresent) {
		if (layerPresent) {
			return LAYER_REVEAL;
		}
		if (event != null
			&& event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Build build
			&& build.dissolve()) {
			return DISSOLVE;
		}
		return PLACE_BUILD;
	}
}
