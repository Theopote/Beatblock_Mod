package com.beatblock.timeline.generation;

import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.PhraseCompileTraceStore;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.ImmutableParameterMaps;
import com.beatblock.timeline.MarkerEditState;
import com.beatblock.timeline.MarkerOrigin;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Snapshot of Timeline tracks + markers + choreography metadata + BuildLayer bind state
 * for one document-snapshot undo transaction.
 */
public final class GenerationDocumentSnapshot {

	private static final String[] CORE_TRACK_IDS = {
		Timeline.TRACK_ID_ANIMATION_AUTO,
		Timeline.TRACK_ID_ANIMATION_BLOCK,
		Timeline.TRACK_ID_CAMERA,
		Timeline.TRACK_ID_GLOBAL
	};

	private record ClipSnapshot(
		String clipId,
		double startTimeSeconds,
		double endTimeSeconds,
		List<TimelineEvent> events,
		Map<String, Object> metadataByPrefix
	) {
		private ClipSnapshot {
			events = events != null ? List.copyOf(events) : List.of();
			metadataByPrefix = ImmutableParameterMaps.freeze(metadataByPrefix);
		}
	}

	private record TrackSnapshot(
		String trackId,
		String name,
		TrackType type,
		List<ClipSnapshot> clips
	) {
		private TrackSnapshot {
			clips = clips != null ? List.copyOf(clips) : List.of();
		}
	}

	private record LayerBindSnapshot(
		String layerId,
		@Nullable String boundClipId,
		LayerVisibilityState state
	) {}

	/** BB-331: Timeline markers live outside tracks and must be snapshotted explicitly. */
	private record MarkerSnapshot(
		String id,
		double timeSeconds,
		String name,
		MarkerType type,
		MarkerOrigin origin,
		MarkerEditState editState
	) {
		private MarkerSnapshot {
			id = id != null ? id : "";
			name = name != null ? name : "";
			type = type != null ? type : MarkerType.GENERIC;
			origin = origin != null ? origin : MarkerOrigin.MANUAL;
			editState = editState != null ? editState : MarkerEditState.USER_EDITED;
		}

		private TimelineMarker toMarker() {
			return new TimelineMarker(id, timeSeconds, name, type, origin, editState);
		}

		private static MarkerSnapshot from(TimelineMarker marker) {
			return new MarkerSnapshot(
				marker.getId(),
				marker.getTimeSeconds(),
				marker.getName(),
				marker.getType(),
				marker.getOrigin(),
				marker.getEditState()
			);
		}
	}

	private final Map<String, TrackSnapshot> tracksById;
	private final @Nullable Object choreographyPlan;
	private final @Nullable Object autoMapConfig;
	private final @Nullable Object phraseCompileTraces;
	private final List<LayerBindSnapshot> layerBinds;
	private final List<MarkerSnapshot> markers;

	private GenerationDocumentSnapshot(
		Map<String, TrackSnapshot> tracksById,
		@Nullable Object choreographyPlan,
		@Nullable Object autoMapConfig,
		@Nullable Object phraseCompileTraces,
		List<LayerBindSnapshot> layerBinds,
		List<MarkerSnapshot> markers
	) {
		this.tracksById = Map.copyOf(tracksById != null ? tracksById : Map.of());
		this.choreographyPlan = choreographyPlan;
		this.autoMapConfig = autoMapConfig;
		this.phraseCompileTraces = phraseCompileTraces;
		this.layerBinds = List.copyOf(layerBinds != null ? layerBinds : List.of());
		this.markers = List.copyOf(markers != null ? markers : List.of());
	}

	public static GenerationDocumentSnapshot capture(
		@Nullable Timeline timeline,
		@Nullable BuildLayerManager layerManager
	) {
		Map<String, TrackSnapshot> tracksById = new LinkedHashMap<>();
		if (timeline == null) {
			return new GenerationDocumentSnapshot(tracksById, null, null, null, List.of(), List.of());
		}
		for (String trackId : trackedTrackIds(timeline)) {
			Track track = timeline.getTrack(trackId);
			if (track == null) {
				continue;
			}
			tracksById.put(trackId, captureTrack(timeline, track));
		}
		List<LayerBindSnapshot> binds = new ArrayList<>();
		if (layerManager != null) {
			for (BuildLayer layer : layerManager.getAll()) {
				if (layer == null) continue;
				binds.add(new LayerBindSnapshot(
					layer.getId(),
					layer.getBoundClipId(),
					layer.getState()
				));
			}
		}
		List<MarkerSnapshot> markerSnaps = new ArrayList<>();
		for (TimelineMarker marker : timeline.getMarkers()) {
			if (marker != null) {
				markerSnaps.add(MarkerSnapshot.from(marker));
			}
		}
		return new GenerationDocumentSnapshot(
			tracksById,
			timeline.getMetadata(ChoreographyPlanStore.KEY_PLAN),
			timeline.getMetadata(ChoreographyPlanStore.KEY_CONFIG),
			timeline.getMetadata(PhraseCompileTraceStore.METADATA_KEY),
			binds,
			markerSnaps
		);
	}

