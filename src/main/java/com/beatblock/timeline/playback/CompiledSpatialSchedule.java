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

		/**
		 * True when compile produced a multi-participant schedule the runtime must consume.
		 * Zero span (all blocks simultaneous after MID/LAST shrink) is still a valid result (BB-425).
		 */
		public boolean hasPropagation() {
			return table != null && table.offsets().size() > 1;
		}
}
