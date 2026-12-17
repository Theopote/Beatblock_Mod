package com.beatblock.timeline.project;

import com.beatblock.BeatBlock;
import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.util.BoundedJsonReader;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 时间线 clips/events ↔ JSON（.osc 持久化：音频 / 动画 / 摄像机 / 全局事件轨）。
 */
public final class TimelineAnimationPersistence {

	private static final List<String> CORE_TRACK_IDS = List.of(
		Timeline.TRACK_ID_AUDIO,
		Timeline.TRACK_ID_ANIMATION_BLOCK,
		Timeline.TRACK_ID_ANIMATION_AUTO,
		Timeline.TRACK_ID_CAMERA,
		Timeline.TRACK_ID_GLOBAL
	);

	private TimelineAnimationPersistence() {}

	public static JsonArray toJson(Timeline timeline) {
		JsonArray tracksArr = new JsonArray();
		if (timeline == null) return tracksArr;
		for (String trackId : collectPersistedTrackIds(timeline)) {
			Track track = timeline.getTrack(trackId);
			if (track == null) continue;
			if (track.getClips().isEmpty() && !persistWhenEmpty(trackId, track)) {
				continue;
			}
			tracksArr.add(trackToJson(trackId, track));
		}
		return tracksArr;
	}

	private static boolean persistWhenEmpty(String trackId, Track track) {
		if (CORE_TRACK_IDS.contains(trackId)) return true;
		if (DynamicAnimationTrackSupport.isDynamicAnimationTrack(track)) return true;
		if (BuildLayerTrackSupport.isBuildLayerTrack(track)) return true;
		return Timeline.isBlockAnimationFeatureTrackId(trackId);
	}

