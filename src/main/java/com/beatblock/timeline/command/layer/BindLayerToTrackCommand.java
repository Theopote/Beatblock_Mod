package com.beatblock.timeline.command.layer;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.AppliedCommand;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;

import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 将 FREE_HIDDEN 图层绑定到指定建造图层轨道：创建 Clip + BUILD 事件，图层进入 BOUND_TO_TRACK。
 * <p>
 * BB-205: first apply freezes clip/event identity; redo restores that snapshot without
 * regenerating IDs. Undo restores prior binding and show duration.
 */
public final class BindLayerToTrackCommand implements AppliedCommand {

	public static final double DEFAULT_CLIP_DURATION_SECONDS = 2.0;

	private final Timeline timeline;
	private final BuildLayerManager layerManager;
	private final String layerId;
	private final @Nullable String targetTrackId;
	private final double clipStartSeconds;
	private final double clipDurationSeconds;

	private @Nullable String createdClipId;
	private @Nullable String createdEventId;
	private @Nullable Clip frozenClip;
	private @Nullable String previousBoundClipId;
	private @Nullable LayerVisibilityState previousState;
	private double previousDurationSeconds;
	private double durationAfterSeconds;
	private boolean applied;

	public BindLayerToTrackCommand(
		Timeline timeline,
		BuildLayerManager layerManager,
		com.beatblock.timeline.command.CommandManager commandManager,
		String layerId,
		double clipStartSeconds,
		double clipDurationSeconds
	) {
		this(timeline, layerManager, layerId, null, clipStartSeconds, clipDurationSeconds);
	}

	public BindLayerToTrackCommand(
		Timeline timeline,
		BuildLayerManager layerManager,
		String layerId,
		@Nullable String targetTrackId,
		double clipStartSeconds,
		double clipDurationSeconds
	) {
		this.timeline = timeline;
		this.layerManager = layerManager;
		this.layerId = layerId;
		this.targetTrackId = targetTrackId;
		this.clipStartSeconds = Math.max(0, clipStartSeconds);
		this.clipDurationSeconds = clipDurationSeconds > 0 ? clipDurationSeconds : DEFAULT_CLIP_DURATION_SECONDS;
	}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	@Override
	public void execute() {
		if (applied) {
			return;
		}
		BuildLayer layer = layerManager != null ? layerManager.get(layerId) : null;
		if (layer == null || timeline == null) {
			return;
		}

		if (frozenClip != null && createdClipId != null && createdEventId != null) {
			if (!canReapply(layer)) {
				return;
			}
			if (!restoreFrozenClip(layer)) {
				return;
			}
			applied = true;
			return;
		}

		if (!layer.canBindToTrack()) {
			return;
		}

		Track track = resolveTargetTrack();
		if (track == null) {
			return;
		}

		previousState = layer.getState();
		previousBoundClipId = layer.getBoundClipId();
		previousDurationSeconds = timeline.getDurationSeconds();

		createdClipId = "clip_layer_" + UUID.randomUUID().toString().substring(0, 8);
		createdEventId = "evt_layer_" + UUID.randomUUID().toString().substring(0, 8);
		double duration = clipDurationSeconds > 0
			? clipDurationSeconds
			: com.beatblock.timeline.layer.BuildLayerDragDropHandler.computeClipDuration(layer, timeline);
		double clipEnd = clipStartSeconds + duration;

		Clip clip = new Clip(createdClipId, clipStartSeconds, clipEnd);
		Map<String, Object> params = new AnimationEventParams(
			TimelineAnimationActionMode.BUILD,
			"",
			layer.getStageObjectId(),
			1f,
			duration,
			TimelineEventOrigin.MANUAL,
			Map.of(
				"layerId", layer.getId(),
				"buildMode", "WALL",
				"buildDissolve", "false",
				"layerBound", "true"
			)
		).toParameterMap();

		TimelineEvent event = new TimelineEvent(
			createdEventId,
			clipStartSeconds,
			EventType.ANIMATION,
			params
		);
		clip.addEvent(event);
		track.addClip(clip);

		BuildLayerManager.BindOutcome outcome = layerManager.bindToClip(layer, createdClipId, timeline);
		if (outcome != BuildLayerManager.BindOutcome.OK) {
			track.removeClip(createdClipId);
			createdClipId = null;
			createdEventId = null;
			return;
		}
		frozenClip = copyClip(clip);
		durationAfterSeconds = Math.max(previousDurationSeconds, clipEnd);
		timeline.markAnimationEventsDirty(track.getId());
		timeline.setDurationSeconds(durationAfterSeconds);
		applied = true;
	}

