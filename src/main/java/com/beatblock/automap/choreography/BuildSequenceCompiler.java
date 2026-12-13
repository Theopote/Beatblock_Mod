package com.beatblock.automap.choreography;

import com.beatblock.BeatBlock;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineClipOrigin;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.generation.GenerationSession;
import com.beatblock.timeline.generation.ContentReplacePolicy;
import com.beatblock.timeline.generation.TimelineGenerationMetadataSupport;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;

import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 将 {@link BuildSequencePlan} 编译为 BUILD_LAYER 轨道 Clip + BUILD 事件，并绑定图层。
 * <p>
 * 语义对齐 {@link com.beatblock.timeline.command.layer.BindLayerToTrackCommand}，
 * 但不经 CommandManager（与其他 Choreography 编译路径一致）。
 * <p>
 * Bound clips that are manual / user-edited / locked are never silently deleted.
 */
public final class BuildSequenceCompiler {

	private enum PrepareResult {
		NOT_BOUND,
		REPLACED,
		PROTECTED
	}

	private BuildSequenceCompiler() {}

	public static int compile(Timeline timeline, ChoreographyPlan plan) {
		return compile(timeline, plan, resolveLayerManager(), null);
	}

	public static int compile(
		Timeline timeline,
		ChoreographyPlan plan,
		@Nullable BuildLayerManager layerManager
	) {
		return compile(timeline, plan, layerManager, null);
	}

	public static int compile(
		Timeline timeline,
		ChoreographyPlan plan,
		@Nullable BuildLayerManager layerManager,
		@Nullable GenerationSession session
	) {
		return compile(timeline, plan, layerManager, session, ContentReplacePolicy.replaceGenerated());
	}

	public static int compile(
		Timeline timeline,
		ChoreographyPlan plan,
		@Nullable BuildLayerManager layerManager,
		@Nullable GenerationSession session,
		@Nullable ContentReplacePolicy replacePolicy
	) {
		if (timeline == null || plan == null || layerManager == null) {
			return 0;
		}
		ContentReplacePolicy policy = replacePolicy != null
			? replacePolicy
			: ContentReplacePolicy.replaceGenerated();
		Set<String> requestedLayers = new HashSet<>();
		for (BuildSequencePlan sequence : plan.buildSequences()) {
			if (sequence != null && sequence.isValid()) {
				requestedLayers.add(sequence.layerId());
			}
		}
		cleanupObsoleteLayerBindings(timeline, layerManager, requestedLayers, policy);
		int count = 0;
		int phraseIndex = 0;
		for (BuildSequencePlan sequence : plan.buildSequences()) {
			if (sequence != null && sequence.isValid()
				&& compileOne(timeline, layerManager, sequence, session, phraseIndex++, policy)) {
				count++;
			}
		}
		return count;
	}

		private static void cleanupObsoleteLayerBindings(
			Timeline timeline,
			BuildLayerManager layerManager,
			Set<String> requestedLayers,
			ContentReplacePolicy policy
		) {
			// BB-329: section-scoped compile filters the plan to one section — other sections'
			// layers look "obsolete" but must not be unbound.
			if (policy instanceof ContentReplacePolicy.ReplaceGeneratorSection
				|| policy instanceof ContentReplacePolicy.ReplaceSection) {
				return;
			}
			for (BuildLayer layer : layerManager.getAll()) {
				if (layer != null && layer.getState() == LayerVisibilityState.BOUND_TO_TRACK
					&& !requestedLayers.contains(layer.getId())) {
					prepareLayerForBind(timeline, layerManager, layer, policy);
				}
			}
		}

		private static boolean compileOne(
			Timeline timeline,
			BuildLayerManager layerManager,
			BuildSequencePlan sequence,
			@Nullable GenerationSession session,
			int phraseIndex,
			ContentReplacePolicy policy
		) {
			BuildLayer layer = layerManager.get(sequence.layerId());
			if (layer == null || layerManager.isDeletePending(layer.getId())) {
				return false;
			}

			Track track = resolveTrack(timeline, sequence.trackId());
			if (track == null) {
				return false;
			}
			var trackListState = resolveTrackListState();
			if (ChoreographyCompileApplicator.isTrackLocked(timeline, trackListState, track.getId())) {
				return false;
			}

			// Validate target before tearing down an existing bind (BB-236).
			if (layer.getState() == LayerVisibilityState.BOUND_TO_TRACK
				&& !layer.canBindToTrack()) {
				// Still bound — prepare may free it; protected clips stay.
			} else if (layer.getState() != LayerVisibilityState.BOUND_TO_TRACK
				&& !layer.canBindToTrack()) {
				return false;
			}

			RemovedBindSnapshot previousBind = captureBoundClip(timeline, layer);
			PrepareResult prepare = prepareLayerForBind(timeline, layerManager, layer, policy);
			if (prepare == PrepareResult.PROTECTED) {
				return false;
			}
			if (!layer.canBindToTrack()) {
				return false;
			}

			double start = sequence.startSeconds();
			double duration = sequence.durationSeconds();
			double end = start + duration;

			String clipId = "clip_build_" + UUID.randomUUID().toString().substring(0, 8);
			String eventId = "evt_build_" + UUID.randomUUID().toString().substring(0, 8);

			Clip clip = new Clip(clipId, start, end);
			track.addClip(clip);

			String targetObjectId = !sequence.targetObjectId().isBlank()
				? sequence.targetObjectId()
				: layer.getStageObjectId();

			Map<String, Object> params = new AnimationEventParams(
				TimelineAnimationActionMode.BUILD,
				"",
				targetObjectId,
				1f,
				duration,
				TimelineEventOrigin.GENERATED,
				Map.of(
					"layerId", layer.getId(),
					"buildMode", sequence.mode().name(),
					"buildDissolve", String.valueOf(sequence.dissolve()),
					"layerBound", "true",
					"pacingMode", sequence.pacing().name()
				)
			).toParameterMap();
			if (session != null) {
				params = TimelineGenerationMetadataSupport.apply(
					params,
					session.forPhrase(sequence.sectionIndex(), phraseIndex)
				);
			}

			TimelineEvent event = new TimelineEvent(eventId, start, EventType.ANIMATION, params);
			clip.addEvent(event);

			BuildLayerManager.BindOutcome bind = layerManager.bindToClip(layer, clipId, timeline);
			if (bind != BuildLayerManager.BindOutcome.OK) {
				track.removeClip(clipId);
				timeline.markAnimationEventsDirty(track.getId());
				restoreRemovedBind(timeline, layerManager, layer, previousBind);
				return false;
			}
			timeline.markAnimationEventsDirty(track.getId());
			timeline.setDurationSeconds(Math.max(timeline.getDurationSeconds(), end));
			return true;
		}

