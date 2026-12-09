package com.beatblock.engine.layer;

import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * BuildLayer ↔ Timeline clip binding helpers shared by delete/cut/load paths.
 */
public final class BuildLayerBindingSupport {

	public record BindingSnapshot(
		@NonNull String layerId,
		@Nullable String boundClipId,
		@NonNull LayerVisibilityState state
	) {}

	/** Load-time binding diagnosis (BB-202); never mutates world blocks. */
	public enum BindingIssueKind {
		MISSING_CLIP,
		MISSING_BINDING_EVENT,
		DUPLICATE_BINDING,
		WRONG_LAYER_ID,
		INCOMPATIBLE_TRACK,
		STATE_MISMATCH,
		STALE_STAGE_OBJECT
	}

	public record BindingIssue(
		@NonNull BindingIssueKind kind,
		@NonNull String layerId,
		@Nullable String clipId,
		@NonNull String detail
	) {}

	private BuildLayerBindingSupport() {}

	/**
	 * Unified binding-event recognition (BB-203 / BB-186).
	 * Requires ANIMATION + BUILD action, {@code layerBound=true}, matching {@code layerId},
	 * and matching StageObject target when present on the layer.
	 */
	public static boolean isLayerBindingEvent(@Nullable TimelineEvent event, @Nullable BuildLayer layer) {
		if (event == null || layer == null) return false;
		if (event.getType() != EventType.ANIMATION) return false;
		Object bound = event.getParameter("layerBound");
		if (bound == null || !"true".equalsIgnoreCase(String.valueOf(bound).trim())) {
			return false;
		}
		Object layerId = event.getParameter("layerId");
		if (!layer.getId().equals(layerId)) {
			return false;
		}
		AnimationEventParams params = AnimationEventParams.fromParameterMap(event.getParameters());
		boolean buildAction = params.actionMode() == TimelineAnimationActionMode.BUILD
			|| event.getParameter("buildMode") != null
			|| "build".equalsIgnoreCase(params.animationType());
		if (!buildAction) {
			return false;
		}
		String stageObjectId = layer.getStageObjectId();
		if (stageObjectId != null && !stageObjectId.isBlank()) {
			String target = params.targetObject();
			if (target != null && !target.isBlank() && !stageObjectId.equals(target)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * If {@code event} is the binding event for the layer currently bound to {@code clipId},
	 * unbinds the layer and returns a snapshot for undo. Otherwise returns null.
	 */
	public static @Nullable BindingSnapshot unbindIfBindingEvent(
		@Nullable BuildLayerManager manager,
		@Nullable String clipId,
		@Nullable TimelineEvent event
	) {
		if (manager == null || clipId == null || clipId.isBlank() || event == null) {
			return null;
		}
		BuildLayer layer = manager.getByClipId(clipId);
		if (!isLayerBindingEvent(event, layer)) {
			return null;
		}
		BindingSnapshot snapshot = new BindingSnapshot(layer.getId(), layer.getBoundClipId(), layer.getState());
		manager.unbindFromClip(layer);
		return snapshot;
	}

	public static void restoreBinding(
		@Nullable BuildLayerManager manager,
		@Nullable BindingSnapshot snapshot
	) {
		if (manager == null || snapshot == null) return;
		BuildLayer layer = manager.get(snapshot.layerId());
		if (layer == null) return;
		manager.restoreBinding(layer, snapshot.boundClipId(), snapshot.state());
	}

	/**
	 * Clears dangling bindings after load:
	 * <ul>
	 *   <li>{@code BOUND_TO_TRACK} with missing clip → unbind</li>
	 *   <li>non-bound state with leftover {@code boundClipId} → clear</li>
	 *   <li>missing binding event / wrong layer / duplicate / bad track → unbind or clear</li>
	 * </ul>
	 * Reconciliation is deferred until the project is ready; a null timeline means unknown, not empty.
	 * Never mutates world blocks.
	 *
	 * @return number of layers adjusted
	 */
	public static int reconcileBindings(
		@Nullable BuildLayerManager manager,
		@Nullable Timeline timeline
	) {
		return reconcileBindings(manager, timeline, true);
	}

	public static int reconcileBindings(
		@Nullable BuildLayerManager manager,
		@Nullable Timeline timeline,
		boolean projectReady
	) {
		java.util.List<BindingIssue> ignored = new java.util.ArrayList<>();
		return reconcileBindings(manager, timeline, projectReady, ignored);
	}

	public static int reconcileBindings(
		@Nullable BuildLayerManager manager,
		@Nullable Timeline timeline,
		boolean projectReady,
		java.util.@Nullable List<BindingIssue> issuesOut
	) {
		if (manager == null || !projectReady || timeline == null) return 0;
		int adjusted = 0;
		// BB-208: validate candidates first; only then resolve duplicates among *valid* owners.
		java.util.List<BuildLayer> validCandidates = new java.util.ArrayList<>();
		java.util.Map<String, Clip> clipById = new java.util.LinkedHashMap<>();

		for (BuildLayer layer : manager.getAll()) {
			if (layer == null) continue;
			String clipId = layer.getBoundClipId();
			if (layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				if (clipId != null && !clipId.isBlank()) {
					layer.setBoundClipId(null);
					adjusted++;
					recordIssue(issuesOut, BindingIssueKind.STATE_MISMATCH, layer.getId(), clipId,
						"Non-bound layer retained boundClipId");
				}
				continue;
			}

			if (clipId == null || clipId.isBlank()) {
				manager.unbindFromClip(layer);
				adjusted++;
				recordIssue(issuesOut, BindingIssueKind.MISSING_CLIP, layer.getId(), clipId,
					"BOUND_TO_TRACK without clip id");
				continue;
			}

			Track track = findTrackContainingClip(timeline, clipId);
			if (track == null) {
				manager.unbindFromClip(layer);
				adjusted++;
				recordIssue(issuesOut, BindingIssueKind.MISSING_CLIP, layer.getId(), clipId,
					"boundClipId does not exist");
				continue;
			}
			if (!BuildLayerTrackSupport.isBuildLayerTrack(track)) {
				manager.unbindFromClip(layer);
				adjusted++;
				recordIssue(issuesOut, BindingIssueKind.INCOMPATIBLE_TRACK, layer.getId(), clipId,
					"Clip is not on a BuildLayer track");
				continue;
			}

			Clip clip = track.getClip(clipId);
			clipById.putIfAbsent(clipId, clip);
			TimelineEvent bindingEvent = findBindingEvent(clip, layer);
			if (bindingEvent == null) {
				diagnoseWrongLayerIdClaim(clip, layer, clipId, issuesOut);
				manager.unbindFromClip(layer);
				adjusted++;
				recordIssue(issuesOut, BindingIssueKind.MISSING_BINDING_EVENT, layer.getId(), clipId,
					"No matching layerBound BUILD event");
				continue;
			}

			String stageObjectId = layer.getStageObjectId();
			if (stageObjectId != null && !stageObjectId.isBlank()
				&& manager.getStageObjectSystem() != null
				&& manager.getStageObjectSystem().get(stageObjectId) == null) {
				recordIssue(issuesOut, BindingIssueKind.STALE_STAGE_OBJECT, layer.getId(), clipId,
					"StageObject " + stageObjectId + " missing (layer kept bound)");
			}
			validCandidates.add(layer);
		}

		java.util.Map<String, String> clipOwners = new java.util.LinkedHashMap<>();
		for (BuildLayer layer : validCandidates) {
			String clipId = layer.getBoundClipId();
			if (clipId == null || clipId.isBlank()) {
				continue;
			}
			String priorOwner = clipOwners.putIfAbsent(clipId, layer.getId());
			if (priorOwner != null) {
				manager.unbindFromClip(layer);
				adjusted++;
				recordIssue(issuesOut, BindingIssueKind.DUPLICATE_BINDING, layer.getId(), clipId,
					"Clip already bound to layer " + priorOwner);
			}
		}

		for (java.util.Map.Entry<String, Clip> entry : clipById.entrySet()) {
			diagnoseOrphanWrongLayerIds(entry.getValue(), entry.getKey(), clipOwners, issuesOut);
		}
		return adjusted;
	}

	/**
	 * Detect layerBound events whose {@code layerId} does not match the reconciler layer
	 * (BB-208 WRONG_LAYER_ID — findBindingEvent already requires an id match).
	 */
	private static void diagnoseWrongLayerIdClaim(
		@Nullable Clip clip,
		BuildLayer layer,
		String clipId,
		java.util.@Nullable List<BindingIssue> issuesOut
	) {
		if (clip == null || issuesOut == null) return;
		for (TimelineEvent event : clip.getEvents()) {
			if (event == null || event.getType() != EventType.ANIMATION) continue;
			Object bound = event.getParameter("layerBound");
			if (bound == null || !"true".equalsIgnoreCase(String.valueOf(bound).trim())) {
				continue;
			}
			Object eventLayerId = event.getParameter("layerId");
			if (eventLayerId == null) continue;
			String claimed = String.valueOf(eventLayerId);
			if (!layer.getId().equals(claimed)) {
				recordIssue(issuesOut, BindingIssueKind.WRONG_LAYER_ID, claimed, clipId,
					"layerBound event claims layer " + claimed + " while manager owner is " + layer.getId());
			}
		}
	}

	private static void diagnoseOrphanWrongLayerIds(
		@Nullable Clip clip,
		String clipId,
		java.util.Map<String, String> clipOwners,
		java.util.@Nullable List<BindingIssue> issuesOut
	) {
		if (clip == null || issuesOut == null) return;
		String owner = clipOwners.get(clipId);
		for (TimelineEvent event : clip.getEvents()) {
			if (event == null || event.getType() != EventType.ANIMATION) continue;
			Object bound = event.getParameter("layerBound");
			if (bound == null || !"true".equalsIgnoreCase(String.valueOf(bound).trim())) {
				continue;
			}
			Object eventLayerId = event.getParameter("layerId");
			if (eventLayerId == null) continue;
			String claimed = String.valueOf(eventLayerId);
			if (owner != null && owner.equals(claimed)) {
				continue;
			}
			recordIssue(issuesOut, BindingIssueKind.WRONG_LAYER_ID, claimed, clipId,
				"layerBound event layerId does not match clip owner " + owner);
		}
	}

	public static @Nullable TimelineEvent findBindingEvent(@Nullable Clip clip, @Nullable BuildLayer layer) {
		if (clip == null || layer == null) return null;
		for (TimelineEvent event : clip.getEvents()) {
			if (isLayerBindingEvent(event, layer)) {
				return event;
			}
		}
		return null;
	}

	private static void recordIssue(
		java.util.@Nullable List<BindingIssue> issuesOut,
		BindingIssueKind kind,
		String layerId,
		@Nullable String clipId,
		String detail
	) {
		if (issuesOut == null) return;
		issuesOut.add(new BindingIssue(kind, layerId, clipId, detail));
	}

	private static @Nullable Track findTrackContainingClip(Timeline timeline, String clipId) {
		for (Track track : timeline.getTracks()) {
			if (track == null) continue;
			if (track.getClip(clipId) != null) return track;
		}
		return null;
	}
}
