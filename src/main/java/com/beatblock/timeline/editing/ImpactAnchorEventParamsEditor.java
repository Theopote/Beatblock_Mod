package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.ui.util.UiNumberFormatter;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Musical Impact authoring fields for Pulse / RhythmDrop (AE.1.3 / R1).
 * Persists only {@link ImpactAnchorTiming} keys; Anticipation/Release/Impact Time are derived.
 * <p>
 * BB-351: {@link EditIntent} selects which invariant set to mutate so display-rounded
 * unused fields never rewrite authoritative high-precision times.
 */
public final class ImpactAnchorEventParamsEditor {

	private ImpactAnchorEventParamsEditor() {
	}

	/** Which Impact authoring control the user actually changed. */
	public enum EditIntent {
		NONE,
		MOVE_IMPACT_TIME,
		CHANGE_ANTICIPATION,
		CHANGE_RELEASE,
		CHANGE_ANCHOR_MODE
	}

	public sealed interface MergeResult {
		record Ok(Map<String, Object> parameters, double timeSeconds, double durationSeconds)
			implements MergeResult {
			public Ok {
				parameters = parameters != null ? Map.copyOf(parameters) : Map.of();
			}

			@Override
			public Map<String, Object> parameters() {
				return Map.copyOf(parameters);
			}
		}
		record Err(String message) implements MergeResult {}
	}

	public record FormInput(
		String modeRaw,
		String impactTimeRaw,
		String anticipationRaw,
		String releaseRaw,
		EditIntent intent,
		java.util.List<EditIntent> intents
	) {
		public FormInput(
			String modeRaw,
			String impactTimeRaw,
			String anticipationRaw,
			String releaseRaw,
			EditIntent intent
		) {
			this(modeRaw, impactTimeRaw, anticipationRaw, releaseRaw, intent, java.util.List.of());
		}

		public FormInput {
			if (intents != null && !intents.isEmpty()) {
				intents = java.util.List.copyOf(intents);
				intent = intents.getFirst();
			} else {
				intent = intent != null ? intent : EditIntent.NONE;
				intents = intent == EditIntent.NONE
					? java.util.List.of()
					: java.util.List.of(intent);
			}
		}
	}

	public static boolean supports(@Nullable String animationId) {
		return ImpactAnchorTiming.isSupportedAnimationType(animationId);
	}

	public static FormInput readForm(
		Map<String, Object> params,
		@Nullable String animationId,
		double startSeconds,
		double durationSeconds
	) {
		Map<String, Object> safe = params != null ? params : Map.of();
		ImpactAnchorMode mode = ImpactAnchorTiming.modeOf(safe);
		double duration = Math.max(0.01, durationSeconds);
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(safe, duration);
		double impact = startSeconds + offset;
		double release = duration - offset;
		return new FormInput(
			mode == ImpactAnchorMode.MUSICAL_IMPACT
				? ImpactAnchorMode.MUSICAL_IMPACT.name()
				: ImpactAnchorMode.LEGACY_START.name(),
			UiNumberFormatter.format(impact),
			UiNumberFormatter.format(offset),
			UiNumberFormatter.format(release),
			EditIntent.NONE,
			java.util.List.of()
		);
	}

