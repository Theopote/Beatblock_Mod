package com.beatblock.timeline.editing;

import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.influence.WeightedDropMotion;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.ui.util.UiNumberFormatter;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * AE.1.3 / R1 motion quality params for RhythmDrop / Pulse (runtime keys only).
 * Energy is authored in Event Timing (0–1); this editor does not own a second Energy field (BB-355).
 */
public final class MotionQualityEventParamsEditor {

	private MotionQualityEventParamsEditor() {
	}

	public sealed interface MergeResult {
		record Ok(Map<String, Object> parameters) implements MergeResult {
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
		String dropHeight,
		String bounce,
		String damping,
		String compression,
		String pulseStyle
	) {}

	public static boolean supports(@Nullable String animationId) {
		return ImpactAnchorTiming.isSupportedAnimationType(animationId);
	}

	public static FormInput readForm(Map<String, Object> params, @Nullable String animationId) {
		Map<String, Object> safe = params != null ? params : Map.of();
		return new FormInput(
			UiNumberFormatter.format(readDouble(safe, "meteorHeight", 6.0)),
			UiNumberFormatter.format(readDouble(safe, WeightedDropMotion.KEY_BOUNCE, WeightedDropMotion.DEFAULT_BOUNCE)),
			UiNumberFormatter.format(readDouble(safe, WeightedDropMotion.KEY_DAMPING, WeightedDropMotion.DEFAULT_DAMPING)),
			UiNumberFormatter.format(readDouble(safe, WeightedDropMotion.KEY_COMPRESSION, WeightedDropMotion.DEFAULT_COMPRESSION)),
			PulseMotionStyle.fromParams(safe).name()
		);
	}

	public static MergeResult merge(
		Map<String, Object> parameters,
		@Nullable String animationId,
		FormInput input
	) {
		if (parameters == null) {
			return new MergeResult.Err("无效参数。");
		}
		if (!supports(animationId) || input == null) {
			return new MergeResult.Ok(parameters);
		}
		// Art motion params are Musical-only (BB-355).
		if (!ImpactAnchorTiming.usesMusicalImpact(animationTypeOrNull(parameters, animationId), parameters)) {
			return new MergeResult.Ok(new HashMap<>(parameters));
		}
		Map<String, Object> merged = new HashMap<>(parameters);
		try {
			if ("RhythmDrop".equals(animationId)) {
				double height = parseFinite(input.dropHeight(), "下落高度");
				if (height <= 0) {
					return new MergeResult.Err("下落高度必须大于 0。");
				}
				merged.put("meteorHeight", height);

				double bounce = parseFinite(input.bounce(), "回弹幅度");
				if (bounce < 0 || bounce > 1) {
					return new MergeResult.Err("回弹幅度须在 0 到 1 之间。");
				}
				merged.put(WeightedDropMotion.KEY_BOUNCE, bounce);

				float damping = WeightedDropMotion.clampDamping((float) parseFinite(input.damping(), "阻尼"));
				merged.put(WeightedDropMotion.KEY_DAMPING, (double) damping);

				double compression = parseFinite(input.compression(), "接触压缩");
				if (compression < 0 || compression > 1) {
					return new MergeResult.Err("接触压缩须在 0 到 1 之间。");
				}
				merged.put(WeightedDropMotion.KEY_COMPRESSION, compression);
			} else if ("Pulse".equals(animationId)) {
				PulseMotionStyle style = PulseMotionStyle.PUNCH;
				try {
					style = PulseMotionStyle.valueOf(input.pulseStyle().trim().toUpperCase(Locale.ROOT));
				} catch (Exception ignored) {
					style = PulseMotionStyle.PUNCH;
				}
				merged.put(PulseMotionStyle.KEY, style.name());
			}
			return new MergeResult.Ok(merged);
		} catch (IllegalArgumentException ex) {
			String msg = ex.getMessage();
			if (ex instanceof NumberFormatException) {
				return new MergeResult.Err("Motion 参数数值格式无效。");
			}
			return new MergeResult.Err(msg != null ? msg : "Motion 参数无效。");
		}
	}

	private static @Nullable String animationTypeOrNull(Map<String, Object> params, @Nullable String fallback) {
		Object raw = params.get("animationType");
		if (raw != null) {
			String s = String.valueOf(raw).trim();
			if (!s.isEmpty()) {
				return s;
			}
		}
		return fallback;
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

	private static double readDouble(Map<String, Object> params, String key, double fallback) {
		Object raw = params.get(key);
		if (raw instanceof Number number) {
			double v = number.doubleValue();
			return Double.isFinite(v) ? v : fallback;
		}
		if (raw == null) return fallback;
		try {
			double v = Double.parseDouble(String.valueOf(raw).trim());
			return Double.isFinite(v) ? v : fallback;
		} catch (Exception ignored) {
			return fallback;
		}
	}
}
