package com.beatblock.timeline;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Deep copies of tracks for undoable delete / restore. */
public final class TrackSnapshots {

	private TrackSnapshots() {}

	public static final class TrackSnapshot {

		private final Track track;
		private final int listIndex;

		private TrackSnapshot(Track track, int listIndex) {
			this.track = track;
			this.listIndex = listIndex;
		}

		public int listIndex() {
			return listIndex;
		}

		public void restoreInto(Timeline timeline) {
			if (timeline == null) return;
			timeline.insertTrackAt(Math.max(0, listIndex), track);
		}

		public String trackId() {
			return track.getId();
		}
	}

	public static TrackSnapshot copyOf(@Nullable Track source, int listIndex) {
		if (source == null) {
			return new TrackSnapshot(new Track("", "", TrackType.ANIMATION), listIndex);
		}
		Track copy = new Track(source.getId(), source.getName(), source.getType());
		copy.setEnabled(source.isEnabled());
		copy.setMuted(source.isMuted());
		copy.setSoloed(source.isSoloed());
		copy.setLocked(source.isLocked());
		if (source.getAudioData() != null) {
			copy.setAudioData(source.getAudioData());
		}
		List<Clip> clips = new ArrayList<>();
		for (Clip clip : source.getClips()) {
			Clip clipCopy = new Clip(clip.getId(), clip.getStartTimeSeconds(), clip.getEndTimeSeconds());
			clipCopy.setStartTimeSeconds(clip.getStartTimeSeconds());
			clipCopy.setEndTimeSeconds(clip.getEndTimeSeconds());
			for (TimelineEvent event : clip.getEvents()) {
				Map<String, Object> params = new HashMap<>(event.getParameters());
				clipCopy.addEvent(new TimelineEvent(
					event.getId(),
					event.getTimeSeconds(),
					event.getType(),
					params
				));
			}
			clips.add(clipCopy);
		}
		for (Clip c : clips) {
			copy.addClip(c);
		}
		return new TrackSnapshot(copy, listIndex);
	}

	public static int indexOfTrack(Timeline timeline, String trackId) {
		if (timeline == null || trackId == null) return -1;
		List<Track> tracks = timeline.getTracks();
		for (int i = 0; i < tracks.size(); i++) {
			if (trackId.equals(tracks.get(i).getId())) return i;
		}
		return -1;
	}
}