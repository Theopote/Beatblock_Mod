package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.ui.util.UiNumberFormatter;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Musical Impact authoring fields for Pulse / RhythmDrop (AE.1.3).
 * Persists only {@link ImpactAnchorTiming} keys; Anticipation/Release/Impact Time are derived.
 */
public final class ImpactAnchorEventParamsEditor {

	private ImpactAnchorEventParamsEditor() {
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
		String releaseRaw
	) {}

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
			UiNumberFormatter.format(release)
		);
	}

	/**
	 * Apply form edits under Musical mode:
	 * Impact Time → translate start; Anticipation → move start; Release → move end.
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
		if (input == null) {
			return new MergeResult.Ok(new HashMap<>(parameters), currentStartSeconds, currentDurationSeconds);
		}

		ImpactAnchorMode mode = parseMode(input.modeRaw());
		if (mode != ImpactAnchorMode.MUSICAL_IMPACT) {
			return new MergeResult.Ok(
				new HashMap<>(ImpactAnchorConfig.withLegacyStart(parameters)),
				currentStartSeconds,
				currentDurationSeconds);
		}

		double start = currentStartSeconds;
		double duration = Math.max(0.01, currentDurationSeconds);
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(parameters, duration);
		double impact = start + offset;

		boolean switchingToMusical = ImpactAnchorTiming.modeOf(parameters) != ImpactAnchorMode.MUSICAL_IMPACT;
		if (switchingToMusical && blank(input.anticipationRaw()) && blank(input.impactTimeRaw())) {
			offset = defaultMusicalOffset(duration);
			impact = start + offset;
		}

		try {
			if (notBlank(input.impactTimeRaw())) {
				impact = Double.parseDouble(input.impactTimeRaw().trim());
				start = impact - offset;
				if (start < 0) {
					return new MergeResult.Err("Impact Time 平移后起点不能小于 0。");
				}
			}
			if (notBlank(input.anticipationRaw())) {
				offset = Double.parseDouble(input.anticipationRaw().trim());
				if (offset < 0) {
					return new MergeResult.Err("Anticipation 不能为负。");
				}
				double end = start + duration;
				start = impact - offset;
				if (start < 0) {
					return new MergeResult.Err("Anticipation 过大导致起点小于 0。");
				}
				duration = end - start;
			}
			if (notBlank(input.releaseRaw())) {
				double release = Double.parseDouble(input.releaseRaw().trim());
				if (release <= 0) {
					return new MergeResult.Err("不允许 True Zero Release。");
				}
				duration = offset + release;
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

	private static boolean blank(@Nullable String s) {
		return s == null || s.isBlank();
	}

	private static boolean notBlank(@Nullable String s) {
		return !blank(s);
	}
}
