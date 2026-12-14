package com.beatblock.timeline.interaction;

import com.beatblock.timeline.editing.AnimationEventSnapshot;
import org.jspecify.annotations.NonNull;

/**
 * Impact-marker drag session (AE.1.3 R1 / BB-353).
 * Preview lives here — authoritative params are only written on commit.
 */
public final class ImpactMarkerDragSession {

	private final String trackId;
	private final String clipId;
	private final String eventId;
	private final AnimationEventSnapshot before;
	private final double startSeconds;
	private final double durationSeconds;
	private final String animationType;
	private double previewImpactSeconds;
	private boolean previewValid;

	public ImpactMarkerDragSession(
		String trackId,
		String clipId,
		String eventId,
		@NonNull AnimationEventSnapshot before,
		double startSeconds,
		double durationSeconds,
		String animationType,
		double initialImpactSeconds
	) {
		this.trackId = trackId != null ? trackId : "";
		this.clipId = clipId != null ? clipId : "";
		this.eventId = eventId != null ? eventId : "";
		this.before = before;
		this.startSeconds = startSeconds;
		this.durationSeconds = Math.max(0.01, durationSeconds);
		this.animationType = animationType != null ? animationType : "";
		this.previewImpactSeconds = initialImpactSeconds;
		this.previewValid = true;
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

	public @NonNull AnimationEventSnapshot before() {
		return before;
	}

	public double startSeconds() {
		return startSeconds;
	}

	public double durationSeconds() {
		return durationSeconds;
	}

	public String animationType() {
		return animationType;
	}

	public double previewImpactSeconds() {
		return previewImpactSeconds;
	}

	public boolean previewValid() {
		return previewValid;
	}

	public void setPreviewImpactSeconds(double impactSeconds, boolean valid) {
		this.previewImpactSeconds = impactSeconds;
		this.previewValid = valid;
	}
}