	private static com.beatblock.timeline.rendering.@Nullable TimelineTrackListState resolveTrackListState() {
		var ctx = BeatBlock.getContextOrNull();
		var editor = ctx != null ? ctx.timelineEditor() : null;
		return editor != null ? editor.getTrackListState() : null;
	}

		/**
		 * If the layer is already bound: replace only replaceable (GENERATED) clips;
		 * leave manual / user-edited / locked choreography alone.
		 * Source-track lock also protects migration / obsolete cleanup (BB-243).
		 */
		private static PrepareResult prepareLayerForBind(
			Timeline timeline,
			BuildLayerManager layerManager,
			BuildLayer layer,
			ContentReplacePolicy policy
		) {
			if (layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				return PrepareResult.NOT_BOUND;
			}
			String boundClipId = layer.getBoundClipId();
			if (boundClipId == null || boundClipId.isBlank()) {
				layerManager.unbindFromClip(layer);
				return PrepareResult.REPLACED;
			}
			var trackListState = resolveTrackListState();
			for (Track track : BuildLayerTrackSupport.listTracks(timeline)) {
				Clip clip = track.getClip(boundClipId);
				if (clip == null) {
					continue;
				}
				if (ChoreographyCompileApplicator.isTrackLocked(timeline, trackListState, track.getId())) {
					return PrepareResult.PROTECTED;
				}
				if (TimelineClipOrigin.isProtectedFromGeneration(clip, track)) {
					if (TimelineClipOrigin.removeMatchingEvents(clip, track.getId(), policy)) {
						timeline.markAnimationEventsDirty(track.getId());
					}
					return PrepareResult.PROTECTED;
				}
				if (TimelineClipOrigin.shouldRemove(clip, track.getId(), policy)) {
					layerManager.unbindFromClip(layer);
					track.removeClip(boundClipId);
					timeline.markAnimationEventsDirty(track.getId());
					return PrepareResult.REPLACED;
				}
				return PrepareResult.PROTECTED;
			}
			// Bound id not found on any build track — clear stale bind so compile can continue.
			layerManager.unbindFromClip(layer);
			return PrepareResult.REPLACED;
		}

		private record RemovedBindSnapshot(String trackId, Clip clip) {}

		private static @Nullable RemovedBindSnapshot captureBoundClip(
			Timeline timeline,
			BuildLayer layer
		) {
			if (layer.getState() != LayerVisibilityState.BOUND_TO_TRACK) {
				return null;
			}
			String boundClipId = layer.getBoundClipId();
			if (boundClipId == null || boundClipId.isBlank()) {
				return null;
			}
			for (Track track : BuildLayerTrackSupport.listTracks(timeline)) {
				Clip clip = track.getClip(boundClipId);
				if (clip == null) {
					continue;
				}
				return new RemovedBindSnapshot(track.getId(), copyClip(clip));
			}
			return null;
		}

		private static void restoreRemovedBind(
			Timeline timeline,
			BuildLayerManager layerManager,
			BuildLayer layer,
			@Nullable RemovedBindSnapshot previous
		) {
			if (previous == null) {
				return;
			}
			Track track = timeline.getTrack(previous.trackId());
			if (track == null || track.getClip(previous.clip().getId()) != null) {
				return;
			}
			track.addClip(copyClip(previous.clip()));
			timeline.markAnimationEventsDirty(track.getId());
			layerManager.restoreBinding(
				layer, previous.clip().getId(), LayerVisibilityState.BOUND_TO_TRACK, timeline);
		}

		private static Clip copyClip(Clip source) {
			Clip copy = new Clip(source.getId(), source.getStartTimeSeconds(), source.getEndTimeSeconds());
			for (TimelineEvent event : source.getEvents()) {
				if (event != null) {
					copy.addEvent(new TimelineEvent(
						event.getId(), event.getTimeSeconds(), event.getType(),
						Map.copyOf(event.getParameters())));
				}
			}
			return copy;
		}

	private static @Nullable Track resolveTrack(Timeline timeline, @Nullable String trackId) {
		BuildLayerTrackSupport.normalizeLoadedTracks(timeline);
		if (trackId != null && !trackId.isBlank()) {
			Track explicit = timeline.getTrack(trackId);
			if (explicit != null && BuildLayerTrackSupport.isBuildLayerTrack(explicit)) {
				return explicit;
			}
			return null;
		}
		return BuildLayerTrackSupport.ensureDefaultTrack(timeline);
	}

	private static @Nullable BuildLayerManager resolveLayerManager() {
		var ctx = BeatBlock.getContextOrNull();
		BlockAnimationEngine engine = ctx != null ? ctx.blockAnimationEngine() : null;
		return engine != null ? engine.getBuildLayerManager() : null;
	}
}
