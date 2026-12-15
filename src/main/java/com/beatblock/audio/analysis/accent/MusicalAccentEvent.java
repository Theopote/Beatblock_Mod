package com.beatblock.audio.analysis.accent;

import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Point accent semantics derived from BeatGrid / Onset / Energy / structure (AE.2.2).
 */
public record MusicalAccentEvent(
	double timeSeconds,
	Set<MusicalAccentLabel> labels,
	double strength,
	String source,
	double confidence
) {
	public MusicalAccentEvent {
		// Set.copyOf → unmodifiable (SpotBugs EI_EXPOSE_REP).
		labels = labels != null && !labels.isEmpty()
			? Set.copyOf(labels)
			: Set.of();
		strength = clamp01(strength);
		source = source != null ? source : "";
		confidence = clamp01(confidence);
		if (!Double.isFinite(timeSeconds) || timeSeconds < 0) {
			timeSeconds = 0;
		}
	}

	public boolean has(MusicalAccentLabel label) {
		return labels.contains(label);
	}

	public static MusicalAccentEvent of(
		double timeSeconds,
		MusicalAccentLabel label,
		double strength,
		@Nullable String source,
		double confidence
	) {
		return new MusicalAccentEvent(
			timeSeconds,
			EnumSet.of(Objects.requireNonNull(label)),
			strength,
			source,
			confidence
		);
	}

	private static double clamp01(double value) {
		if (!Double.isFinite(value)) return 0;
		return Math.max(0.0, Math.min(1.0, value));
	}
}
