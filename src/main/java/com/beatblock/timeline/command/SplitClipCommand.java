package com.beatblock.timeline.command;

import com.beatblock.BeatBlock;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerBindingSupport;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.editing.AnimationClipSplitSupport;
import com.beatblock.timeline.editing.CameraPathSplitSupport;
import com.beatblock.timeline.editor.SelectionState;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Splits a clip at {@code splitTimeSeconds} into left {@code [start, split)} and right
 * {@code [split, end)}. An event at exactly {@code split} belongs to the <b>right</b> clip
 * ({@code time >= split}).
 * <p>
 * If a BuildLayer binding event moves to the right, the layer is rebound to the right clip.
 * Camera path visibility and clip-audio metadata (including source-start offset) are copied
 * to the right clip; the right clip's audio source start advances by {@code split - left.start}.
 * <p>
 * Camera PATH clips sample a boundary pose so both sides stay continuous (BB-191). Procedural
 * camera segments refuse split. Redo reuses the same right-clip / boundary event ids.
 */
public final class SplitClipCommand implements AppliedCommand {

	public static final double MIN_SIDE_DURATION_SECONDS = 0.05;

	private final Timeline timeline;
	private final @Nullable BuildLayerManager layerManager;
	private final String trackId;
	private final String clipId;
	private final double splitTimeSeconds;
	private final @Nullable SelectionState selectionState;

	private boolean applied;
	private boolean snapshotCaptured;
	private double originalEndSeconds;
	private @Nullable String rightClipId;
	private boolean rebindLayerToRight;
	private @Nullable String reboundLayerId;
	private boolean cameraPathSplit;
	private @Nullable String leftBoundaryEventId;
	private @Nullable String rightBoundaryEventId;
	private @Nullable String rightSegmentEventId;
	private Map<String, Object> boundaryPose = Map.of();
	private Map<String, Object> segmentParams = Map.of();

	public SplitClipCommand(
		@NonNull Timeline timeline,
		@NonNull String trackId,
		@NonNull String clipId,
		double splitTimeSeconds,
		@Nullable SelectionState selectionState
	) {
		this(timeline, currentLayerManager(), trackId, clipId, splitTimeSeconds, selectionState);
	}

	public SplitClipCommand(
		@NonNull Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		@NonNull String trackId,
		@NonNull String clipId,
		double splitTimeSeconds,
		@Nullable SelectionState selectionState
	) {
		this.timeline = timeline;
		this.layerManager = layerManager;
		this.trackId = trackId;
		this.clipId = clipId;
		this.splitTimeSeconds = splitTimeSeconds;
		this.selectionState = selectionState;
	}

	public static boolean canSplit(@Nullable Clip clip, double splitTimeSeconds) {
		if (clip == null) return false;
		return splitTimeSeconds >= clip.getStartTimeSeconds() + MIN_SIDE_DURATION_SECONDS
			&& splitTimeSeconds <= clip.getEndTimeSeconds() - MIN_SIDE_DURATION_SECONDS;
	}

