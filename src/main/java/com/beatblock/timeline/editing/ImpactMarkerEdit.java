package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Pure Impact-marker offset edits (Start/End fixed). Used for preview + command commit.
 */
public final class ImpactMarkerEdit {

	private ImpactMarkerEdit() {
	}

	public sealed interface Result {
		record Ok(Map<String, Object> parameters, double impactTimeSeconds) implements Result {
			public Ok {
				parameters = parameters != null ? Map.copyOf(parameters) : Map.of();
			}

			@Override
			public Map<String, Object> parameters() {
				return Map.copyOf(parameters);
			}
		}
		record Err(String message) implements Result {}
	}

	public static Result applyOffset(
		Map<String, Object> parameters,
		@Nullable String animationType,
		double startSeconds,
		double durationSeconds,
		double newImpactTimeSeconds
	) {
		if (parameters == null) {
			return new Result.Err("无效参数。");
		}
		if (!ImpactAnchorTiming.isSupportedAnimationType(animationType)) {
			return new Result.Err("当前动画不支持 Musical Impact。");
		}
		double start = Math.max(0.0, startSeconds);
		double duration = Math.max(0.01, durationSeconds);
		double impact = MusicalImpactSnap.clampImpactForMarker(newImpactTimeSeconds, start, duration);
		double offset = MusicalImpactSnap.offsetFromImpact(start, impact);
		if (offset >= duration) {
			return new Result.Err("不允许 True Zero Release。");
		}
		try {
			Map<String, Object> merged = new HashMap<>(parameters);
			ImpactAnchorTiming.writeInto(
				merged, animationType, duration, ImpactAnchorMode.MUSICAL_IMPACT, offset);
			return new Result.Ok(merged, start + offset);
		} catch (IllegalArgumentException ex) {
			return new Result.Err(ex.getMessage() != null ? ex.getMessage() : "Impact 标记无效。");
		}
	}
}
