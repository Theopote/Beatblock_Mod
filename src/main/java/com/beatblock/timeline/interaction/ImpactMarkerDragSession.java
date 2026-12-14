package com.beatblock.timeline.interaction;

import com.beatblock.timeline.editing.AnimationEventSnapshot;
import org.jspecify.annotations.Nullable;

/** Snapshot at Impact-marker drag start (AE.1.3). */
public final class ImpactMarkerDragSession {

	private final String trackId;
	private final String clipId;
	private final String eventId;
	private final AnimationEventSnapshot before;

	public ImpactMarkerDragSession(
		String trackId,
		String clipId,
		String eventId,
		AnimationEventSnapshot before
	) {
		this.trackId = trackId != null ? trackId : "";
		this.clipId = clipId != null ? clipId : "";
		this.eventId = eventId != null ? eventId : "";
		this.before = before;
	}

	public String trackId() {
		return trackId;
	}

	public String clipId() {
		return clipId;
	}

	public String eventId() {
		return eventId;
	}

	public @Nullable AnimationEventSnapshot before() {
		return before;
	}
}