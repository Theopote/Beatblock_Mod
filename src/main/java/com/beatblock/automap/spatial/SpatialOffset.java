package com.beatblock.automap.spatial;

/**
 * Per-participant spatial time offset from the propagation field.
 */
public record SpatialOffset(
	String participantId,
	double deltaSeconds,
	double syncKey,
	int orderIndex
) {
	public SpatialOffset {
		participantId = participantId != null ? participantId : "";
		deltaSeconds = Math.max(0.0, deltaSeconds);
		orderIndex = Math.max(0, orderIndex);
	}
}
