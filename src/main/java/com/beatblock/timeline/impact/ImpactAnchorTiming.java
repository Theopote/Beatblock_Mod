package com.beatblock.timeline.impact;

import com.beatblock.timeline.util.TimeUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Canonical Impact Anchor fields on animation event payloads (AE.1.1).
 * <p>
 * Stored keys only: {@link #KEY_MODE}, {@link #KEY_OFFSET}.
 * Derived: {@code impactTime = start + offset}, {@code release = duration - offset}.
 */
public final class ImpactAnchorTiming {

	public static final String KEY_MODE = "impactAnchorMode";
	public static final String KEY_OFFSET = "impactOffsetSeconds";

	public static final Set<String> PAYLOAD_KEYS = Set.of(KEY_MODE, KEY_OFFSET);

	/** Presets that support {@link ImpactAnchorMode#MUSICAL_IMPACT} in AE.1.1. */
	public static final Set<String> SUPPORTED_ANIMATION_TYPES = Set.of(
		"Pulse",
		"RhythmDrop"
	);

	private ImpactAnchorTiming() {
	}

	public static boolean isSupportedAnimationType(@Nullable String animationType) {
		return animationType != null && SUPPORTED_ANIMATION_TYPES.contains(animationType);
	}

	public static @NonNull ImpactAnchorMode modeOf(@Nullable Map<String, Object> params) {
		if (params == null) {
			return ImpactAnchorMode.LEGACY_START;
		}
		return ImpactAnchorMode.fromValue(params.get(KEY_MODE));
	}

	/**
	 * Raw offset from the map (may be invalid). Prefer {@link #normalizedOffsetSeconds}
	 * for evaluation.
	 */
	public static double rawOffsetSeconds(@Nullable Map<String, Object> params) {
		if (params == null) {
			return 0.0;
		}
		Object raw = params.get(KEY_OFFSET);
		if (raw instanceof Number number) {
			return number.doubleValue();
		}
		if (raw == null) {
			return 0.0;
		}
		try {
			return Double.parseDouble(String.valueOf(raw).trim());
		} catch (Exception ignored) {
			return Double.NaN;
		}
	}

	/**
	 * Evaluation-safe offset: finite, non-negative, and under {@code MUSICAL_IMPACT}
	 * clamped to {@code [0, duration)} (positive release). Invalid values collapse to 0.
	 */
	public static double normalizedOffsetSeconds(
		@Nullable Map<String, Object> params,
		double durationSeconds
	) {
		double duration = sanitizeDuration(durationSeconds);
		ImpactAnchorMode mode = modeOf(params);
		if (mode != ImpactAnchorMode.MUSICAL_IMPACT) {
			return 0.0;
		}
		double offset = rawOffsetSeconds(params);
		if (!Double.isFinite(offset) || offset < 0.0) {
			return 0.0;
		}
		// BB-336: do not invent near-end "fake release" via nextDown — illegal offsets
		// collapse to Zero Anticipation at evaluation; write paths still reject True Zero Release.
		if (offset >= duration) {
			return 0.0;
		}
		return offset;
	}

	public static double impactTimeSeconds(
		double startSeconds,
		@Nullable Map<String, Object> params,
		double durationSeconds
	) {
		double start = sanitizeStart(startSeconds);
		return start + normalizedOffsetSeconds(params, durationSeconds);
	}

	public static double releaseSeconds(
		@Nullable Map<String, Object> params,
		double durationSeconds
	) {
		double duration = sanitizeDuration(durationSeconds);
		return duration - normalizedOffsetSeconds(params, duration);
	}

	/**
	 * Validate / normalize payload keys for write paths.
	 * Rejects NaN/Inf; under {@code MUSICAL_IMPACT} for supported Drop/Pulse types,
	 * requires {@code 0 <= offset < duration}.
	 *
	 * @return normalized map fragment to merge, or empty if legacy default
	 * @throws IllegalArgumentException when values cannot be normalized under contract
	 */
	public static @NonNull Map<String, Object> validateAndNormalize(
		@Nullable String animationType,
		double durationSeconds,
		@Nullable Object modeRaw,
		@Nullable Object offsetRaw
	) {
		ImpactAnchorMode mode = ImpactAnchorMode.fromValue(modeRaw);
		double duration = sanitizeDuration(durationSeconds);

		if (mode == ImpactAnchorMode.LEGACY_START) {
			Map<String, Object> out = new HashMap<>();
			if (modeRaw != null && !String.valueOf(modeRaw).isBlank()) {
				out.put(KEY_MODE, ImpactAnchorMode.LEGACY_START.name());
			}
			return out;
		}

		if (!isSupportedAnimationType(animationType)) {
			throw new IllegalArgumentException(
				"MUSICAL_IMPACT is only supported for Pulse and RhythmDrop in AE.1.1");
		}

		double offset = parseOffsetStrict(offsetRaw);
		if (offset < 0.0) {
			throw new IllegalArgumentException("impactOffsetSeconds must be >= 0");
		}
		if (offset >= duration) {
			throw new IllegalArgumentException(
				"True Zero Release (impactOffsetSeconds >= durationSeconds) is out of AE.1 v1");
		}

		Map<String, Object> out = new HashMap<>();
		out.put(KEY_MODE, ImpactAnchorMode.MUSICAL_IMPACT.name());
		out.put(KEY_OFFSET, offset);
		return out;
	}

	/** Write validated mode/offset into a mutable parameter map. */
	public static void writeInto(
		@NonNull Map<String, Object> target,
		@Nullable String animationType,
		double durationSeconds,
		@Nullable Object modeRaw,
		@Nullable Object offsetRaw
	) {
		Map<String, Object> normalized = validateAndNormalize(
			animationType, durationSeconds, modeRaw, offsetRaw);
		target.remove(KEY_MODE);
		target.remove(KEY_OFFSET);
		target.putAll(normalized);
	}

	/** Authored curve phase at musical impact for AE.1.1 supported presets. */
	public static float authoredImpactPhase(@Nullable String animationType) {
		if (animationType == null) {
			return 0.5f;
		}
		return switch (animationType) {
			case "Pulse" -> 0.5f;
			case "RhythmDrop" -> 1.0f;
			default -> 0.5f;
		};
	}

	public static boolean usesMusicalImpact(
		@Nullable String animationType,
		@Nullable Map<String, Object> params
	) {
		return isSupportedAnimationType(animationType)
			&& modeOf(params) == ImpactAnchorMode.MUSICAL_IMPACT;
	}

	private static double sanitizeDuration(double durationSeconds) {
		TimeUtils.requireFinite(durationSeconds, "durationSeconds");
		return Math.max(0.01, durationSeconds);
	}

	private static double sanitizeStart(double startSeconds) {
		TimeUtils.requireFinite(startSeconds, "timeSeconds");
		return Math.max(0.0, startSeconds);
	}

	private static double parseOffsetStrict(@Nullable Object offsetRaw) {
		if (offsetRaw == null) {
			return 0.0;
		}
		double offset;
		if (offsetRaw instanceof Number number) {
			offset = number.doubleValue();
		} else {
			try {
				offset = Double.parseDouble(String.valueOf(offsetRaw).trim());
			} catch (Exception ex) {
				throw new IllegalArgumentException("impactOffsetSeconds must be a finite number", ex);
			}
		}
		TimeUtils.requireFinite(offset, KEY_OFFSET);
		return offset;
	}
}
