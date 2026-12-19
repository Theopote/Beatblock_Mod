package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.ApplyClipDragCommand;
import com.beatblock.timeline.command.Command;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.command.MoveEventCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.interaction.TimelineEventRef;
import com.beatblock.timeline.interaction.TimelineEventRefs;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keyboard nudge for timeline selection. Height/UI zoom is out of scope.
 * <p>
 * Prefer selected clips; otherwise selected events. Caller nudges the playhead when this
 * returns {@code false}. Camera/audio exclusive intervals block like drag.
 */
public final class TimelineSelectionNudge {

	public static final double FINE_STEP_SECONDS = 0.05;
	public static final double COARSE_STEP_SECONDS = 1.0;

	private TimelineSelectionNudge() {}

	public static double stepSeconds(boolean coarse, @Nullable TimelineViewState viewState) {
		if (coarse) {
			return COARSE_STEP_SECONDS;
		}
		if (viewState != null && viewState.getZoom() > 0f) {
			return Math.max(1.0 / viewState.getZoom(), 0.01);
		}
		return FINE_STEP_SECONDS;
	}

	/**
	 * @return {@code true} when a document command was committed for the selection
	 */
	public static boolean nudgeSelection(
		@Nullable Timeline timeline,
		@Nullable SelectionState selection,
		@Nullable TimelineTrackListState trackListState,
		@Nullable CommandManager commands,
		double deltaSeconds
	) {
		if (timeline == null || selection == null || commands == null) {
			return false;
		}
		if (!Double.isFinite(deltaSeconds) || deltaSeconds == 0.0) {
			return false;
		}
		if (!selection.getSelectedClips().isEmpty()) {
			return nudgeClips(timeline, selection, trackListState, commands, deltaSeconds);
		}
		if (!selection.getSelectedEvents().isEmpty()) {
			return nudgeEvents(timeline, selection, trackListState, commands, deltaSeconds);
		}
		return false;
	}