	private boolean canReapply(BuildLayer layer) {
		if (createdClipId == null || frozenClip == null) {
			return false;
		}
		if (layer.getState() != LayerVisibilityState.FREE_HIDDEN
			&& layer.getState() != LayerVisibilityState.FREE_VISIBLE) {
			// After undo, restoreBinding may leave FREE_HIDDEN; rebind needs canBindToTrack.
			if (!layer.canBindToTrack()) {
				return false;
			}
		}
		Track track = resolveTargetTrack();
		if (track == null) {
			return false;
		}
		return track.getClip(createdClipId) == null;
	}

	private boolean restoreFrozenClip(BuildLayer layer) {
		Track track = resolveTargetTrack();
		if (track == null || frozenClip == null || createdClipId == null) {
			return false;
		}
		previousState = layer.getState();
		previousBoundClipId = layer.getBoundClipId();
		Clip restored = copyClip(frozenClip);
		track.addClip(restored);
		BuildLayerManager.BindOutcome outcome = layerManager.bindToClip(layer, createdClipId, timeline);
		if (outcome != BuildLayerManager.BindOutcome.OK) {
			track.removeClip(createdClipId);
			return false;
		}
		timeline.markAnimationEventsDirty(track.getId());
		timeline.setDurationSeconds(durationAfterSeconds);
		return true;
	}

	private @Nullable Track resolveTargetTrack() {
		if (timeline == null) {
			return null;
		}
		BuildLayerTrackSupport.normalizeLoadedTracks(timeline);
		if (targetTrackId != null && !targetTrackId.isBlank()) {
			Track explicit = timeline.getTrack(targetTrackId);
			if (explicit != null && BuildLayerTrackSupport.isBuildLayerTrack(explicit)) {
				return explicit;
			}
			return null;
		}
		return BuildLayerTrackSupport.ensureDefaultTrack(timeline);
	}

	@Override
	public void undo() {
		if (!applied || timeline == null || createdClipId == null) {
			return;
		}
		BuildLayer layer = layerManager != null ? layerManager.get(layerId) : null;

		Track track = findTrackContainingClip(createdClipId);
		if (track != null) {
			track.removeClip(createdClipId);
			timeline.markAnimationEventsDirty(track.getId());
		}

		if (layer != null) {
			layerManager.restoreBinding(layer, previousBoundClipId, previousState);
		}
		timeline.setDurationSeconds(previousDurationSeconds);
		applied = false;
	}

	private @Nullable Track findTrackContainingClip(String clipId) {
		for (Track candidate : BuildLayerTrackSupport.listTracks(timeline)) {
			if (candidate.getClip(clipId) != null) {
				return candidate;
			}
		}
		Track legacy = timeline.getTrack(BuildLayerTrackSupport.LEGACY_TRACK_ID);
		if (legacy != null && legacy.getClip(clipId) != null) {
			return legacy;
		}
		return null;
	}

	private static Clip copyClip(Clip source) {
		Clip copy = new Clip(source.getId(), source.getStartTimeSeconds(), source.getEndTimeSeconds());
		for (TimelineEvent event : source.getEvents()) {
			if (event == null) {
				continue;
			}
			Map<String, Object> params = new HashMap<>(event.getParameters());
			copy.addEvent(new TimelineEvent(
				event.getId(), event.getTimeSeconds(), event.getType(), params));
		}
		return copy;
	}

	public @Nullable String getCreatedClipId() {
		return applied ? createdClipId : null;
	}

	public @Nullable String getCreatedEventId() {
		return applied ? createdEventId : null;
	}

	public boolean isApplied() {
		return applied;
	}

	public @Nullable String getTargetTrackId() {
		Track track = findTrackContainingClip(createdClipId != null ? createdClipId : "");
		return track != null ? track.getId() : targetTrackId;
	}
}
