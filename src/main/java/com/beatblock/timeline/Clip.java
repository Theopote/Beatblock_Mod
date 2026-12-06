package com.beatblock.timeline;

import com.beatblock.timeline.util.TimeUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 片段：时间段容器，可整体拖动、复制、裁剪。
 * <p>
 * Active window is half-open {@code [start, end)}. Non-finite bounds are rejected.
 */
public class Clip {

	private volatile String id;
	private volatile double startTimeSeconds;
	private volatile double endTimeSeconds;
	private volatile List<TimelineEvent> events = List.of();
	private final Object eventsLock = new Object();

	public Clip() { this("", 0, 0); }

	public Clip(@Nullable String id, double startTimeSeconds, double endTimeSeconds) {
		this.id = id != null ? id : "";
		TimeUtils.requireFinite(startTimeSeconds, "startTimeSeconds");
		TimeUtils.requireFinite(endTimeSeconds, "endTimeSeconds");
		this.startTimeSeconds = Math.max(0, startTimeSeconds);
		this.endTimeSeconds = Math.max(this.startTimeSeconds, endTimeSeconds);
	}

	public @NonNull String getId() { return id; }
	public void setId(@Nullable String id) { this.id = id != null ? id : ""; }
	public double getStartTimeSeconds() { return startTimeSeconds; }
	public void setStartTimeSeconds(double startTimeSeconds) {
		TimeUtils.requireFinite(startTimeSeconds, "startTimeSeconds");
		this.startTimeSeconds = Math.max(0, startTimeSeconds);
		if (endTimeSeconds < this.startTimeSeconds) endTimeSeconds = this.startTimeSeconds;
	}
	public double getEndTimeSeconds() { return endTimeSeconds; }
	public void setEndTimeSeconds(double endTimeSeconds) {
		TimeUtils.requireFinite(endTimeSeconds, "endTimeSeconds");
		this.endTimeSeconds = Math.max(startTimeSeconds, endTimeSeconds);
	}

	/** Half-open membership: {@code start ≤ time < end}. */
	public boolean containsTime(double timeSeconds) {
		return TimeUtils.containsHalfOpen(startTimeSeconds, endTimeSeconds, timeSeconds);
	}
	public double getDurationSeconds() { return endTimeSeconds - startTimeSeconds; }
	public @NonNull List<TimelineEvent> getEvents() { return events; }
	public void addEvent(@Nullable TimelineEvent event) {
		if (event == null) return;
		synchronized (eventsLock) {
			List<TimelineEvent> updated = new ArrayList<>(events);
			updated.add(event);
			updated.sort(Comparator.comparingDouble(TimelineEvent::getTimeSeconds));
			events = List.copyOf(updated);
		}
	}
	public boolean removeEvent(@Nullable String eventId) {
		synchronized (eventsLock) {
			List<TimelineEvent> updated = new ArrayList<>();
			boolean removed = false;
			for (TimelineEvent event : events) {
				if (eventId != null && eventId.equals(event.getId())) {
					removed = true;
				} else {
					updated.add(event);
				}
			}
			if (removed) events = List.copyOf(updated);
			return removed;
		}
	}
	public @Nullable TimelineEvent getEvent(@Nullable String eventId) {
		for (TimelineEvent e : events)
			if (eventId != null && eventId.equals(e.getId())) return e;
		return null;
	}
}
