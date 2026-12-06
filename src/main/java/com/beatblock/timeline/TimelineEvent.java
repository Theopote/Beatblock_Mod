package com.beatblock.timeline;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 时间线事件（最小单位）：时间 + 类型 + 参数，便于序列化与扩展。
 */
public class TimelineEvent {

	private volatile String id;
	private volatile double timeSeconds;
	private volatile EventType type;
	private volatile Map<String, Object> parameters;
	private final Object parametersLock = new Object();

	public TimelineEvent() {
		this("", 0, EventType.ANIMATION, Collections.emptyMap());
	}

	public TimelineEvent(
		@Nullable String id,
		double timeSeconds,
		@Nullable EventType type,
		@Nullable Map<String, Object> parameters
	) {
			this.id = id != null ? id : "";
			com.beatblock.timeline.util.TimeUtils.requireFinite(timeSeconds, "timeSeconds");
			this.timeSeconds = Math.max(0, timeSeconds);
			this.type = type != null ? type : EventType.ANIMATION;
		this.parameters = parameters != null
			? Collections.unmodifiableMap(new HashMap<>(parameters))
			: Collections.emptyMap();
	}

	public @NonNull String getId() { return id; }
	public void setId(@Nullable String id) { this.id = id != null ? id : ""; }
	public double getTimeSeconds() { return timeSeconds; }
		public void setTimeSeconds(double timeSeconds) {
			com.beatblock.timeline.util.TimeUtils.requireFinite(timeSeconds, "timeSeconds");
			this.timeSeconds = Math.max(0, timeSeconds);
		}
	public @NonNull EventType getType() { return type; }
	public void setType(@Nullable EventType type) { this.type = type != null ? type : EventType.ANIMATION; }
	public @NonNull Map<String, Object> getParameters() {
		return Collections.unmodifiableMap(new HashMap<>(parameters));
	}
	public void setParameter(@Nullable String key, @Nullable Object value) {
		synchronized (parametersLock) {
			Map<String, Object> updated = new HashMap<>(parameters);
			if (value == null) {
				updated.remove(key);
			} else {
				updated.put(key, value);
			}
			parameters = Collections.unmodifiableMap(updated);
		}
	}
	/**
	 * 整体替换参数（不是合并）。用于"先用 {@code AnimationEventParams} 解析出强类型视图、
	 * 改完某些字段、再 toParameterMap() 写回"这种场景——这样能保证旧键里不会残留
	 * 已经不该存在的脏数据，比逐个 setParameter 更安全。
	 */
	public void setParameters(@Nullable Map<String, Object> newParameters) {
		Map<String, Object> snapshot = newParameters != null
			? Collections.unmodifiableMap(new HashMap<>(newParameters))
			: Collections.emptyMap();
		synchronized (parametersLock) {
			parameters = snapshot;
		}
	}
	public void removeParameter(@Nullable String key) {
		synchronized (parametersLock) {
			Map<String, Object> updated = new HashMap<>(parameters);
			updated.remove(key);
			parameters = Collections.unmodifiableMap(updated);
		}
	}
	public @Nullable Object getParameter(@Nullable String key) { return parameters != null ? parameters.get(key) : null; }
}
