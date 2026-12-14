package com.beatblock.timeline.editing;

import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Pure Musical animation-bar L/R trim math (BB-354).
 * Operates on event SoT (start / duration / offset), not a second Impact track.
 */
public final class MusicalAnimationBarTrim {

	/** Total duration floor (distinct from positive Release). */
	public static final double MIN_TOTAL_DURATION_SECONDS = 0.01;

	private MusicalAnimationBarTrim() {
	}

	public sealed interface Result {
		record Ok(
			Map<String, Object> parameters,
			double timeSeconds,
			double durationSeconds
		) implements Result {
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

	/**
	 * Left trim: Impact + End fixed → change start / duration / offset.
	 * Zero Anticipation (offset = 0) is allowed.
	 */
	public static Result trimLeft(
		Map<String, Object> parameters,
		@Nullable String animationType,
		double startSeconds,
		double durationSeconds,
		double proposedStartSeconds
	) {
		if (parameters == null) {
			return new Result.Err("无效参数。");
		}
		if (!ImpactAnchorTiming.usesMusicalImpact(animationType, parameters)) {
			return new Result.Err("仅 Musical Impact 支持 Trim。");
		}
		double start = Math.max(0.0, startSeconds);
		double duration = Math.max(0.01, durationSeconds);
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(parameters, duration);
		double impact = start + offset;
		double end = start + duration;
		double newStart = Math.max(0.0, proposedStartSeconds);
		if (newStart > impact + 1e-12) {
			return new Result.Err("Left Trim 不能越过 Impact。");
		}
		double newOffset = impact - newStart;
		double newDuration = end - newStart;
		if (newDuration < 0.01) {
			return new Result.Err("时长必须至少 0.01 秒。");
		}
		if (newOffset >= newDuration) {
			return new Result.Err("不允许 True Zero Release。");
		}
		try {
			Map<String, Object> merged = new HashMap<>(parameters);
			ImpactAnchorTiming.writeInto(
				merged, animationType, newDuration, ImpactAnchorMode.MUSICAL_IMPACT, newOffset);
			merged.put("durationSeconds", newDuration);
			return new Result.Ok(merged, newStart, newDuration);
		} catch (IllegalArgumentException ex) {
			return new Result.Err(ex.getMessage() != null ? ex.getMessage() : "Trim 无效。");
		}
	}

	/**
	 * Right trim: Start + Impact fixed → change duration only.
	 * Rejects True Zero Release and crossing Impact.
	 */
	public static Result trimRight(
		Map<String, Object> parameters,
		@Nullable String animationType,
		double startSeconds,
		double durationSeconds,
		double proposedEndSeconds
	) {
		if (parameters == null) {
			return new Result.Err("无效参数。");
		}
		if (!ImpactAnchorTiming.usesMusicalImpact(animationType, parameters)) {
			return new Result.Err("仅 Musical Impact 支持 Trim。");
		}
		double start = Math.max(0.0, startSeconds);
		double duration = Math.max(0.01, durationSeconds);
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(parameters, duration);
		double impact = start + offset;
		double newEnd = proposedEndSeconds;
		if (!(newEnd > impact)) {
			return new Result.Err("不允许 True Zero Release。");
		}
		double newDuration = newEnd - start;
		if (newDuration < 0.01) {
			return new Result.Err("时长必须至少 0.01 秒。");
		}
		if (newDuration <= offset) {
			return new Result.Err("不允许 True Zero Release。");
		}
		try {
			Map<String, Object> merged = new HashMap<>(parameters);
			ImpactAnchorTiming.writeInto(
				merged, animationType, newDuration, ImpactAnchorMode.MUSICAL_IMPACT, offset);
			merged.put("durationSeconds", newDuration);
			return new Result.Ok(merged, start, newDuration);
		} catch (IllegalArgumentException ex) {
			return new Result.Err(ex.getMessage() != null ? ex.getMessage() : "Trim 无效。");
		}
	}
}