	/**
	 * Restore snapshot into the live document.
	 *
	 * @return {@code false} when a required bind/track/marker restore failed (BB-237 / BB-331)
	 */
	public boolean restore(@Nullable Timeline timeline, @Nullable BuildLayerManager layerManager) {
		if (timeline == null) {
			return true;
		}

		// Only restore tracks that existed in the snapshot — do not invent missing CORE tracks (BB-224).
		Set<String> desiredIds = new LinkedHashSet<>(tracksById.keySet());

		// Remove tracks that generation introduced and that are absent from this snapshot.
		for (Track existing : new ArrayList<>(timeline.getTracks())) {
			if (existing == null || existing.getId() == null) {
				continue;
			}
			String trackId = existing.getId();
			if (!desiredIds.contains(trackId) && isGeneratorOwnedTrack(existing, trackId)) {
				for (Clip clip : new ArrayList<>(existing.getClips())) {
					Map<String, Object> clipMeta =
						TimelineInteractionClipboard.captureClipMetadataByPrefix(timeline, clip.getId());
					TimelineInteractionClipboard.clearClipMetadataByPrefix(
						timeline, clip.getId(), clipMeta);
				}
				timeline.removeTrack(trackId);
			}
		}

		for (String trackId : desiredIds) {
			TrackSnapshot snapshot = tracksById.get(trackId);
			if (snapshot == null) {
				continue;
			}
			Track track = ensureTrack(timeline, trackId, snapshot);
			if (track == null) {
				return false;
			}
			if (snapshot.name() != null && !snapshot.name().isBlank()) {
				track.setName(snapshot.name());
			}
			if (snapshot.type() != null) {
				track.setType(snapshot.type());
			}
			for (Clip existing : new ArrayList<>(track.getClips())) {
				Map<String, Object> existingMeta =
					TimelineInteractionClipboard.captureClipMetadataByPrefix(timeline, existing.getId());
				TimelineInteractionClipboard.clearClipMetadataByPrefix(
					timeline, existing.getId(), existingMeta);
				track.removeClip(existing.getId());
			}
			for (ClipSnapshot clipSnap : snapshot.clips()) {
				Clip clip = new Clip(clipSnap.clipId(), clipSnap.startTimeSeconds(), clipSnap.endTimeSeconds());
				for (TimelineEvent event : clipSnap.events()) {
					clip.addEvent(copyEvent(event));
				}
				track.addClip(clip);
				TimelineInteractionClipboard.applyClipMetadataByPrefix(
					timeline, clipSnap.clipId(), clipSnap.metadataByPrefix());
			}
			timeline.markAnimationEventsDirty(trackId);
		}

		timeline.setMetadata(ChoreographyPlanStore.KEY_PLAN, choreographyPlan);
		timeline.setMetadata(ChoreographyPlanStore.KEY_CONFIG, autoMapConfig);
		timeline.setMetadata(PhraseCompileTraceStore.METADATA_KEY, phraseCompileTraces);

		List<TimelineMarker> restoredMarkers = new ArrayList<>(markers.size());
		for (MarkerSnapshot snap : markers) {
			if (snap == null || snap.id().isBlank()) {
				return false;
			}
			restoredMarkers.add(snap.toMarker());
		}
		if (!timeline.restoreMarkersExact(restoredMarkers)) {
			return false;
		}

		if (layerManager == null) {
			return true;
		}
		for (LayerBindSnapshot bind : layerBinds) {
			BuildLayer layer = layerManager.get(bind.layerId());
			if (layer == null) {
				continue;
			}
			BuildLayerManager.BindOutcome outcome = layerManager.restoreBinding(
				layer, bind.boundClipId(), bind.state(), timeline);
			if (outcome != BuildLayerManager.BindOutcome.OK
				&& bind.state() == LayerVisibilityState.BOUND_TO_TRACK) {
				com.beatblock.BeatBlock.LOGGER.warn(
					"Generation snapshot bind restore refused for {}: {}",
					bind.layerId(), outcome);
				return false;
			}
		}
		return true;
	}

	private static boolean isGeneratorOwnedTrack(Track track, String trackId) {
		if (BuildLayerTrackSupport.isBuildLayerTrack(track)) {
			return true;
		}
		return Timeline.TRACK_ID_ANIMATION_AUTO.equals(trackId)
			|| Timeline.TRACK_ID_ANIMATION_BLOCK.equals(trackId)
			|| Timeline.TRACK_ID_CAMERA.equals(trackId)
			|| Timeline.TRACK_ID_GLOBAL.equals(trackId);
	}

	/** Structural equality used to skip no-op generate history entries (BB-212). */
	public boolean sameDocumentContent(@Nullable GenerationDocumentSnapshot other) {
		if (other == null) {
			return false;
		}
		if (!Objects.equals(layerBinds, other.layerBinds)) {
			return false;
		}
		if (!Objects.equals(markers, other.markers)) {
			return false;
		}
		if (!Objects.equals(choreographyPlan, other.choreographyPlan)
			|| !Objects.equals(autoMapConfig, other.autoMapConfig)
			|| !Objects.equals(phraseCompileTraces, other.phraseCompileTraces)) {
			return false;
		}
		if (!tracksById.keySet().equals(other.tracksById.keySet())) {
			return false;
		}
		for (Map.Entry<String, TrackSnapshot> entry : tracksById.entrySet()) {
			TrackSnapshot left = entry.getValue();
			TrackSnapshot right = other.tracksById.get(entry.getKey());
			if (!trackContentEqual(left, right)) {
				return false;
			}
		}
		return true;
	}

