package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Read-only render cache of camera PATH keyframes.
 * Hit checks compare the event-list reference, each keyframe object, and its time.
 * A 32-bit hash is not the correctness check. The clip event order is never rewritten.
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
		Entry cached = byClipId.get(clipId);
		if (cached != null && cached.matches(events)) {
			return cached.sorted;
		}
		List<KeyframeView> views = new ArrayList<>();
		List<TimelineEvent> sorted = new ArrayList<>();
		for (TimelineEvent event : events) {
			if (event.getType() != EventType.CAMERA_KEYFRAME) {
				continue;
			}
			views.add(new KeyframeView(event, event.getTimeSeconds()));
			sorted.add(event);
		}
		sorted.sort(Comparator.comparingDouble(TimelineEvent::getTimeSeconds));
		List<TimelineEvent> frozen = List.copyOf(sorted);
		byClipId.put(clipId, new Entry(events, List.copyOf(views), frozen));
		rebuildCount++;
		return frozen;
	}

	/**
	 * Drop entries whose clip is gone. Walks cached ids and asks the track;
	 * does not build a set of every live clip id.
	 * {@link Track#getClip(String)} is a linear scan of that track's clips.
	 */
	public void retainLiveClips(Track cameraTrack) {
		if (cameraTrack == null) {
			clear();
			return;
		}
		Iterator<Map.Entry<String, Entry>> iterator = byClipId.entrySet().iterator();
		while (iterator.hasNext()) {
			String clipId = iterator.next().getKey();
			if (cameraTrack.getClip(clipId) == null) {
				iterator.remove();
			}
		}
	}

	public void clear() {
		byClipId.clear();
	}

	public int size() {
		return byClipId.size();
	}

	public int rebuildCount() {
		return rebuildCount;
	}

	public boolean containsClip(String clipId) {
		return clipId != null && byClipId.containsKey(clipId);
	}

	private record KeyframeView(TimelineEvent event, double timeSeconds) {}

	private record Entry(List<TimelineEvent> events, List<KeyframeView> keyframes, List<TimelineEvent> sorted) {
		boolean matches(List<TimelineEvent> current) {
			if (events != current) {
				return false;
			}
			int index = 0;
			for (TimelineEvent event : current) {
				if (event.getType() != EventType.CAMERA_KEYFRAME) {
					continue;
				}
				if (index >= keyframes.size()) {
					return false;
				}
				KeyframeView view = keyframes.get(index++);
				if (view.event != event || Double.compare(view.timeSeconds, event.getTimeSeconds()) != 0) {
					return false;
				}
			}
			return index == keyframes.size();
		}
	}
}