	private static boolean nudgeClips(
		Timeline timeline,
		SelectionState selection,
		@Nullable TimelineTrackListState trackListState,
		CommandManager commands,
		double deltaSeconds
	) {
		List<ClipTarget> targets = new ArrayList<>();
		for (String clipId : selection.getSelectedClips()) {
			if (clipId == null || clipId.isBlank()) {
				continue;
			}
			for (Track track : timeline.getTracks()) {
				Clip clip = track.getClip(clipId);
				if (clip == null) {
					continue;
				}
				if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, track.getId())) {
					continue;
				}
				targets.add(new ClipTarget(track, clip));
				break;
			}
		}
		if (targets.isEmpty()) {
			return false;
		}

		Set<String> movingIds = new HashSet<>();
		for (ClipTarget target : targets) {
			movingIds.add(target.clip().getId());
		}
		double appliedDelta = resolveGroupDelta(targets, movingIds, deltaSeconds);
		if (appliedDelta == 0.0) {
			return false;
		}

		Map<String, ClipDragStateSnapshot.ClipBounds> beforeClips = new LinkedHashMap<>();
		Map<String, Double> beforeEvents = new HashMap<>();
		Map<String, Double> beforeSource = new HashMap<>();
		Map<String, List<FeatureEvent>> beforeFeatures = captureAllFeatures(timeline);

		for (ClipTarget target : targets) {
			Clip clip = target.clip();
			String trackId = target.track().getId();
			beforeClips.put(
				ClipDragStateSnapshot.clipKey(trackId, clip.getId()),
				new ClipDragStateSnapshot.ClipBounds(
					trackId, clip.getId(), clip.getStartTimeSeconds(), clip.getEndTimeSeconds()));
			if (Timeline.TRACK_ID_AUDIO.equals(trackId)) {
				beforeSource.put(
					clip.getId(),
					TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()));
			}
			if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
				for (TimelineEvent event : clip.getEvents()) {
					if (event != null) {
						beforeEvents.put(event.getId(), event.getTimeSeconds());
					}
				}
			}
		}

		ClipDragStateSnapshot before = new ClipDragStateSnapshot(
			beforeClips, beforeEvents, beforeFeatures, timeline.getDurationSeconds(), beforeSource);

		for (ClipTarget target : targets) {
			Clip clip = target.clip();
			double duration = clip.getEndTimeSeconds() - clip.getStartTimeSeconds();
			double newStart = Math.max(0.0, clip.getStartTimeSeconds() + appliedDelta);
			clip.setStartTimeSeconds(newStart);
			clip.setEndTimeSeconds(newStart + duration);
			if (Timeline.TRACK_ID_CAMERA.equals(target.track().getId())) {
				for (TimelineEvent event : clip.getEvents()) {
					if (event != null) {
						event.setTimeSeconds(Math.max(0.0, event.getTimeSeconds() + appliedDelta));
					}
				}
			}
		}
		shiftOwnedAudioFeatures(timeline, targets, appliedDelta);
		timeline.setDurationSeconds(Math.max(
			timeline.getDurationSeconds(),
			targets.stream().mapToDouble(t -> t.clip().getEndTimeSeconds()).max().orElse(0.0)));

		ClipDragStateSnapshot after = before.captureCurrent(timeline);
		return commands.execute(new ApplyClipDragCommand(timeline, before, after));
	}

	private static double resolveGroupDelta(
		List<ClipTarget> targets,
		Set<String> movingIds,
		double desiredDelta
	) {
		double applied = desiredDelta;
		for (ClipTarget target : targets) {
			Track track = target.track();
			Clip clip = target.clip();
			double duration = clip.getEndTimeSeconds() - clip.getStartTimeSeconds();
			if (!(duration > 0.0)) {
				continue;
			}
			double current = clip.getStartTimeSeconds();
			double desired = Math.max(0.0, current + desiredDelta);
			double legal = resolveExclusiveMoveStart(track, clip.getId(), desired, duration, current, movingIds);
			double clipDelta = legal - current;
			if (desiredDelta > 0.0) {
				applied = Math.min(applied, clipDelta);
			} else {
				applied = Math.max(applied, clipDelta);
			}
		}
		if (applied == 0.0) {
			return 0.0;
		}
		// Per exclusive track: reject if moving members would overlap each other after delta.
		Map<String, List<double[]>> proposedByTrack = new HashMap<>();
		for (ClipTarget target : targets) {
			if (!CameraClipEditPolicy.isCameraTrack(target.track())
				&& !AudioClipEditConstraints.isAudioTrack(target.track())) {
				continue;
			}
			double start = Math.max(0.0, target.clip().getStartTimeSeconds() + applied);
			double end = start + (target.clip().getEndTimeSeconds() - target.clip().getStartTimeSeconds());
			proposedByTrack
				.computeIfAbsent(target.track().getId(), ignored -> new ArrayList<>())
				.add(new double[] {start, end});
		}
		for (List<double[]> proposed : proposedByTrack.values()) {
			if (CameraClipEditPolicy.plannedIntervalsConflict(proposed)) {
				return 0.0;
			}
		}
		return applied;
	}

	/** Like camera/audio blocked move, but ignores other clips that are moving in the same nudge. */
	private static double resolveExclusiveMoveStart(
		Track track,
		String clipId,
		double desiredStart,
		double durationSeconds,
		double currentStart,
		Set<String> movingIds
	) {
		boolean exclusive = CameraClipEditPolicy.isCameraTrack(track)
			|| AudioClipEditConstraints.isAudioTrack(track);
		if (!exclusive || !(durationSeconds > 0.0) || !Double.isFinite(desiredStart)) {
			return Math.max(0.0, desiredStart);
		}
		double current = Math.max(0.0, currentStart);
		if (wouldOverlapExcluding(track, clipId, current, current + durationSeconds, movingIds)) {
			return current;
		}
		double low = 0.0;
		double high = Double.POSITIVE_INFINITY;
		for (Clip other : track.getClips()) {
			if (other == null) {
				continue;
			}
			if (clipId.equals(other.getId()) || movingIds.contains(other.getId())) {
				continue;
			}
			double os = other.getStartTimeSeconds();
			double oe = other.getEndTimeSeconds();
			if (!(oe > os)) {
				continue;
			}
			if (current + durationSeconds <= os) {
				high = Math.min(high, os - durationSeconds);
			} else if (current >= oe) {
				low = Math.max(low, oe);
			}
		}
		if (high < low) {
			return current;
		}
		double start = Math.max(0.0, desiredStart);
		if (start < low) {
			start = low;
		}
		if (start > high) {
			start = high;
		}
		return Math.max(0.0, start);
	}

	private static boolean wouldOverlapExcluding(
		Track track,
		String excludeClipId,
		double start,
		double end,
		Set<String> alsoExclude
	) {
		for (Clip other : track.getClips()) {
			if (other == null) {
				continue;
			}
			if (excludeClipId.equals(other.getId()) || alsoExclude.contains(other.getId())) {
				continue;
			}
			if (CameraClipEditPolicy.intervalsOverlapHalfOpen(
				start, end, other.getStartTimeSeconds(), other.getEndTimeSeconds())) {
				return true;
			}
		}
		return false;
	}

	private static boolean nudgeEvents(
		Timeline timeline,
		SelectionState selection,
		@Nullable TimelineTrackListState trackListState,
		CommandManager commands,
		double deltaSeconds
	) {
		List<Command> parts = new ArrayList<>();
		for (String eventId : selection.getSelectedEvents()) {
			TimelineEventRef ref = TimelineEventRefs.find(timeline, eventId);
			if (ref == null) {
				continue;
			}
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, ref.track().getId())) {
				continue;
			}
			TimelineEvent event = ref.event();
			TimelineEventMovePolicy.MoveBounds bounds = TimelineEventMovePolicy.boundsFor(ref.clip(), event);
			if (bounds.isFixed()) {
				continue;
			}
			double oldTime = event.getTimeSeconds();
			double newTime = bounds.clamp(oldTime + deltaSeconds);
			if (Math.abs(newTime - oldTime) < 1e-12) {
				continue;
			}
			parts.add(new MoveEventCommand(
				timeline, ref.track().getId(), ref.clip().getId(), event.getId(), oldTime, newTime));
		}
		if (parts.isEmpty()) {
			return false;
		}
		Command command = parts.size() == 1 ? parts.get(0) : new CompositeCommand(parts, "Nudge events");
		return commands.execute(command);
	}

	private static Map<String, List<FeatureEvent>> captureAllFeatures(Timeline timeline) {
		Map<String, List<FeatureEvent>> features = new HashMap<>();
		for (Map.Entry<String, FeatureTrack> entry : timeline.getFeatureTracks().entrySet()) {
			List<FeatureEvent> events = new ArrayList<>();
			for (FeatureEvent event : entry.getValue().getEvents()) {
				events.add(new FeatureEvent(event.getTimeSeconds(), event.getEnergy()));
			}
			features.put(entry.getKey(), List.copyOf(events));
		}
		return features;
	}

	private static void shiftOwnedAudioFeatures(
		Timeline timeline,
		List<ClipTarget> targets,
		double deltaSeconds
	) {
		List<ClipTarget> audioTargets = targets.stream()
			.filter(t -> Timeline.TRACK_ID_AUDIO.equals(t.track().getId()))
			.toList();
		if (audioTargets.isEmpty() || timeline.getFeatureTracks().isEmpty()) {
			return;
		}
		for (Map.Entry<String, FeatureTrack> entry : timeline.getFeatureTracks().entrySet()) {
			FeatureTrack featureTrack = entry.getValue();
			List<FeatureEvent> original = new ArrayList<>(featureTrack.getEvents());
			featureTrack.clear();
			for (FeatureEvent event : original) {
				double time = event.getTimeSeconds();
				double shifted = time;
				for (ClipTarget target : audioTargets) {
					Clip clip = target.clip();
					double start = clip.getStartTimeSeconds() - deltaSeconds;
					double end = clip.getEndTimeSeconds() - deltaSeconds;
					if (time >= start && time < end) {
						shifted = Math.max(0.0, time + deltaSeconds);
						break;
					}
				}
				featureTrack.addEvent(new FeatureEvent(shifted, event.getEnergy()));
			}
		}
	}

	private record ClipTarget(Track track, Clip clip) {}
}
