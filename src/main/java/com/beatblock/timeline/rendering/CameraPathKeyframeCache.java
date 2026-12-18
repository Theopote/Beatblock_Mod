package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only render cache of camera PATH keyframes sorted by current time.
 * Does not change {@link Clip} event order. Rebuilds when the clip event list
 * identity or any keyframe id/time changes, covering add, delete, move, undo,
 * redo, and project switch.
 */
public final class CameraPathKeyframeCache {

	private final Map<String, Entry> byClipId = new HashMap<>();
	private int rebuildCount;

	public List<TimelineEvent> sortedKeyframes(Clip clip) {
		if (clip == null) {
			return List.of();
		}
		String clipId = clip.getId();
		List<TimelineEvent> events = clip.getEvents();
		int fingerprint = fingerprint(clipId, events);
		Entry cached = byClipId.get(clipId);
		if (cached != null && cached.events == events && cached.fingerprint == fingerprint) {
			return cached.sorted;
		}
		List<TimelineEvent> sorted = new ArrayList<>();
		for (TimelineEvent event : events) {
			if (event.getType() == EventType.CAMERA_KEYFRAME) {
				sorted.add(event);
			}
		}
		sorted.sort(Comparator.comparingDouble(TimelineEvent::getTimeSeconds));
		List<TimelineEvent> frozen = List.copyOf(sorted);
		byClipId.put(clipId, new Entry(events, fingerprint, frozen));
		rebuildCount++;
		return frozen;
	}

	public void clear() {
		byClipId.clear();
	}

	public int rebuildCount() {
		return rebuildCount;
	}

	static int fingerprint(String clipId, List<TimelineEvent> events) {
		int hash = clipId.hashCode();
		hash = 31 * hash + events.size();
		for (TimelineEvent event : events) {
			if (event.getType() != EventType.CAMERA_KEYFRAME) {
				continue;
			}
			hash = 31 * hash + event.getId().hashCode();
			hash = 31 * hash + Double.hashCode(event.getTimeSeconds());
		}
		return hash;
	}

	private record Entry(List<TimelineEvent> events, int fingerprint, List<TimelineEvent> sorted) {}
}