	private static boolean trackContentEqual(@Nullable TrackSnapshot left, @Nullable TrackSnapshot right) {
		if (left == null || right == null) {
			return left == right;
		}
		if (!Objects.equals(left.trackId(), right.trackId())
			|| !Objects.equals(left.name(), right.name())
			|| left.type() != right.type()
			|| left.clips().size() != right.clips().size()) {
			return false;
		}
		for (int i = 0; i < left.clips().size(); i++) {
			if (!clipContentEqual(left.clips().get(i), right.clips().get(i))) {
				return false;
			}
		}
		return true;
	}

	private static boolean clipContentEqual(ClipSnapshot left, ClipSnapshot right) {
		if (!Objects.equals(left.clipId(), right.clipId())
			|| Double.compare(left.startTimeSeconds(), right.startTimeSeconds()) != 0
			|| Double.compare(left.endTimeSeconds(), right.endTimeSeconds()) != 0
			|| !Objects.equals(left.metadataByPrefix(), right.metadataByPrefix())
			|| left.events().size() != right.events().size()) {
			return false;
		}
		for (int i = 0; i < left.events().size(); i++) {
			if (!eventContentEqual(left.events().get(i), right.events().get(i))) {
				return false;
			}
		}
		return true;
	}

	private static boolean eventContentEqual(TimelineEvent left, TimelineEvent right) {
		return Objects.equals(left.getId(), right.getId())
			&& Double.compare(left.getTimeSeconds(), right.getTimeSeconds()) == 0
			&& left.getType() == right.getType()
			&& Objects.equals(left.getParameters(), right.getParameters());
	}

	private static @Nullable Track ensureTrack(
		Timeline timeline,
		String trackId,
		@Nullable TrackSnapshot snapshot
	) {
		Track existing = timeline.getTrack(trackId);
		if (existing != null) {
			return existing;
		}
		TrackType type = snapshot != null && snapshot.type() != null
			? snapshot.type()
			: inferTrackType(trackId);
		if (type == null) {
			return null;
		}
		String name = snapshot != null && snapshot.name() != null && !snapshot.name().isBlank()
			? snapshot.name()
			: trackId;
		Track created = new Track(trackId, name, type);
		timeline.addTrack(created);
		return created;
	}

	private static @Nullable TrackType inferTrackType(String trackId) {
		if (BuildLayerTrackSupport.isBuildLayerTrackId(trackId)) {
			return TrackType.BUILD_LAYER;
		}
		if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
			return TrackType.CAMERA;
		}
		if (Timeline.TRACK_ID_AUDIO.equals(trackId)) {
			return TrackType.AUDIO;
		}
		if (Timeline.TRACK_ID_GLOBAL.equals(trackId)) {
			return TrackType.PARTICLE;
		}
		if (Timeline.TRACK_ID_ANIMATION_AUTO.equals(trackId)
			|| Timeline.TRACK_ID_ANIMATION_BLOCK.equals(trackId)
			|| Timeline.isBlockAnimationFeatureTrackId(trackId)) {
			return TrackType.ANIMATION;
		}
		return null;
	}

	private static List<String> trackedTrackIds(Timeline timeline) {
		// Preserve timeline track order; only include CORE ids that actually exist (BB-224).
		List<String> ids = new ArrayList<>();
		Set<String> seen = new LinkedHashSet<>();
		for (Track track : timeline.getTracks()) {
			if (track == null || track.getId() == null || track.getId().isBlank()) {
				continue;
			}
			String id = track.getId();
			if (seen.add(id)) {
				ids.add(id);
			}
		}
		for (String coreId : CORE_TRACK_IDS) {
			if (timeline.getTrack(coreId) != null && seen.add(coreId)) {
				ids.add(coreId);
			}
		}
		return ids;
	}

	private static TrackSnapshot captureTrack(Timeline timeline, Track track) {
		List<ClipSnapshot> clips = new ArrayList<>();
		for (Clip clip : track.getClips()) {
			List<TimelineEvent> events = new ArrayList<>();
			for (TimelineEvent event : clip.getEvents()) {
				events.add(copyEvent(event));
			}
			clips.add(new ClipSnapshot(
				clip.getId(),
				clip.getStartTimeSeconds(),
				clip.getEndTimeSeconds(),
				events,
				TimelineInteractionClipboard.captureClipMetadataByPrefix(timeline, clip.getId())
			));
		}
		return new TrackSnapshot(track.getId(), track.getName(), track.getType(), clips);
	}

	private static TimelineEvent copyEvent(TimelineEvent source) {
		return new TimelineEvent(
			source.getId(),
			source.getTimeSeconds(),
			source.getType(),
			ImmutableParameterMaps.freeze(source.getParameters())
		);
	}
}
