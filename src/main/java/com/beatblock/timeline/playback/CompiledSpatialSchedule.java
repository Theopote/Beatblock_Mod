package com.beatblock.timeline.playback;

import com.beatblock.automap.spatial.SpatialOffsetTable;
import org.jspecify.annotations.Nullable;

/**
 * AE.3.4 BB-420: authoritative intra-object spatial schedule produced at compile time.
 * Runtime and preview consume this instead of recomputing Propagator independently.
 */
public record CompiledSpatialSchedule(
	@Nullable SpatialOffsetTable table,
	double musicImpactTimeSeconds,
	double motionDurationSeconds,
	double anticipationSeconds
) {
	public CompiledSpatialSchedule {
		musicImpactTimeSeconds = Double.isFinite(musicImpactTimeSeconds) ? musicImpactTimeSeconds : 0.0;
		motionDurationSeconds = Math.max(0.0, motionDurationSeconds);
		anticipationSeconds = Math.max(0.0, anticipationSeconds);
	}

	public boolean hasPropagation() {
		return table != null && table.offsets().size() > 1 && table.maxDeltaSeconds() > 1e-12;
	}
}