	/**
	 * Apply a single editing intent. Untouched times keep document precision
	 * (never re-parsed from display text).
	 */
	public static MergeResult merge(
		Map<String, Object> parameters,
		@Nullable String animationId,
		double currentStartSeconds,
		double currentDurationSeconds,
		FormInput input
	) {
		if (parameters == null) {
			return new MergeResult.Err("无效参数。");
		}
		if (!supports(animationId)) {
			Map<String, Object> cleared = new HashMap<>(parameters);
			cleared.remove(ImpactAnchorTiming.KEY_MODE);
			cleared.remove(ImpactAnchorTiming.KEY_OFFSET);
			return new MergeResult.Ok(cleared, currentStartSeconds, currentDurationSeconds);
		}
		if (input == null || input.intent() == EditIntent.NONE) {
			return new MergeResult.Ok(new HashMap<>(parameters), currentStartSeconds, currentDurationSeconds);
		}

		ImpactAnchorMode requestedMode = parseMode(input.modeRaw());
		EditIntent intent = input.intent();

		if (intent == EditIntent.CHANGE_ANCHOR_MODE) {
			if (requestedMode != ImpactAnchorMode.MUSICAL_IMPACT) {
				return new MergeResult.Ok(
					new HashMap<>(ImpactAnchorConfig.withLegacyStart(parameters)),
					currentStartSeconds,
					currentDurationSeconds);
			}
			double duration = Math.max(0.01, currentDurationSeconds);
			double offset = defaultMusicalOffset(duration);
			try {
				Map<String, Object> merged = new HashMap<>(parameters);
				ImpactAnchorTiming.writeInto(
					merged, animationId, duration, ImpactAnchorMode.MUSICAL_IMPACT, offset);
				return new MergeResult.Ok(merged, currentStartSeconds, duration);
			} catch (IllegalArgumentException ex) {
				return new MergeResult.Err(ex.getMessage() != null ? ex.getMessage() : "Impact 参数无效。");
			}
		}

		if (requestedMode != ImpactAnchorMode.MUSICAL_IMPACT) {
			return new MergeResult.Ok(
				new HashMap<>(ImpactAnchorConfig.withLegacyStart(parameters)),
				currentStartSeconds,
				currentDurationSeconds);
		}

		double start = currentStartSeconds;
		double duration = Math.max(0.01, currentDurationSeconds);
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(parameters, duration);
		double impact = start + offset;
		double end = start + duration;

		try {
			switch (intent) {
				case MOVE_IMPACT_TIME -> {
					impact = parseFinite(input.impactTimeRaw(), "Impact Time");
					start = impact - offset;
					if (start < 0) {
						return new MergeResult.Err("Impact Time 平移后起点不能小于 0。");
					}
					// Keep offset + duration; only translate start.
				}
				case CHANGE_ANTICIPATION -> {
					offset = parseFinite(input.anticipationRaw(), "Anticipation");
					if (offset < 0) {
						return new MergeResult.Err("Anticipation 不能为负。");
					}
					start = impact - offset;
					if (start < 0) {
						return new MergeResult.Err("Anticipation 过大导致起点小于 0。");
					}
					duration = end - start;
				}
				case CHANGE_RELEASE -> {
					double release = parseFinite(input.releaseRaw(), "Release");
					if (release <= 0) {
						return new MergeResult.Err("不允许 True Zero Release。");
					}
					duration = offset + release;
				}
				default -> {
					return new MergeResult.Ok(new HashMap<>(parameters), currentStartSeconds, currentDurationSeconds);
				}
			}

			if (duration <= 0) {
				return new MergeResult.Err("时长必须大于 0。");
			}
			if (offset >= duration) {
				return new MergeResult.Err("不允许 True Zero Release。");
			}

			Map<String, Object> merged = new HashMap<>(parameters);
			ImpactAnchorTiming.writeInto(
				merged, animationId, duration, ImpactAnchorMode.MUSICAL_IMPACT, offset);
			return new MergeResult.Ok(merged, start, duration);
		} catch (IllegalArgumentException ex) {
			String msg = ex.getMessage();
			if (ex instanceof NumberFormatException) {
				return new MergeResult.Err("Impact 数值格式无效。");
			}
			return new MergeResult.Err(msg != null ? msg : "Impact 参数无效。");
		}
	}

	/** Mid-clip if legal, else Zero Anticipation. */
	public static double defaultMusicalOffset(double durationSeconds) {
		double duration = Math.max(0.01, durationSeconds);
		double mid = duration * 0.5;
		return mid < duration ? mid : 0.0;
	}

