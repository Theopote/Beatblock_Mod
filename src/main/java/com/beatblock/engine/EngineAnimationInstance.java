package com.beatblock.engine;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Timeline 创建的动画实例：绑定模板、目标舞台对象、时间范围与能量。
 * Timeline Event → EngineAnimationInstance → AnimationPlayer 执行。
 */
public final class EngineAnimationInstance {

	private final AnimationDefinition definition;
	private final RuntimeStageObject target;
	private final double startTimeSeconds;
	private final double endTimeSeconds;
	private final float energy;
	private final Map<String, Object> extraParams;
	/** Timeline event id for Impact dedupe (BB-334); blank when scheduled without an event. */
	private final String eventId;

	public EngineAnimationInstance(AnimationDefinition definition, RuntimeStageObject target,
	                               double startTimeSeconds, double endTimeSeconds, float energy) {
		this(definition, target, startTimeSeconds, endTimeSeconds, energy, Collections.emptyMap(), null);
	}

	public EngineAnimationInstance(AnimationDefinition definition, RuntimeStageObject target,
	                               double startTimeSeconds, double endTimeSeconds, float energy,
	                               Map<String, Object> extraParams) {
		this(definition, target, startTimeSeconds, endTimeSeconds, energy, extraParams, null);
	}

	public EngineAnimationInstance(
		AnimationDefinition definition,
		RuntimeStageObject target,
		double startTimeSeconds,
		double endTimeSeconds,
		float energy,
		@Nullable Map<String, Object> extraParams,
		@Nullable String eventId
	) {
		this.definition = definition;
		this.target = target;
		this.startTimeSeconds = startTimeSeconds;
		this.endTimeSeconds = Math.max(startTimeSeconds, endTimeSeconds);
		this.energy = Math.max(0f, Math.min(1f, energy));
		this.extraParams = extraParams != null
			? Collections.unmodifiableMap(new LinkedHashMap<>(extraParams))
			: Collections.emptyMap();
		this.eventId = eventId != null ? eventId : "";
	}

	public AnimationDefinition getDefinition() {
		return definition;
	}

	public RuntimeStageObject getTarget() {
		return target;
	}

	public double getStartTimeSeconds() {
		return startTimeSeconds;
	}

	public double getEndTimeSeconds() {
		return endTimeSeconds;
	}

	public float getEnergy() {
		return energy;
	}

	public Map<String, Object> getExtraParams() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(extraParams));
	}

	public String getEventId() {
		return eventId;
	}

	public boolean isActiveAt(double timelineTimeSeconds) {
		return com.beatblock.timeline.util.TimeUtils.containsHalfOpen(
			startTimeSeconds, endTimeSeconds, timelineTimeSeconds);
	}

	/**
	 * Whether this instance's lifetime intersects the half-open sample interval
	 * {@code (previousTime, currentTime]} for discrete Impact crossing (BB-333).
	 */
	public boolean intersectsSampleInterval(double previousTime, double currentTime) {
		double prev = Double.isFinite(previousTime) ? previousTime : Double.NEGATIVE_INFINITY;
		if (!Double.isFinite(currentTime)) {
			return false;
		}
		// Lifetime [start, end) overlaps (prev, current] if start < current && end > prev
		// (using end exclusive: still include impact when current crosses past end).
		return startTimeSeconds < currentTime + 1e-12 && endTimeSeconds > prev;
	}

	/** 当前进度 0～1 */
	public float getProgress(double timelineTimeSeconds) {
		if (!isActiveAt(timelineTimeSeconds)) {
			return timelineTimeSeconds < startTimeSeconds ? 0f : 1f;
		}
		double elapsed = timelineTimeSeconds - startTimeSeconds;
		double dur = endTimeSeconds - startTimeSeconds;
		return dur <= 0 ? 1f : (float) (elapsed / dur);
	}
}