	public static boolean canSplit(@Nullable Clip clip, double splitTimeSeconds, @Nullable String trackId) {
		if (!canSplit(clip, splitTimeSeconds)) return false;
		if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
			return CameraPathSplitSupport.supportsSplit(clip, splitTimeSeconds);
		}
		// EE.3.1 / NLE-4: animation clips gate on event ownership, not track id alone
		// (dynamic animation tracks reuse the same single-owned clip shape).
		if (AnimationClipSplitSupport.appliesTo(clip)) {
			return AnimationClipSplitSupport.supportsSplit(clip, splitTimeSeconds);
		}
		return true;
	}

	/**
	 * Human-readable refuse reason for EE-307 feedback. Null when the timed split is allowed.
	 */
	public static @Nullable String refuseReason(
		@Nullable Clip clip,
		double splitTimeSeconds,
		@Nullable String trackId
	) {
		if (clip == null) {
			return "missing clip";
		}
		if (!canSplit(clip, splitTimeSeconds)) {
			return "split time leaves a side shorter than the minimum";
		}
		if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
			return CameraPathSplitSupport.refuseReason(clip, splitTimeSeconds);
		}
		if (AnimationClipSplitSupport.appliesTo(clip)) {
			return AnimationClipSplitSupport.refuseReason(clip, splitTimeSeconds);
		}
		return null;
	}

	@Override
	public void execute() {
		if (applied || timeline == null) return;
		Track track = timeline.getTrack(trackId);
		if (track == null) return;
		Clip left = track.getClip(clipId);
		if (left == null || !canSplit(left, splitTimeSeconds, trackId)) return;

		if (!snapshotCaptured) {
			originalEndSeconds = left.getEndTimeSeconds();
			rightClipId = nextId();
			BuildLayer boundLayer = layerManager != null ? layerManager.getByClipId(clipId) : null;
			if (boundLayer != null) {
				for (TimelineEvent event : left.getEvents()) {
					if (event.getTimeSeconds() >= splitTimeSeconds
						&& BuildLayerBindingSupport.isLayerBindingEvent(event, boundLayer)) {
						rebindLayerToRight = true;
						reboundLayerId = boundLayer.getId();
						break;
					}
				}
			}
			if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
				cameraPathSplit = true;
				boundaryPose = Map.copyOf(CameraPathSplitSupport.sampleBoundaryPose(left, splitTimeSeconds));
				TimelineEvent head = CameraTrackFactory.findSegmentHeadEvent(left);
				if (head != null) {
					segmentParams = Map.copyOf(head.getParameters());
				} else {
					segmentParams = Map.of("kind", "PATH");
				}
				leftBoundaryEventId = nextId();
				rightBoundaryEventId = nextId();
				rightSegmentEventId = nextId();
			}
			snapshotCaptured = true;
		}

		String rightId = rightClipId;
		if (rightId == null || rightId.isBlank()) return;

		double leftStart = left.getStartTimeSeconds();
		List<TimelineEvent> toMove = new ArrayList<>();
		for (TimelineEvent event : left.getEvents()) {
			if (event.getTimeSeconds() >= splitTimeSeconds) {
				toMove.add(copyEvent(event));
			}
		}

		Clip right = track.getClip(rightId);
		if (right == null) {
			right = new Clip(rightId, splitTimeSeconds, originalEndSeconds);
			track.addClip(right);
		} else {
			right.setStartTimeSeconds(splitTimeSeconds);
			right.setEndTimeSeconds(originalEndSeconds);
		}

		for (TimelineEvent event : toMove) {
			left.removeEvent(event.getId());
			if (right.getEvent(event.getId()) == null) {
				right.addEvent(copyEvent(event));
			}
		}
		left.setEndTimeSeconds(splitTimeSeconds);
		if (cameraPathSplit) {
			ensureCameraPathContinuity(left, right);
		}
		copyCameraPathVisibilityToRight();
		if (Timeline.TRACK_ID_AUDIO.equals(trackId)) {
			com.beatblock.timeline.rendering.TimelineAudioBindingSupport.copyClipAudioMetadata(
				timeline, clipId, rightId);
			double leftSourceStart = com.beatblock.timeline.rendering.TimelineAudioBindingSupport
				.getSourceStartSeconds(timeline, clipId);
			com.beatblock.timeline.rendering.TimelineAudioBindingSupport.setSourceStartSeconds(
				timeline,
				rightId,
				leftSourceStart + (splitTimeSeconds - leftStart)
			);
		}
		if (rebindLayerToRight && reboundLayerId != null && layerManager != null) {
			BuildLayer layer = layerManager.get(reboundLayerId);
			BuildLayerManager.BindOutcome outcome = layer != null
				? layerManager.transferBoundClip(layer, rightId, timeline)
				: BuildLayerManager.BindOutcome.REJECTED_NULL;
			if (outcome != BuildLayerManager.BindOutcome.OK) {
				// BB-206: binding transfer refused — roll back the split instead of reporting success.
				rollbackPartialSplit(track, left, right, toMove, leftStart);
				return;
			}
		}
		timeline.markAnimationEventsDirty(trackId);

		if (selectionState != null) {
			selectionState.clearClips();
			selectionState.selectClip(clipId);
			selectionState.selectClip(rightId);
		}
		applied = true;
	}

	/**
	 * Reverse an in-flight split before {@code applied} is set (BB-206).
	 * Leaves the left clip and layer binding in their pre-split state.
	 */
	private void rollbackPartialSplit(
		Track track,
		Clip left,
		Clip right,
		List<TimelineEvent> moved,
		double leftStart
	) {
		if (cameraPathSplit) {
			if (leftBoundaryEventId != null) {
				left.removeEvent(leftBoundaryEventId);
			}
			if (rightBoundaryEventId != null) {
				right.removeEvent(rightBoundaryEventId);
			}
			if (rightSegmentEventId != null) {
				right.removeEvent(rightSegmentEventId);
			}
		}
		for (TimelineEvent event : moved) {
			if (event == null) continue;
			right.removeEvent(event.getId());
			if (left.getEvent(event.getId()) == null) {
				left.addEvent(copyEvent(event));
			}
		}
		track.removeClip(right.getId());
		clearRightCameraPathVisibility();
		if (rightClipId != null && Timeline.TRACK_ID_AUDIO.equals(trackId)) {
			com.beatblock.timeline.rendering.TimelineAudioBindingSupport.clearClipAudioMetadata(
				timeline, rightClipId);
		}
		left.setStartTimeSeconds(leftStart);
		left.setEndTimeSeconds(originalEndSeconds);
		timeline.markAnimationEventsDirty(trackId);
	}

		@Override
		public void undo() {
			if (!applied || timeline == null) return;
			Track track = timeline.getTrack(trackId);
			if (track == null) return;
			Clip left = track.getClip(clipId);
			Clip right = rightClipId != null ? track.getClip(rightClipId) : null;
			if (left == null) return;

			// Refuse before mutating when the rebound layer is already gone (BB-244).
			BuildLayer reboundLayer = null;
			BuildLayerManager managers = layerManager;
			if (rebindLayerToRight && reboundLayerId != null && managers != null) {
				reboundLayer = managers.get(reboundLayerId);
				if (reboundLayer == null) {
					return;
				}
			}

			double leftEndBeforeUndo = left.getEndTimeSeconds();
			Clip rightSnapshot = right != null ? copyClip(right) : null;
			List<TimelineEvent> restoredToLeft = new ArrayList<>();
			@Nullable TimelineEvent removedLeftBoundary = null;

			if (cameraPathSplit && leftBoundaryEventId != null) {
				TimelineEvent boundary = left.getEvent(leftBoundaryEventId);
				if (boundary != null) {
					removedLeftBoundary = copyEvent(boundary);
					left.removeEvent(leftBoundaryEventId);
				}
			}

			// Restore events onto the left clip before rebinding — transferBoundClip requires
			// the binding event to already exist on the target (BB-206 / BB-207).
			if (right != null) {
				for (TimelineEvent event : new ArrayList<>(right.getEvents())) {
					if (cameraPathSplit && (
						event.getId().equals(rightBoundaryEventId)
							|| event.getId().equals(rightSegmentEventId))) {
						continue;
					}
					if (left.getEvent(event.getId()) == null) {
						TimelineEvent copied = copyEvent(event);
						left.addEvent(copied);
						restoredToLeft.add(copied);
					}
				}
				track.removeClip(rightClipId);
			}
			clearRightCameraPathVisibility();
			if (rightClipId != null && Timeline.TRACK_ID_AUDIO.equals(trackId)) {
				com.beatblock.timeline.rendering.TimelineAudioBindingSupport.clearClipAudioMetadata(
					timeline, rightClipId);
			}
			left.setEndTimeSeconds(originalEndSeconds);

			if (reboundLayer != null && managers != null) {
				BuildLayerManager.BindOutcome transfer =
					managers.transferBoundClip(reboundLayer, clipId, timeline);
				if (transfer != BuildLayerManager.BindOutcome.OK) {
					BeatBlock.LOGGER.warn(
						"SplitClip undo refused layer rebind for {}: {}", reboundLayerId, transfer);
					rollbackFailedUndo(
						track, left, rightSnapshot, restoredToLeft, removedLeftBoundary, leftEndBeforeUndo);
					return;
				}
			}

			timeline.markAnimationEventsDirty(trackId);
			if (selectionState != null && rightClipId != null) {
				selectionState.deselectClip(rightClipId);
				selectionState.selectClip(clipId);
			}
			applied = false;
		}

		/** Restore the post-split document when undo bind transfer fails (BB-244). */
		private void rollbackFailedUndo(
			Track track,
			Clip left,
			@Nullable Clip rightSnapshot,
			List<TimelineEvent> restoredToLeft,
			@Nullable TimelineEvent removedLeftBoundary,
			double leftEndBeforeUndo
		) {
			for (TimelineEvent event : restoredToLeft) {
				if (event != null) {
					left.removeEvent(event.getId());
				}
			}
			left.setEndTimeSeconds(leftEndBeforeUndo);
			if (removedLeftBoundary != null && left.getEvent(removedLeftBoundary.getId()) == null) {
				left.addEvent(copyEvent(removedLeftBoundary));
			}
			if (rightSnapshot != null && rightClipId != null && track.getClip(rightClipId) == null) {
				track.addClip(copyClip(rightSnapshot));
				copyCameraPathVisibilityToRight();
				if (Timeline.TRACK_ID_AUDIO.equals(trackId)) {
					com.beatblock.timeline.rendering.TimelineAudioBindingSupport.copyClipAudioMetadata(
						timeline, clipId, rightClipId);
				}
			}
			timeline.markAnimationEventsDirty(trackId);
		}

		private static Clip copyClip(Clip source) {
			Clip copy = new Clip(source.getId(), source.getStartTimeSeconds(), source.getEndTimeSeconds());
			for (TimelineEvent event : source.getEvents()) {
				if (event != null) {
					copy.addEvent(copyEvent(event));
				}
			}
			return copy;
		}

	@Override
	public boolean wasApplied() {
		return applied;
	}

	public @Nullable String rightClipId() {
		return rightClipId;
	}

	private void ensureCameraPathContinuity(Clip left, Clip right) {
		double leftBoundaryTime = Math.nextDown(splitTimeSeconds);
		if (leftBoundaryTime < left.getStartTimeSeconds()) {
			leftBoundaryTime = left.getStartTimeSeconds();
		}
		if (leftBoundaryEventId != null && left.getEvent(leftBoundaryEventId) == null) {
			left.addEvent(new TimelineEvent(
				leftBoundaryEventId,
				leftBoundaryTime,
				EventType.CAMERA_KEYFRAME,
				new HashMap<>(boundaryPose)
			));
		}
		if (rightSegmentEventId != null && CameraTrackFactory.findSegmentHeadEvent(right) == null) {
			right.addEvent(new TimelineEvent(
				rightSegmentEventId,
				splitTimeSeconds,
				EventType.CAMERA_SEGMENT,
				new HashMap<>(segmentParams)
			));
		}
		if (rightBoundaryEventId != null && right.getEvent(rightBoundaryEventId) == null) {
			boolean hasExact = false;
			for (TimelineEvent event : right.getEvents()) {
				if (event.getType() == EventType.CAMERA_KEYFRAME
					&& Math.abs(event.getTimeSeconds() - splitTimeSeconds) < 1e-9) {
					hasExact = true;
					break;
				}
			}
			if (!hasExact) {
				right.addEvent(new TimelineEvent(
					rightBoundaryEventId,
					splitTimeSeconds,
					EventType.CAMERA_KEYFRAME,
					new HashMap<>(boundaryPose)
				));
			}
		}
	}

	private void copyCameraPathVisibilityToRight() {
		if (rightClipId == null) return;
		Object leftValue = timeline.getMetadata(CameraPathMetadata.metadataKey(clipId));
		if (leftValue == null) {
			timeline.setMetadata(CameraPathMetadata.metadataKey(rightClipId), null);
			return;
		}
		timeline.setMetadata(CameraPathMetadata.metadataKey(rightClipId), leftValue);
	}

	private void clearRightCameraPathVisibility() {
		if (rightClipId == null) return;
		timeline.setMetadata(CameraPathMetadata.metadataKey(rightClipId), null);
	}

	private static TimelineEvent copyEvent(TimelineEvent source) {
		Map<String, Object> params = new HashMap<>(source.getParameters());
		return new TimelineEvent(source.getId(), source.getTimeSeconds(), source.getType(), params);
	}

	private static String nextId() {
		return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private static @Nullable BuildLayerManager currentLayerManager() {
		var ctx = BeatBlock.getContextOrNull();
		return ctx != null ? ctx.buildLayerManager() : null;
	}
}
