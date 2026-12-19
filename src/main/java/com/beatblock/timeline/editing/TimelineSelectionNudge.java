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
 * Prefer selected clips; otherwise selected events. Only {@link NudgeResult#NO_SELECTION}
 * should move the playhead. Camera/audio exclusive rules reuse
 * {@link CameraClipEditPolicy} / {@link AudioClipEditConstraints} (neighbor barrier for nudge).
 */
public final class TimelineSelectionNudge {

	public enum NudgeResult {
		NO_SELECTION,
		APPLIED,
		BLOCKED
	}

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

	public static NudgeResult nudgeSelection(
		@Nullable Timeline timeline,
		@Nullable SelectionState selection,
		@Nullable TimelineTrackListState trackListState,
		@Nullable CommandManager commands,
		double deltaSeconds
	) {
		if (timeline == null || selection == null || commands == null) {
			return NudgeResult.NO_SELECTION;
		}
		if (!Double.isFinite(deltaSeconds) || deltaSeconds == 0.0) {
			return NudgeResult.NO_SELECTION;
		}
		boolean hasClipIds = !selection.getSelectedClips().isEmpty();
		boolean hasEventIds = !selection.getSelectedEvents().isEmpty();
		if (!hasClipIds && !hasEventIds) {
			return NudgeResult.NO_SELECTION;
		}
		if (hasClipIds) {
			return nudgeClips(timeline, selection, trackListState, commands, deltaSeconds);
		}
		return nudgeEvents(timeline, selection, trackListState, commands, deltaSeconds);
	}

	private static NudgeResult nudgeClips(
		Timeline timeline,
		SelectionState selection,
		@Nullable TimelineTrackListState trackListState,
		CommandManager commands,
		double deltaSeconds
	) {
		List<ClipTarget> targets = resolveClipTargets(timeline, selection, trackListState);
		if (targets.isEmpty()) {
			// Selection ids exist but none are editable (locked / missing).
			return NudgeResult.BLOCKED;
		}

		Set<String> movingIds = new HashSet<>();
		for (ClipTarget target : targets) {
			movingIds.add(target.clip().getId());
		}
		double appliedDelta = resolveGroupDelta(targets, movingIds, deltaSeconds);
		if (appliedDelta == 0.0) {
			return NudgeResult.BLOCKED;
		}

		Map<String, ClipDragStateSnapshot.ClipBounds> beforeClips = new LinkedHashMap<>();
		Map<String, ClipDragStateSnapshot.ClipBounds> afterClips = new LinkedHashMap<>();
		Map<String, Double> beforeEvents = new HashMap<>();
		Map<String, Double> afterEvents = new HashMap<>();
		Map<String, Double> beforeSource = new HashMap<>();
		Map<String, Double> afterSource = new HashMap<>();
		boolean touchesAudio = false;

		double maxEnd = timeline.getDurationSeconds();
		for (ClipTarget target : targets) {
			Clip clip = target.clip();
			String trackId = target.track().getId();
			double start = clip.getStartTimeSeconds();
			double end = clip.getEndTimeSeconds();
			double duration = end - start;
			double newStart = Math.max(0.0, start + appliedDelta);
			double newEnd = newStart + duration;
			beforeClips.put(
				ClipDragStateSnapshot.clipKey(trackId, clip.getId()),
				new ClipDragStateSnapshot.ClipBounds(trackId, clip.getId(), start, end));
			afterClips.put(
				ClipDragStateSnapshot.clipKey(trackId, clip.getId()),
				new ClipDragStateSnapshot.ClipBounds(trackId, clip.getId(), newStart, newEnd));
			maxEnd = Math.max(maxEnd, newEnd);

			if (Timeline.TRACK_ID_AUDIO.equals(trackId)) {
				touchesAudio = true;
				double source = TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId());
				beforeSource.put(clip.getId(), source);
				afterSource.put(clip.getId(), source);
			}
			if (Timeline.TRACK_ID_CAMERA.equals(trackId)) {
				for (TimelineEvent event : clip.getEvents()) {
					if (event == null) continue;
					beforeEvents.put(event.getId(), event.getTimeSeconds());
					afterEvents.put(event.getId(), Math.max(0.0, event.getTimeSeconds() + appliedDelta));
				}
			}
		}

		Map<String, List<FeatureEvent>> beforeFeatures = Map.of();
		Map<String, List<FeatureEvent>> afterFeatures = Map.of();
		if (touchesAudio) {
			beforeFeatures = captureFeatures(timeline);
			afterFeatures = shiftFeatureCopy(beforeFeatures, targets, appliedDelta);
		}

		ClipDragStateSnapshot before = new ClipDragStateSnapshot(
			beforeClips, beforeEvents, beforeFeatures, timeline.getDurationSeconds(), beforeSource);
		ClipDragStateSnapshot after = new ClipDragStateSnapshot(
			afterClips, afterEvents, afterFeatures, maxEnd, afterSource);
		if (before.equals(after)) {
			return NudgeResult.BLOCKED;
		}
		boolean committed = commands.execute(new ApplyClipDragCommand(timeline, before, after));
		return committed ? NudgeResult.APPLIED : NudgeResult.BLOCKED;
	}

	private static List<ClipTarget> resolveClipTargets(
		Timeline timeline,
		SelectionState selection,
		@Nullable TimelineTrackListState trackListState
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
		return targets;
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
			double legal = desired;
			if (CameraClipEditPolicy.isCameraTrack(track)) {
				legal = CameraClipEditPolicy.resolveBlockedMoveStart(
					track, clip.getId(), desired, duration, current, movingIds);
			} else if (AudioClipEditConstraints.isAudioTrack(track)) {
				legal = AudioClipEditConstraints.resolveNonOverlappingMoveStart(
					track, clip.getId(), desired, duration, current, movingIds);
			}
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

	private static NudgeResult nudgeEvents(
		Timeline timeline,
		SelectionState selection,
		@Nullable TimelineTrackListState trackListState,
		CommandManager commands,
		double deltaSeconds
	) {
		List<EventTarget> targets = new ArrayList<>();
		for (String eventId : selection.getSelectedEvents()) {
			TimelineEventRef ref = TimelineEventRefs.find(timeline, eventId);
			if (ref == null) {
				continue;
			}
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, ref.track().getId())) {
				continue;
			}
			TimelineEventMovePolicy.MoveBounds bounds = TimelineEventMovePolicy.boundsFor(ref.clip(), ref.event());
			if (bounds.isFixed()) {
				continue;
			}
			targets.add(new EventTarget(ref, bounds));
		}
		if (targets.isEmpty()) {
			return selection.getSelectedEvents().isEmpty() ? NudgeResult.NO_SELECTION : NudgeResult.BLOCKED;
		}

		// Uniform group delta: preserve relative spacing.
		double applied = deltaSeconds;
		for (EventTarget target : targets) {
			double oldTime = target.ref().event().getTimeSeconds();
			double clamped = target.bounds().clamp(oldTime + deltaSeconds);
			double clipDelta = clamped - oldTime;
			if (deltaSeconds > 0.0) {
				applied = Math.min(applied, clipDelta);
			} else {
				applied = Math.max(applied, clipDelta);
			}
		}
		if (applied == 0.0) {
			return NudgeResult.BLOCKED;
		}

		List<Command> parts = new ArrayList<>();
		for (EventTarget target : targets) {
			double oldTime = target.ref().event().getTimeSeconds();
			double newTime = oldTime + applied;
			if (Math.abs(newTime - oldTime) < 1e-12) {
				continue;
			}
			parts.add(new MoveEventCommand(
				timeline,
				target.ref().track().getId(),
				target.ref().clip().getId(),
				target.ref().event().getId(),
				oldTime,
				newTime));
		}
		if (parts.isEmpty()) {
			return NudgeResult.BLOCKED;
		}
		Command command = parts.size() == 1 ? parts.get(0) : new CompositeCommand(parts, "Nudge events");
		return commands.execute(command) ? NudgeResult.APPLIED : NudgeResult.BLOCKED;
	}

	private static Map<String, List<FeatureEvent>> captureFeatures(Timeline timeline) {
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

	private static Map<String, List<FeatureEvent>> shiftFeatureCopy(
		Map<String, List<FeatureEvent>> beforeFeatures,
		List<ClipTarget> targets,
		double deltaSeconds
	) {
		List<ClipTarget> audioTargets = targets.stream()
			.filter(t -> Timeline.TRACK_ID_AUDIO.equals(t.track().getId()))
			.toList();
		if (audioTargets.isEmpty()) {
			return beforeFeatures;
		}
		Map<String, List<FeatureEvent>> after = new HashMap<>();
		for (Map.Entry<String, List<FeatureEvent>> entry : beforeFeatures.entrySet()) {
			List<FeatureEvent> shifted = new ArrayList<>();
			for (FeatureEvent event : entry.getValue()) {
				double time = event.getTimeSeconds();
				double next = time;
				for (ClipTarget target : audioTargets) {
					Clip clip = target.clip();
					double start = clip.getStartTimeSeconds();
					double end = clip.getEndTimeSeconds();
					if (time >= start && time < end) {
						next = Math.max(0.0, time + deltaSeconds);
						break;
					}
				}
				shifted.add(new FeatureEvent(next, event.getEnergy()));
			}
			after.put(entry.getKey(), List.copyOf(shifted));
		}
		return after;
	}

	private record ClipTarget(Track track, Clip clip) {}

	private record EventTarget(TimelineEventRef ref, TimelineEventMovePolicy.MoveBounds bounds) {}
}