	public static void loadInto(Timeline timeline, @Nullable JsonArray arr) {
		if (timeline == null) return;
		if (arr != null) {
			BoundedJsonReader.validateTree(arr, BoundedJsonReader.OSC_LIMITS);
		}

		List<String> fileDynamicOrder = parseDynamicTrackOrderFromFile(arr);
		Set<String> fileDynamicIds = Set.copyOf(fileDynamicOrder);
		removeDynamicTracksNotInFile(timeline, fileDynamicIds);

		LinkedHashSet<String> clearIds = new LinkedHashSet<>(collectPersistedTrackIds(timeline));
		for (String trackId : fileDynamicIds) {
			clearIds.add(trackId);
		}
		for (String trackId : clearIds) {
			clearTrack(timeline, trackId);
		}

		if (arr == null) {
			removeDynamicTracksNotInFile(timeline, Set.of());
			timeline.markAnimationEventsDirty();
			return;
		}

		Set<String> loadedDynamic = new HashSet<>();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			String trackId = obj.has("trackId") ? obj.get("trackId").getAsString() : "";
			if (DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId)) {
				if (!loadedDynamic.add(trackId)) {
					continue;
				}
			}
			trackFromJson(timeline, obj);
		}
		removeDynamicTracksNotInFile(timeline, fileDynamicIds);
		DynamicAnimationTrackSupport.applyPersistedDocumentOrder(timeline, fileDynamicOrder);
		BuildLayerTrackSupport.normalizeLoadedTracks(timeline);
		timeline.markAnimationEventsDirty();
	}

	private static List<String> parseDynamicTrackOrderFromFile(@Nullable JsonArray arr) {
		if (arr == null) return List.of();
		List<String> order = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < arr.size(); i++) {
			if (!arr.get(i).isJsonObject()) continue;
			JsonObject obj = arr.get(i).getAsJsonObject();
			String trackId = obj.has("trackId") ? obj.get("trackId").getAsString() : "";
			if (!DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId)) continue;
			if (seen.add(trackId)) {
				order.add(trackId);
			}
		}
		return order;
	}

	/** EE-109: file is authoritative — drop dynamic shells not present in the loaded set. */
	private static void removeDynamicTracksNotInFile(Timeline timeline, Set<String> allowedIds) {
		for (Track track : new ArrayList<>(DynamicAnimationTrackSupport.listTracks(timeline))) {
			String id = track.getId();
			if (id == null || !allowedIds.contains(id)) {
				timeline.removeTrack(id);
			}
		}
	}

	private static List<String> collectPersistedTrackIds(Timeline timeline) {
		java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>(CORE_TRACK_IDS);
		if (timeline == null) return new java.util.ArrayList<>(ids);
		for (Track track : timeline.getTracks()) {
			String trackId = track.getId();
			if (trackId == null || trackId.isBlank()) continue;
			if (Timeline.isBlockAnimationFeatureTrackId(trackId)
				|| BuildLayerTrackSupport.isBuildLayerTrack(track)
				|| DynamicAnimationTrackSupport.isDynamicAnimationTrack(track)
				|| CORE_TRACK_IDS.contains(trackId)) {
				ids.add(trackId);
			}
		}
		return new java.util.ArrayList<>(ids);
	}

	private static void clearTrack(Timeline timeline, String trackId) {
		if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
			timeline.clearCameraKeyframes();
		} else if (Timeline.TRACK_ID_GLOBAL.equals(trackId)) {
			timeline.clearGlobalEvents();
		} else {
			timeline.clearAnimationTrack(trackId);
		}
	}

	private static JsonObject trackToJson(String trackId, Track track) {
		JsonObject root = new JsonObject();
		root.addProperty("trackId", trackId);
		root.addProperty("trackType", track.getType().name());
		root.addProperty("trackName", track.getName());
		root.addProperty("enabled", track.isEnabled());
		root.addProperty("muted", track.isMuted());
		root.addProperty("soloed", track.isSoloed());
		root.addProperty("locked", track.isLocked());
		JsonArray clipsArr = new JsonArray();
		for (Clip clip : track.getClips()) {
			clipsArr.add(clipToJson(clip));
		}
		root.add("clips", clipsArr);
		return root;
	}

	private static JsonObject clipToJson(Clip clip) {
		JsonObject root = new JsonObject();
		root.addProperty("id", clip.getId());
		root.addProperty("startTimeSeconds", clip.getStartTimeSeconds());
		root.addProperty("endTimeSeconds", clip.getEndTimeSeconds());
		JsonArray eventsArr = new JsonArray();
		for (TimelineEvent event : clip.getEvents()) {
			eventsArr.add(eventToJson(event));
		}
		root.add("events", eventsArr);
		return root;
	}

	private static JsonObject eventToJson(TimelineEvent event) {
		JsonObject root = new JsonObject();
		root.addProperty("id", event.getId());
		root.addProperty("timeSeconds", event.getTimeSeconds());
		root.addProperty("type", event.getType().name());
		root.add("parameters", paramsToJson(event.getParameters()));
		return root;
	}

	private static void trackFromJson(Timeline timeline, JsonObject root) {
		if (root == null || !root.has("trackId")) return;
		String trackId = root.get("trackId").getAsString();
		Track track = ensureTrack(timeline, trackId, root);
		if (track == null || !root.has("clips") || !root.get("clips").isJsonArray()) return;
		if (root.has("trackName")) {
			track.setName(root.get("trackName").getAsString());
		}
		if (root.has("enabled")) {
			track.setEnabled(root.get("enabled").getAsBoolean());
		}
		if (root.has("muted")) {
			track.setMuted(root.get("muted").getAsBoolean());
		}
		if (root.has("soloed")) {
			track.setSoloed(root.get("soloed").getAsBoolean());
		}
		if (root.has("locked")) {
			track.setLocked(root.get("locked").getAsBoolean());
		}
		JsonArray clipsArr = root.getAsJsonArray("clips");
		for (int i = 0; i < clipsArr.size(); i++) {
			if (!clipsArr.get(i).isJsonObject()) continue;
			clipFromJson(track, clipsArr.get(i).getAsJsonObject());
		}
		timeline.markAnimationEventsDirty(trackId);
	}

	private static @Nullable Track ensureTrack(Timeline timeline, String trackId, JsonObject root) {
		if (timeline == null || trackId == null) return null;
		Track existing = timeline.getTrack(trackId);
		if (existing != null) return existing;
		if (BuildLayerTrackSupport.isBuildLayerTrackId(trackId)) {
			Track track = new Track(trackId, BuildLayerTrackSupport.nextDefaultTrackName(timeline),
				com.beatblock.timeline.TrackType.BUILD_LAYER);
			timeline.addTrack(track);
			return track;
		}
		if (Timeline.isBlockAnimationFeatureTrackId(trackId)) {
			String featureKey = Timeline.blockAnimationFeatureKeyFromTrackId(trackId);
			Track track = new Track(trackId, featureKey, TrackType.ANIMATION);
			timeline.addTrack(track);
			return track;
		}
		TrackType type = TrackType.ANIMATION;
		if (root != null && root.has("trackType")) {
			try {
				type = TrackType.valueOf(root.get("trackType").getAsString());
			} catch (IllegalArgumentException ignored) {
				BeatBlock.LOGGER.debug("Unknown trackType in .osc for {}", trackId);
			}
		}
		if (type == TrackType.ANIMATION && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(trackId)) {
			String displayName = root != null && root.has("trackName")
				? root.get("trackName").getAsString()
				: DynamicAnimationTrackSupport.nextDefaultTrackName(timeline);
			Track track = new Track(trackId, displayName, TrackType.ANIMATION);
			DynamicAnimationTrackSupport.insertTrack(timeline, track);
			return track;
		}
		return null;
	}

	private static void clipFromJson(Track track, JsonObject root) {
		if (track == null || root == null) return;
		String id = root.has("id") ? root.get("id").getAsString() : "";
		double start = root.has("startTimeSeconds") ? root.get("startTimeSeconds").getAsDouble() : 0;
		double end = root.has("endTimeSeconds") ? root.get("endTimeSeconds").getAsDouble() : start;
		Clip clip = new Clip(id, start, end);
		track.addClip(clip);
		if (!root.has("events") || !root.get("events").isJsonArray()) return;
		JsonArray eventsArr = root.getAsJsonArray("events");
		for (int i = 0; i < eventsArr.size(); i++) {
			if (!eventsArr.get(i).isJsonObject()) continue;
			TimelineEvent event = eventFromJson(eventsArr.get(i).getAsJsonObject());
			if (event != null) clip.addEvent(event);
		}
	}

	private static @Nullable TimelineEvent eventFromJson(JsonObject root) {
		if (root == null) return null;
		String id = root.has("id") ? root.get("id").getAsString() : "";
		double time = root.has("timeSeconds") ? root.get("timeSeconds").getAsDouble() : 0;
		EventType type = EventType.ANIMATION;
		if (root.has("type")) {
			try {
				type = EventType.valueOf(root.get("type").getAsString());
			} catch (IllegalArgumentException e) {
				BeatBlock.LOGGER.debug("Unknown event type in .osc, using ANIMATION", e);
			}
		}
		Map<String, Object> params = paramsFromJson(root.has("parameters") ? root.get("parameters") : null);
		return new TimelineEvent(id, time, type, params);
	}

	private static JsonObject paramsToJson(Map<String, Object> params) {
		JsonObject root = new JsonObject();
		if (params == null) return root;
		for (Map.Entry<String, Object> entry : params.entrySet()) {
			if (entry.getKey() == null || entry.getValue() == null) continue;
			Object value = entry.getValue();
			if (value instanceof Number number) {
				root.addProperty(entry.getKey(), number);
			} else if (value instanceof Boolean bool) {
				root.addProperty(entry.getKey(), bool);
			} else {
				root.addProperty(entry.getKey(), String.valueOf(value));
			}
		}
		return root;
	}

	private static Map<String, Object> paramsFromJson(@Nullable JsonElement element) {
		Map<String, Object> out = new HashMap<>();
		if (element == null || element.isJsonNull() || !element.isJsonObject()) return out;
		JsonObject obj = element.getAsJsonObject();
		for (String key : obj.keySet()) {
			JsonElement value = obj.get(key);
			if (value == null || value.isJsonNull()) continue;
			if (value.isJsonPrimitive()) {
				var prim = value.getAsJsonPrimitive();
				if (prim.isBoolean()) out.put(key, prim.getAsBoolean());
				else if (prim.isNumber()) out.put(key, prim.getAsDouble());
				else out.put(key, prim.getAsString());
			} else {
				out.put(key, value.toString());
			}
		}
		return out;
	}
}