	public static ImpactAnchorMode parseMode(@Nullable String raw) {
		if (raw == null || raw.isBlank()) {
			return ImpactAnchorMode.LEGACY_START;
		}
		String t = raw.trim();
		if ("Musical Impact".equalsIgnoreCase(t)
			|| ImpactAnchorMode.MUSICAL_IMPACT.name().equalsIgnoreCase(t)) {
			return ImpactAnchorMode.MUSICAL_IMPACT;
		}
		return ImpactAnchorMode.LEGACY_START;
	}

	/**
	 * Resolve primary intent by comparing UI buffers to last-bound document values.
	 * Prefer {@link #detectIntents} when Apply may carry multiple field edits (BB-361).
	 */
	public static EditIntent detectIntent(
		ImpactAnchorMode boundMode,
		double boundImpactTime,
		double boundAnticipation,
		double boundRelease,
		ImpactAnchorMode uiMode,
		@Nullable String impactTimeRaw,
		@Nullable String anticipationRaw,
		@Nullable String releaseRaw
	) {
		java.util.List<EditIntent> all = detectIntents(
			boundMode, boundImpactTime, boundAnticipation, boundRelease,
			uiMode, impactTimeRaw, anticipationRaw, releaseRaw);
		return all.isEmpty() ? EditIntent.NONE : all.getFirst();
	}

	/**
	 * All changed intents in apply order: Mode → Impact Time → Anticipation → Release.
	 */
	public static java.util.List<EditIntent> detectIntents(
		ImpactAnchorMode boundMode,
		double boundImpactTime,
		double boundAnticipation,
		double boundRelease,
		ImpactAnchorMode uiMode,
		@Nullable String impactTimeRaw,
		@Nullable String anticipationRaw,
		@Nullable String releaseRaw
	) {
		java.util.ArrayList<EditIntent> intents = new java.util.ArrayList<>(4);
		if (uiMode != boundMode) {
			intents.add(EditIntent.CHANGE_ANCHOR_MODE);
		}
		if (uiMode != ImpactAnchorMode.MUSICAL_IMPACT && intents.isEmpty()) {
			return java.util.List.of();
		}
		if (uiMode == ImpactAnchorMode.MUSICAL_IMPACT || intents.contains(EditIntent.CHANGE_ANCHOR_MODE)) {
			// After mode switch to Musical, still allow same-Apply field edits when buffers differ.
			ImpactAnchorMode effective = uiMode;
			if (effective == ImpactAnchorMode.MUSICAL_IMPACT) {
				if (valueChanged(impactTimeRaw, boundImpactTime)) {
					intents.add(EditIntent.MOVE_IMPACT_TIME);
				}
				if (valueChanged(anticipationRaw, boundAnticipation)) {
					intents.add(EditIntent.CHANGE_ANTICIPATION);
				}
				if (valueChanged(releaseRaw, boundRelease)) {
					intents.add(EditIntent.CHANGE_RELEASE);
				}
			}
		}
		return java.util.List.copyOf(intents);
	}

	private static boolean valueChanged(@Nullable String raw, double bound) {
		if (raw == null || raw.isBlank()) {
			return false;
		}
		try {
			double parsed = Double.parseDouble(raw.trim());
			if (!Double.isFinite(parsed)) {
				return true;
			}
			// Match against both full precision and 2-decimal display of bound value.
			String display = UiNumberFormatter.format(bound);
			if (raw.trim().equals(display)) {
				return false;
			}
			return Math.abs(parsed - bound) > 1e-9;
		} catch (NumberFormatException ex) {
			return true;
		}
	}

	private static double parseFinite(@Nullable String raw, String label) {
		if (raw == null || raw.isBlank()) {
			throw new NumberFormatException(label);
		}
		double v = Double.parseDouble(raw.trim());
		if (!Double.isFinite(v)) {
			throw new IllegalArgumentException(label + " 必须为有限数值。");
		}
		return v;
	}
}
