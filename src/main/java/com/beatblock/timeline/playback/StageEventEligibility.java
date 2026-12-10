package com.beatblock.timeline.playback;

import com.beatblock.timeline.TimelineAnimationEvent;
import org.jspecify.annotations.Nullable;

/**
 * Shared deterministic eligibility for Expected / Preview / Playback / Export (BB-245).
 * Energy gate uses compiled event payload only — never live audio.
 */
public final class StageEventEligibility {

	private StageEventEligibility() {}

	/** {@code true} when the event may contribute to Expected state and may be dispatched. */
	public static boolean isEligible(@Nullable TimelineAnimationEvent event) {
		if (event == null) {
			return false;
		}
		return event.getPayload().passesEnergyGate();
	}

	public static boolean isEligible(@Nullable CompiledStageEvent compiled) {
		if (compiled == null || compiled.event() == null) {
			return false;
		}
		return isEligible(compiled.event());
	}
}
