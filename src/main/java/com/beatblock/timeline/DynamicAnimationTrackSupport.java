package com.beatblock.timeline;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * EE.1: user-created ANIMATION tracks (not core block/auto/feature IDs).
 */
public final class DynamicAnimationTrackSupport {

	public static final String TRACK_ID_PREFIX = "animation_dyn_";
	/**
	 * EE.2.3 document cap (UI row model is no longer limited to 32). Clip lane binding still uses
	 * {@link #LEGACY_CLIP_CONTENT_SLOTS} until EE.2.4.
	 */
	public static final int MAX_TRACKS = 64;

	/** Rows with legacy clip draw/bind in the fixed slot bridge (EE.2.4 removes this). */
	public static final int LEGACY_CLIP_CONTENT_SLOTS = 32;

	private DynamicAnimationTrackSupport() {}

	public static boolean isDynamicAnimationTrackId(@Nullable String trackId) {
		return trackId != null && trackId.startsWith(TRACK_ID_PREFIX);
	}

	public static boolean isDynamicAnimationTrack(@Nullable Track track) {
		return track != null
			&& track.getType() == TrackType.ANIMATION
			&& isDynamicAnimationTrackId(track.getId());
	}

	public static List<Track> listTracks(@Nullable Timeline timeline) {
		List<Track> out = new ArrayList<>();
		if (timeline == null) return out;
		for (Track track : timeline.getTracks()) {
			if (isDynamicAnimationTrack(track)) {
				out.add(track);
			}
		}
		return out;
	}

	public static boolean canCreateMore(@Nullable Timeline timeline) {
		return listTracks(timeline).size() < MAX_TRACKS;
	}

	public static String nextTrackId() {
		return TRACK_ID_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	public static String nextDefaultTrackName(@Nullable Timeline timeline) {
		int n = listTracks(timeline).size() + 1;
		return "Animation " + n;
	}

	/** Insert dynamic track before build-layer / camera tracks in document order. */
	public static void insertTrack(Timeline timeline, Track track) {
		if (timeline == null || track == null) return;
		List<Track> tracks = new ArrayList<>(timeline.getTracks());
		int insertAt = tracks.size();
		for (int i = 0; i < tracks.size(); i++) {
			Track t = tracks.get(i);
			if (t.getType() == TrackType.BUILD_LAYER
				|| Timeline.TRACK_ID_CAMERA.equals(t.getId())
				|| Timeline.TRACK_ID_GLOBAL.equals(t.getId())) {
				insertAt = i;
				break;
			}
		}
		timeline.insertTrackAt(insertAt, track);
	}

	/** EE-109: reorder dynamic tracks to match persisted file order (stable relative to build/camera). */
	public static void applyPersistedDocumentOrder(Timeline timeline, List<String> orderedIds) {
		if (timeline == null || orderedIds == null || orderedIds.isEmpty()) return;
		List<Track> tracks = new ArrayList<>(timeline.getTracks());
		List<Track> orderedDynamics = new ArrayList<>();
		for (String id : orderedIds) {
			Track t = timeline.getTrack(id);
			if (t != null && isDynamicAnimationTrack(t)) {
				orderedDynamics.add(t);
			}
		}
		if (orderedDynamics.isEmpty()) return;
		tracks.removeIf(DynamicAnimationTrackSupport::isDynamicAnimationTrack);
		int insertAt = tracks.size();
		for (int i = 0; i < tracks.size(); i++) {
			Track t = tracks.get(i);
			if (t.getType() == TrackType.BUILD_LAYER
				|| Timeline.TRACK_ID_CAMERA.equals(t.getId())
				|| Timeline.TRACK_ID_GLOBAL.equals(t.getId())) {
				insertAt = i;
				break;
			}
		}
		tracks.addAll(insertAt, orderedDynamics);
		timeline.replaceTrackList(tracks);
	}
}