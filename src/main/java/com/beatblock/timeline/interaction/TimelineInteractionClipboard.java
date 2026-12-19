package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.generation.TimelineGenerationMetadataSupport;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 时间线事件 / Clip 剪贴板复制/粘贴。 */
public final class TimelineInteractionClipboard {

	private static final List<String> CLIP_METADATA_PREFIXES = buildClipMetadataPrefixes();

	private static List<String> buildClipMetadataPrefixes() {
		List<String> prefixes = new ArrayList<>(TimelineAudioBindingSupport.clipAudioPrefixes());
		String cameraPrefix = CameraPathMetadata.metadataKey("");
		if (!prefixes.contains(cameraPrefix)) {
			prefixes.add(cameraPrefix);
		}
		return List.copyOf(prefixes);
	}

	private TimelineInteractionClipboard() {}

	public record ClipboardEvent(
		String trackId,
		String clipId,
		double timeSeconds,
		EventType type,
		Map<String, Object> parameters
	) {
		public ClipboardEvent {
			parameters = immutableMapCopy(parameters);
		}

		@Override
		public Map<String, Object> parameters() {
			return immutableMapCopy(parameters);
		}
	}

	/**
	 * Full-clip clipboard payload: bounds, child events (absolute times), source track type,
	 * and per-clip metadata keyed by timeline metadata prefix (value only — clip id remapped on paste).
	 */
	public record ClipboardClip(
		String trackId,
		@Nullable TrackType trackType,
		double startTimeSeconds,
		double endTimeSeconds,
		List<ClipboardEvent> events,
		Map<String, Object> metadataByPrefix
	) {
		public ClipboardClip {
			events = events != null ? List.copyOf(events) : List.of();
			metadataByPrefix = immutableMapCopy(metadataByPrefix);
		}

		/** Backward-compatible constructor without explicit track type. */
		public ClipboardClip(
			String trackId,
			double startTimeSeconds,
			double endTimeSeconds,
			List<ClipboardEvent> events,
			Map<String, Object> metadataByPrefix
		) {
			this(trackId, null, startTimeSeconds, endTimeSeconds, events, metadataByPrefix);
		}

		@Override
		public Map<String, Object> metadataByPrefix() {
			return immutableMapCopy(metadataByPrefix);
		}

		public double durationSeconds() {
			return Math.max(0.0, endTimeSeconds - startTimeSeconds);
		}
	}

	public record PasteRequest(
		Timeline timeline,
		SelectionState selectionState,
		List<ClipboardEvent> clipboard,
		List<ClipboardClip> clips,
		double anchorTimeSeconds,
		String contextTrackId,
		String contextClipId,
		TimelineTrackListState trackListState
	) {
		public PasteRequest {
			clipboard = clipboard != null ? List.copyOf(clipboard) : List.of();
			clips = clips != null ? List.copyOf(clips) : List.of();
		}

		/** Event-only paste (backward compatible). */
		public PasteRequest(
			Timeline timeline,
			SelectionState selectionState,
			List<ClipboardEvent> clipboard,
			double anchorTimeSeconds,
			String contextTrackId,
			String contextClipId,
			TimelineTrackListState trackListState
		) {
			this(timeline, selectionState, clipboard, List.of(),
				anchorTimeSeconds, contextTrackId, contextClipId, trackListState);
		}
	}

	public static void copy(List<ClipboardEvent> target, Timeline timeline, SelectionState selectionState) {
		copy(target, null, timeline, selectionState, null, false);
	}

	/**
	 * @deprecated Empty audio clips are now carried by the Clip clipboard; always {@code false}.
	 */
	@Deprecated
	public static boolean isEmptyAudioClipOnlySelection(
		@Nullable Timeline timeline,
		@Nullable SelectionState selectionState
	) {
		return false;
	}

	/**
	 * Copy selection into event/clip buffers.
	 * Discrete selected events (parent clip not selected) → event clipboard.
	 * Selected clips → clip clipboard with bounds, children, metadata.
	 * Returns {@code false} when the selection includes unsafe BUILD layer-bound clips
	 * (refuses rather than silently dropping). On refuse, targets are left unchanged.
	 */
	public static boolean copy(
		List<ClipboardEvent> targetEvents,
		@Nullable List<ClipboardClip> targetClips,
		Timeline timeline,
		SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		boolean skipLocked
	) {
		if (timeline == null || selectionState == null) {
			if (targetEvents != null) targetEvents.clear();
			if (targetClips != null) targetClips.clear();
			return true;
		}
		if (selectionHasUnsafeBoundBuildClip(timeline, null, selectionState, trackListState, skipLocked)) {
			return false;
		}

		List<ClipboardEvent> eventsOut = new ArrayList<>();
		List<ClipboardClip> clipsOut = new ArrayList<>();

		Set<String> selectedEvents = new HashSet<>(selectionState.getSelectedEvents());
		Set<String> selectedClips = new HashSet<>(selectionState.getSelectedClips());
		if (selectedEvents.isEmpty() && selectedClips.isEmpty()) {
			if (targetEvents != null) targetEvents.clear();
			if (targetClips != null) targetClips.clear();
			return true;
		}

		for (Track track : timeline.getTracks()) {
			if (skipLocked && TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, track.getId())) {
				continue;
			}
			for (Clip clip : track.getClips()) {
				boolean clipSelected = selectedClips.contains(clip.getId());
				if (clipSelected) {
					List<ClipboardEvent> children = new ArrayList<>();
					for (TimelineEvent e : clip.getEvents()) {
						children.add(new ClipboardEvent(
							track.getId(),
							clip.getId(),
							e.getTimeSeconds(),
							e.getType(),
							new HashMap<>(e.getParameters())
						));
					}
					children.sort(Comparator.comparingDouble(a -> a.timeSeconds));
					clipsOut.add(new ClipboardClip(
						track.getId(),
						track.getType(),
						clip.getStartTimeSeconds(),
						clip.getEndTimeSeconds(),
						children,
						captureClipMetadataByPrefix(timeline, clip.getId())
					));
					continue;
				}
				for (TimelineEvent e : clip.getEvents()) {
					if (!selectedEvents.contains(e.getId())) continue;
					eventsOut.add(new ClipboardEvent(
						track.getId(),
						clip.getId(),
						e.getTimeSeconds(),
						e.getType(),
						new HashMap<>(e.getParameters())
					));
				}
			}
		}
		eventsOut.sort(Comparator.comparingDouble(a -> a.timeSeconds));
		clipsOut.sort(Comparator.comparingDouble(ClipboardClip::startTimeSeconds));

		if (targetEvents != null) {
			targetEvents.clear();
			targetEvents.addAll(eventsOut);
		}
		if (targetClips != null) {
			targetClips.clear();
			targetClips.addAll(clipsOut);
		}
		return true;
	}

	/** @deprecated Prefer {@link #copy(List, List, Timeline, SelectionState, TimelineTrackListState, boolean)}. */
	@Deprecated
	public static void copy(
		List<ClipboardEvent> target,
		Timeline timeline,
		SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		boolean skipLocked
	) {
		copy(target, null, timeline, selectionState, trackListState, skipLocked);
	}

	public static boolean selectionHasUnsafeBoundBuildClip(
		@Nullable Timeline timeline,
		@Nullable SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		boolean skipLocked
	) {
		return selectionHasUnsafeBoundBuildClip(timeline, null, selectionState, trackListState, skipLocked);
	}

	/**
	 * BB-186 / BB-210: Manager binding is authoritative. Event {@code layerBound} claims and
	 * Manager ownership must agree — any bound clip (or inconsistent claim) is unsafe to cut/copy.
	 */
	public static boolean selectionHasUnsafeBoundBuildClip(
		@Nullable Timeline timeline,
		com.beatblock.engine.layer.@Nullable BuildLayerManager layerManager,
		@Nullable SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		boolean skipLocked
	) {
		if (timeline == null || selectionState == null) return false;
		Set<String> selectedClips = new HashSet<>(selectionState.getSelectedClips());
		if (selectedClips.isEmpty()) return false;
		for (Track track : timeline.getTracks()) {
			if (skipLocked && TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, track.getId())) {
				continue;
			}
			for (Clip clip : track.getClips()) {
				if (!selectedClips.contains(clip.getId())) continue;
				if (clipIsUnsafeBoundBuild(clip, layerManager)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Cut must refuse discrete BuildLayer binding events as well as bound clips (BB-178).
	 * Copy of a discrete binding event as a plain BUILD action remains allowed.
	 */
	public static boolean selectionHasUnsafeBoundBuildForCut(
		@Nullable Timeline timeline,
		@Nullable SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState
	) {
		return selectionHasUnsafeBoundBuildForCut(timeline, null, selectionState, trackListState);
	}

	public static boolean selectionHasUnsafeBoundBuildForCut(
		@Nullable Timeline timeline,
		com.beatblock.engine.layer.@Nullable BuildLayerManager layerManager,
		@Nullable SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState
	) {
		if (selectionHasUnsafeBoundBuildClip(timeline, layerManager, selectionState, trackListState, true)) {
			return true;
		}
		if (timeline == null || selectionState == null) return false;
		Set<String> selectedClips = new HashSet<>(selectionState.getSelectedClips());
		Set<String> selectedEvents = new HashSet<>(selectionState.getSelectedEvents());
		if (selectedEvents.isEmpty()) return false;
		for (Track track : timeline.getTracks()) {
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, track.getId())) {
				continue;
			}
			for (Clip clip : track.getClips()) {
				if (selectedClips.contains(clip.getId())) continue;
				boolean managerBound = layerManager != null && layerManager.getByClipId(clip.getId()) != null;
				for (TimelineEvent event : clip.getEvents()) {
					if (event == null || !selectedEvents.contains(event.getId())) continue;
					boolean eventClaim = eventHasLayerBoundClaim(event);
					if (eventClaim || managerBound) {
						// Inconsistency or real binding — refuse cut rather than guess (BB-186).
						return true;
					}
				}
			}
		}
		return false;
	}

	public static Map<String, Object> captureClipMetadataByPrefix(
		@Nullable Timeline timeline,
		@Nullable String clipId
	) {
		if (timeline == null || clipId == null || clipId.isBlank()) return Map.of();
		Map<String, Object> captured = new LinkedHashMap<>();
		for (String prefix : CLIP_METADATA_PREFIXES) {
			Object value = timeline.getMetadata(prefix + clipId);
			if (value != null) {
				captured.put(prefix, value);
			}
		}
		return Map.copyOf(captured);
	}

	public static void applyClipMetadataByPrefix(
		@Nullable Timeline timeline,
		@Nullable String clipId,
		@Nullable Map<String, Object> metadataByPrefix
	) {
		if (timeline == null || clipId == null || clipId.isBlank()
			|| metadataByPrefix == null || metadataByPrefix.isEmpty()) {
			return;
		}
		for (Map.Entry<String, Object> entry : metadataByPrefix.entrySet()) {
			String prefix = entry.getKey();
			if (prefix == null || prefix.isBlank()) continue;
			timeline.setMetadata(prefix + clipId, entry.getValue());
		}
	}

	public static void clearClipMetadataByPrefix(
		@Nullable Timeline timeline,
		@Nullable String clipId,
		@Nullable Map<String, Object> metadataByPrefix
	) {
		if (timeline == null || clipId == null || clipId.isBlank()
			|| metadataByPrefix == null || metadataByPrefix.isEmpty()) {
			return;
		}
		for (String prefix : metadataByPrefix.keySet()) {
			if (prefix == null || prefix.isBlank()) continue;
			timeline.setMetadata(prefix + clipId, null);
		}
	}

	public static void paste(PasteRequest request) {
		pasteUndoable(request);
	}

	/** 粘贴并返回可撤销快照；无有效粘贴时返回 {@link PasteResult#empty()}。 */
	public static PasteResult pasteUndoable(PasteRequest request) {
		if (request == null || request.timeline() == null || request.selectionState() == null) {
			return PasteResult.empty();
		}
		List<ClipboardEvent> clipboard = request.clipboard();
		List<ClipboardClip> clips = request.clips();
		boolean hasEvents = clipboard != null && !clipboard.isEmpty();
		boolean hasClips = clips != null && !clips.isEmpty();
		if (!hasEvents && !hasClips) {
			return PasteResult.empty();
		}

		Timeline timeline = request.timeline();
		SelectionState selectionState = request.selectionState();
		double anchorTimeSeconds = request.anchorTimeSeconds();
		TimelineTrackListState trackListState = request.trackListState();
		double durationBefore = timeline.getDurationSeconds();

		double baseTime = resolvePasteBaseTime(clipboard, clips);
		// BB-185: keep the user's selection until preflight succeeds.
		Set<String> previousEvents = new HashSet<>(selectionState.getSelectedEvents());
		Set<String> previousClips = new HashSet<>(selectionState.getSelectedClips());

		List<PastedEventRef> pasted = new ArrayList<>();
		List<CreatedClipRef> createdClips = new ArrayList<>();
		Map<String, ModifiedClipBounds> modifiedClips = new HashMap<>();
		Set<String> dirtyTracks = new HashSet<>();
		double maxEndSeconds = durationBefore;

		// BB-176: preflight all payload items; refuse the whole paste on any failure (atomic).
		if (!preflightPaste(timeline, clipboard, clips, baseTime, anchorTimeSeconds,
			trackListState, request.contextTrackId(), request.contextClipId())) {
			return PasteResult.empty();
		}

		selectionState.clearEvents();
		selectionState.clearClips();

		if (hasClips) {
			PasteResult clipPaste = pasteClips(
				timeline,
				selectionState,
				clips,
				baseTime,
				anchorTimeSeconds,
				trackListState,
				request.contextTrackId());
			if (clipPaste == null) {
				restoreSelection(selectionState, previousEvents, previousClips);
				return PasteResult.empty();
			}
			pasted.addAll(clipPaste.pastedEvents());
			createdClips.addAll(clipPaste.createdClips());
			for (CreatedClipRef created : clipPaste.createdClips()) {
				dirtyTracks.add(created.trackId());
				maxEndSeconds = Math.max(maxEndSeconds, created.endTimeSeconds());
			}
		}

		if (hasEvents) {
			Map<String, Clip> targetClipsByTrack = new HashMap<>();
			double maxTime = clipboard.getLast().timeSeconds;
			double span = Math.max(0.2, maxTime - clipboard.getFirst().timeSeconds);

			for (ClipboardEvent src : clipboard) {
				double newTime = Math.max(0, anchorTimeSeconds + (src.timeSeconds - baseTime));
				Track targetTrack = resolvePasteTargetTrack(
					timeline, src.type, src.trackId, trackListState, request.contextTrackId());
				if (targetTrack == null) {
					rollbackPartialPaste(timeline, pasted, createdClips, modifiedClips.values(), durationBefore);
					restoreSelection(selectionState, previousEvents, previousClips);
					return PasteResult.empty();
				}
				Clip targetClip = resolveOrCreatePasteTargetClip(
					timeline,
					targetTrack,
					newTime,
					anchorTimeSeconds,
					span,
					targetClipsByTrack,
					modifiedClips,
					request.contextTrackId(),
					request.contextClipId(),
					createdClips);
				if (targetClip == null) {
					rollbackPartialPaste(timeline, pasted, createdClips, modifiedClips.values(), durationBefore);
					restoreSelection(selectionState, previousEvents, previousClips);
					return PasteResult.empty();
				}
				Map<String, Object> pasteParams = parametersForPaste(src.parameters);
				TimelineEvent added = TimelineOperations.addEvent(targetClip, newTime, src.type, pasteParams);
				if (added == null) {
					rollbackPartialPaste(timeline, pasted, createdClips, modifiedClips.values(), durationBefore);
					restoreSelection(selectionState, previousEvents, previousClips);
					return PasteResult.empty();
				}
				selectionState.selectEvent(added.getId());
				dirtyTracks.add(targetTrack.getId());
				pasted.add(new PastedEventRef(targetTrack.getId(), targetClip.getId(), cloneEvent(added)));
				maxEndSeconds = Math.max(maxEndSeconds, targetClip.getEndTimeSeconds());
			}
		}

		for (ModifiedClipBounds modified : modifiedClips.values()) {
			maxEndSeconds = Math.max(maxEndSeconds, modified.newEndSeconds());
		}

		double durationAfter = Math.max(durationBefore, maxEndSeconds);
		if (durationAfter > durationBefore) {
			timeline.setDurationSeconds(durationAfter);
		}

		for (String trackId : dirtyTracks) {
			timeline.markAnimationEventsDirty(trackId);
		}
		if (pasted.isEmpty() && createdClips.isEmpty()) {
			return PasteResult.empty();
		}
		return new PasteResult(
			pasted, createdClips, List.copyOf(modifiedClips.values()), durationBefore, durationAfter);
	}

	/**
	 * @return paste result, or {@code null} if the clip paste was refused (e.g. audio overlap).
	 */
	private static @Nullable PasteResult pasteClips(
		Timeline timeline,
		SelectionState selectionState,
		List<ClipboardClip> clips,
		double baseTime,
		double anchorTimeSeconds,
		TimelineTrackListState trackListState,
		String contextTrackId
	) {
		record PlannedClip(ClipboardClip src, Track track, double start, double end) {}
		List<PlannedClip> planned = new ArrayList<>();
		List<double[]> plannedAudioIntervals = new ArrayList<>();
		List<double[]> plannedCameraIntervals = new ArrayList<>();

		for (ClipboardClip src : clips) {
			double start = Math.max(0, anchorTimeSeconds + (src.startTimeSeconds() - baseTime));
			double end = start + src.durationSeconds();
			if (!(end > start)) {
				end = start + 0.2;
			}
			Track targetTrack = resolveClipPasteTargetTrack(
				timeline, src, trackListState, contextTrackId);
			if (targetTrack == null) {
				return null;
			}
			if (com.beatblock.timeline.editing.AudioClipEditConstraints.isAudioTrack(targetTrack)
				&& (com.beatblock.timeline.editing.AudioClipEditConstraints.wouldOverlap(
					targetTrack, null, start, end)
					|| plannedAudioOverlaps(plannedAudioIntervals, start, end))) {
				return null;
			}
			if (com.beatblock.timeline.editing.AudioClipEditConstraints.isAudioTrack(targetTrack)) {
				plannedAudioIntervals.add(new double[]{start, end});
			}
			if (com.beatblock.timeline.editing.CameraClipEditPolicy.isCameraTrack(targetTrack)
				&& (com.beatblock.timeline.editing.CameraClipEditPolicy.wouldOverlap(
					targetTrack, null, start, end)
					|| plannedCameraOverlaps(plannedCameraIntervals, start, end))) {
				return null;
			}
			if (com.beatblock.timeline.editing.CameraClipEditPolicy.isCameraTrack(targetTrack)) {
				plannedCameraIntervals.add(new double[]{start, end});
			}
			planned.add(new PlannedClip(src, targetTrack, start, end));
		}

		List<PastedEventRef> pasted = new ArrayList<>();
		List<CreatedClipRef> createdClips = new ArrayList<>();

		for (PlannedClip plan : planned) {
			Clip created = TimelineOperations.addClip(plan.track(), plan.start(), plan.end());
			if (created == null) {
				rollbackCreatedClips(timeline, createdClips);
				return null;
			}
			Map<String, Object> metadata = plan.src().metadataByPrefix();
			applyClipMetadataByPrefix(timeline, created.getId(), metadata);
			createdClips.add(new CreatedClipRef(
				plan.track().getId(),
				created.getId(),
				plan.start(),
				plan.end(),
				metadata));
			selectionState.selectClip(created.getId());

			for (ClipboardEvent child : plan.src().events()) {
				double newTime = Math.max(0, anchorTimeSeconds + (child.timeSeconds() - baseTime));
				// BB-194: Camera PATH non-destructive trim keeps absolute keyframe times outside the
				// effective window; do not re-clamp them onto clip bounds during full-clip paste.
				boolean preserveHiddenCameraKeyframes =
					Timeline.TRACK_ID_CAMERA.equals(plan.track().getId())
						&& child.type() == EventType.CAMERA_KEYFRAME;
				if (!preserveHiddenCameraKeyframes) {
					if (newTime < plan.start()) newTime = plan.start();
					if (newTime >= plan.end() && plan.end() > plan.start()) {
						newTime = Math.nextDown(plan.end());
					}
				}
				Map<String, Object> pasteParams = parametersForPaste(child.parameters());
				TimelineEvent added = TimelineOperations.addEvent(
					created, newTime, child.type(), pasteParams);
				if (added != null) {
					selectionState.selectEvent(added.getId());
					pasted.add(new PastedEventRef(plan.track().getId(), created.getId(), cloneEvent(added)));
				}
			}
		}
		return new PasteResult(pasted, createdClips, List.of());
	}

	private static void rollbackCreatedClips(Timeline timeline, List<CreatedClipRef> createdClips) {
		for (int i = createdClips.size() - 1; i >= 0; i--) {
			CreatedClipRef created = createdClips.get(i);
			clearClipMetadataByPrefix(timeline, created.clipId(), created.appliedMetadata());
			Track track = timeline.getTrack(created.trackId());
			if (track != null) {
				track.removeClip(created.clipId());
			}
		}
		createdClips.clear();
	}

	/** BB-185: remove already-pasted events, created clips, and restore modified bounds. */
	private static void rollbackPartialPaste(
		Timeline timeline,
		List<PastedEventRef> pasted,
		List<CreatedClipRef> createdClips,
		Iterable<ModifiedClipBounds> modifiedClips,
		double durationBefore
	) {
		if (pasted != null) {
			for (int i = pasted.size() - 1; i >= 0; i--) {
				PastedEventRef ref = pasted.get(i);
				Track track = timeline.getTrack(ref.trackId());
				if (track == null) continue;
				Clip clip = track.getClip(ref.clipId());
				TimelineOperations.removeEvent(clip, ref.event().getId());
			}
			pasted.clear();
		}
		rollbackCreatedClips(timeline, createdClips);
		restoreModifiedClipBounds(timeline, modifiedClips);
		timeline.setDurationSeconds(durationBefore);
	}

	private static void restoreSelection(
		SelectionState selectionState,
		Set<String> events,
		Set<String> clips
	) {
		if (selectionState == null) return;
		selectionState.clearEvents();
		selectionState.clearClips();
		if (events != null) {
			for (String eventId : events) {
				selectionState.selectEvent(eventId);
			}
		}
		if (clips != null) {
			for (String clipId : clips) {
				selectionState.selectClip(clipId);
			}
		}
	}

	private static double resolvePasteBaseTime(
		@Nullable List<ClipboardEvent> events,
		@Nullable List<ClipboardClip> clips
	) {
		double base = Double.POSITIVE_INFINITY;
		if (events != null) {
			for (ClipboardEvent e : events) {
				base = Math.min(base, e.timeSeconds());
			}
		}
		if (clips != null) {
			for (ClipboardClip c : clips) {
				base = Math.min(base, c.startTimeSeconds());
			}
		}
		return Double.isFinite(base) ? base : 0.0;
	}

	public static double resolveAnchorAfterSelection(
		List<ClipboardEvent> events,
		List<ClipboardClip> clips,
		double minOffsetSeconds
	) {
		double first = Double.POSITIVE_INFINITY;
		double last = Double.NEGATIVE_INFINITY;
		if (events != null) {
			for (ClipboardEvent e : events) {
				first = Math.min(first, e.timeSeconds());
				last = Math.max(last, e.timeSeconds());
			}
		}
		if (clips != null) {
			for (ClipboardClip c : clips) {
				first = Math.min(first, c.startTimeSeconds());
				last = Math.max(last, c.endTimeSeconds());
			}
		}
		if (!Double.isFinite(first) || !Double.isFinite(last)) {
			return 0.0;
		}
		double span = Math.max(minOffsetSeconds, last - first);
		return first + span;
	}

	public record PastedEventRef(String trackId, String clipId, TimelineEvent event) {}

	public record CreatedClipRef(
		String trackId,
		String clipId,
		double startTimeSeconds,
		double endTimeSeconds,
		Map<String, Object> appliedMetadata
	) {
		public CreatedClipRef {
			appliedMetadata = immutableMapCopy(appliedMetadata);
		}

		public CreatedClipRef(
			String trackId,
			String clipId,
			double startTimeSeconds,
			double endTimeSeconds
		) {
			this(trackId, clipId, startTimeSeconds, endTimeSeconds, Map.of());
		}

		@Override
		public Map<String, Object> appliedMetadata() {
			return immutableMapCopy(appliedMetadata);
		}
	}

	/** Existing clip whose bounds were expanded to fit pasted events. */
	public record ModifiedClipBounds(
		String trackId,
		String clipId,
		double originalStartSeconds,
		double originalEndSeconds,
		double newStartSeconds,
		double newEndSeconds
	) {}

	public record PasteResult(
		List<PastedEventRef> pastedEvents,
		List<CreatedClipRef> createdClips,
		List<ModifiedClipBounds> modifiedClips,
		double durationBeforeSeconds,
		double durationAfterSeconds
	) {
		public PasteResult {
			pastedEvents = pastedEvents != null ? List.copyOf(pastedEvents) : List.of();
			createdClips = createdClips != null ? List.copyOf(createdClips) : List.of();
			modifiedClips = modifiedClips != null ? List.copyOf(modifiedClips) : List.of();
			if (!Double.isFinite(durationBeforeSeconds) || durationBeforeSeconds < 0.0) {
				durationBeforeSeconds = 0.0;
			}
			if (!Double.isFinite(durationAfterSeconds) || durationAfterSeconds < 0.0) {
				durationAfterSeconds = durationBeforeSeconds;
			}
		}

		public PasteResult(List<PastedEventRef> pastedEvents, List<CreatedClipRef> createdClips) {
			this(pastedEvents, createdClips, List.of(), 0.0, 0.0);
		}

		public PasteResult(
			List<PastedEventRef> pastedEvents,
			List<CreatedClipRef> createdClips,
			List<ModifiedClipBounds> modifiedClips
		) {
			this(pastedEvents, createdClips, modifiedClips, 0.0, 0.0);
		}

		public static PasteResult empty() {
			return new PasteResult(List.of(), List.of(), List.of(), 0.0, 0.0);
		}

		public boolean isEmpty() {
			return pastedEvents.isEmpty() && createdClips.isEmpty();
		}
	}

	/** Whether {@code type} may be pasted onto {@code track}. */
	public static boolean isEventCompatibleWithTrack(@Nullable EventType type, @Nullable Track track) {
		if (type == null || track == null) return false;
		return switch (type) {
			case CAMERA_KEYFRAME, CAMERA_SEGMENT ->
				track.getType() == TrackType.CAMERA || Timeline.TRACK_ID_CAMERA.equals(track.getId());
			case GLOBAL ->
				track.getType() == TrackType.EVENT || Timeline.TRACK_ID_GLOBAL.equals(track.getId());
			case ANIMATION, BEAT ->
				track.getType() == TrackType.ANIMATION || track.getType() == TrackType.BUILD_LAYER;
			case PARTICLE -> track.getType() == TrackType.PARTICLE;
			case LIGHTING ->
				track.getType() == TrackType.EVENT || Timeline.TRACK_ID_GLOBAL.equals(track.getId());
		};
	}

	/**
	 * Paste/Duplicate must not create a second live BuildLayer binding claim.
	 * Strips {@code layerBound}/{@code layerId} while keeping stageObjectId for a usable BUILD copy.
	 * Remints GENERATED/IMPORTED origins to MANUAL so content-replace pipelines do not wipe user paste.
	 */
	static Map<String, Object> parametersForPaste(@Nullable Map<String, Object> source) {
		Map<String, Object> copy = source == null ? new HashMap<>() : new HashMap<>(source);
		Object bound = copy.get("layerBound");
		if (bound != null && "true".equalsIgnoreCase(String.valueOf(bound).trim())) {
			copy.remove("layerBound");
			copy.remove("layerId");
		}
		var meta = TimelineGenerationMetadata.fromParameters(copy);
		if (meta.origin().isGenerated() || meta.origin().isImported()) {
			// Same provenance policy as EventTemplate.save — remint GENERATED/IMPORTED → MANUAL.
			return TimelineGenerationMetadataSupport.remintAsManualCopy(copy);
		}
		return copy;
	}

	/** BB-186 / BB-210: Manager ownership or event claim makes a clip unsafe to cut/copy. */
	private static boolean clipIsUnsafeBoundBuild(
		Clip clip,
		com.beatblock.engine.layer.@Nullable BuildLayerManager layerManager
	) {
		if (clip == null) {
			return false;
		}
		if (layerManager != null && layerManager.getByClipId(clip.getId()) != null) {
			return true;
		}
		return clipHasLayerBoundClaim(clip);
	}

	private static boolean clipHasLayerBoundClaim(Clip clip) {
		for (TimelineEvent event : clip.getEvents()) {
			if (eventHasLayerBoundClaim(event)) {
				return true;
			}
		}
		return false;
	}

	private static boolean eventHasLayerBoundClaim(@Nullable TimelineEvent event) {
		if (event == null) return false;
		Object bound = event.getParameter("layerBound");
		return bound != null && "true".equalsIgnoreCase(String.valueOf(bound).trim());
	}

	private static TimelineEvent cloneEvent(TimelineEvent source) {
		return new TimelineEvent(
			source.getId(),
			source.getTimeSeconds(),
			source.getType(),
			new HashMap<>(source.getParameters())
		);
	}

	private static <K, V> Map<K, V> immutableMapCopy(Map<K, V> source) {
		return source == null || source.isEmpty()
			? Map.of()
			: Collections.unmodifiableMap(new HashMap<>(source));
	}

	private static boolean plannedCameraOverlaps(List<double[]> additional, double start, double end) {
		if (additional == null || additional.isEmpty()) return false;
		for (double[] interval : additional) {
			if (com.beatblock.timeline.editing.CameraClipEditPolicy.intervalsOverlapHalfOpen(
				start, end, interval[0], interval[1])) {
				return true;
			}
		}
		return false;
	}

	private static boolean plannedAudioOverlaps(List<double[]> additional, double start, double end) {
		if (additional == null || additional.isEmpty()) return false;
		for (double[] interval : additional) {
			if (com.beatblock.timeline.editing.AudioClipEditConstraints.intervalsOverlapHalfOpen(
				start, end, interval[0], interval[1])) {
				return true;
			}
		}
		return false;
	}

	private static Track resolveClipPasteTargetTrack(
		Timeline timeline,
		ClipboardClip src,
		TimelineTrackListState trackListState,
		String contextTrackId
	) {
		Track source = timeline.getTrack(src.trackId());
		TrackType sourceType = src.trackType() != null
			? src.trackType()
			: (source != null ? source.getType() : null);
		if (contextTrackId != null) {
			Track context = timeline.getTrack(contextTrackId);
			if (context != null
				&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, context.getId())
				&& tracksCompatibleForClipPaste(source, sourceType, context)
				&& clipChildrenCompatible(src, context)) {
				return context;
			}
		}
		if (source == null) {
			// BB-177: without a live source track, require explicit TrackType + compatible context.
			return null;
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, source.getId())) {
			return null;
		}
		if (!clipChildrenCompatible(src, source)) {
			return null;
		}
		return source;
	}

	private static boolean tracksCompatibleForClipPaste(
		@Nullable Track source,
		@Nullable TrackType sourceType,
		@Nullable Track target
	) {
		if (target == null) return false;
		if (source != null && source.getId().equals(target.getId())) return true;
		TrackType expected = sourceType != null
			? sourceType
			: (source != null ? source.getType() : null);
		if (expected == null) return false;
		return expected == target.getType();
	}

	private static boolean clipChildrenCompatible(ClipboardClip src, Track target) {
		for (ClipboardEvent child : src.events()) {
			if (!isEventCompatibleWithTrack(child.type(), target)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Atomic preflight for mixed Clip + Event paste (BB-176 / BB-177).
	 * Does not mutate the timeline.
	 */
	static boolean preflightPaste(
		Timeline timeline,
		@Nullable List<ClipboardEvent> events,
		@Nullable List<ClipboardClip> clips,
		double baseTime,
		double anchorTimeSeconds,
		TimelineTrackListState trackListState,
		@Nullable String contextTrackId,
		@Nullable String contextClipId
	) {
		List<double[]> plannedAudio = new ArrayList<>();
		List<double[]> plannedCamera = new ArrayList<>();
		if (clips != null) {
			for (ClipboardClip src : clips) {
				double start = Math.max(0, anchorTimeSeconds + (src.startTimeSeconds() - baseTime));
				double end = start + src.durationSeconds();
				if (!(end > start)) end = start + 0.2;
				Track target = resolveClipPasteTargetTrack(timeline, src, trackListState, contextTrackId);
				if (target == null) return false;
				if (com.beatblock.timeline.editing.AudioClipEditConstraints.isAudioTrack(target)
					&& (com.beatblock.timeline.editing.AudioClipEditConstraints.wouldOverlap(
						target, null, start, end)
						|| plannedAudioOverlaps(plannedAudio, start, end))) {
					return false;
				}
				if (com.beatblock.timeline.editing.AudioClipEditConstraints.isAudioTrack(target)) {
					plannedAudio.add(new double[]{start, end});
				}
				if (com.beatblock.timeline.editing.CameraClipEditPolicy.isCameraTrack(target)
					&& (com.beatblock.timeline.editing.CameraClipEditPolicy.wouldOverlap(
						target, null, start, end)
						|| plannedCameraOverlaps(plannedCamera, start, end))) {
					return false;
				}
				if (com.beatblock.timeline.editing.CameraClipEditPolicy.isCameraTrack(target)) {
					plannedCamera.add(new double[]{start, end});
				}
			}
		}
		if (events != null) {
			for (ClipboardEvent src : events) {
				Track target = resolvePasteTargetTrack(
					timeline, src.type(), src.trackId(), trackListState, contextTrackId);
				if (target == null) return false;
				if (contextTrackId != null && contextTrackId.equals(target.getId())
					&& contextClipId != null
					&& target.getClip(contextClipId) == null
					&& !clipExistsContaining(target, Math.max(0, anchorTimeSeconds + (src.timeSeconds() - baseTime)))) {
					// May create/expand a clip — allowed.
				}
			}
		}
		return true;
	}

	private static boolean clipExistsContaining(Track track, double timeSeconds) {
		for (Clip clip : track.getClips()) {
			if (clip != null && clip.containsTime(timeSeconds)) return true;
		}
		return false;
	}

	private static void restoreModifiedClipBounds(
		Timeline timeline,
		Iterable<ModifiedClipBounds> modified
	) {
		if (timeline == null || modified == null) return;
		for (ModifiedClipBounds bounds : modified) {
			Track track = timeline.getTrack(bounds.trackId());
			if (track == null) continue;
			Clip clip = track.getClip(bounds.clipId());
			if (clip == null) continue;
			clip.setStartTimeSeconds(bounds.originalStartSeconds());
			clip.setEndTimeSeconds(bounds.originalEndSeconds());
		}
	}

	private static Track resolvePasteTargetTrack(
		Timeline timeline,
		EventType type,
		String sourceTrackId,
		TimelineTrackListState trackListState,
		String contextTrackId
	) {
		if (contextTrackId != null) {
			Track context = timeline.getTrack(contextTrackId);
			if (context != null
				&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, context.getId())
				&& isEventCompatibleWithTrack(type, context)) {
				return context;
			}
		}
		Track fallback = timeline.getTrack(sourceTrackId);
		if (fallback == null) return null;
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, fallback.getId())) {
			return null;
		}
		return isEventCompatibleWithTrack(type, fallback) ? fallback : null;
	}

	private static Clip resolveOrCreatePasteTargetClip(
		Timeline timeline,
		Track targetTrack,
		double eventTime,
		double anchorTime,
		double span,
		Map<String, Clip> targetClipsByTrack,
		Map<String, ModifiedClipBounds> modifiedClips,
		String contextTrackId,
		String contextClipId,
		List<CreatedClipRef> createdClips
	) {
		Clip cached = targetClipsByTrack.get(targetTrack.getId());
		if (cached != null) {
			expandClipToInclude(targetTrack, cached, eventTime, modifiedClips);
			return cached;
		}

		if (contextTrackId != null && contextTrackId.equals(targetTrack.getId()) && contextClipId != null) {
			Clip contextClip = targetTrack.getClip(contextClipId);
			if (contextClip != null) {
				expandClipToInclude(targetTrack, contextClip, eventTime, modifiedClips);
				targetClipsByTrack.put(targetTrack.getId(), contextClip);
				return contextClip;
			}
		}

		for (Clip clip : targetTrack.getClips()) {
			if (clip.containsTime(eventTime)) {
				targetClipsByTrack.put(targetTrack.getId(), clip);
				return clip;
			}
		}

		double start = Math.max(0, anchorTime - 0.05);
		double end = Math.max(start + 0.2, start + span + 0.1);
		start = Math.min(start, eventTime);
		end = Math.max(end, eventTime);
		Clip created = TimelineOperations.addClip(targetTrack, start, end);
		if (created != null) {
			targetClipsByTrack.put(targetTrack.getId(), created);
			createdClips.add(new CreatedClipRef(
				targetTrack.getId(), created.getId(), start, end));
		}
		return created;
	}

	private static void expandClipToInclude(
		Track track,
		Clip clip,
		double eventTime,
		Map<String, ModifiedClipBounds> modifiedClips
	) {
		double start = clip.getStartTimeSeconds();
		double end = clip.getEndTimeSeconds();
		if (eventTime >= start && eventTime <= end) {
			return;
		}
		String key = track.getId() + "\0" + clip.getId();
		ModifiedClipBounds existing = modifiedClips.get(key);
		double originalStart = existing != null ? existing.originalStartSeconds() : start;
		double originalEnd = existing != null ? existing.originalEndSeconds() : end;
		double newStart = Math.min(start, eventTime);
		double newEnd = Math.max(end, eventTime);
		clip.setStartTimeSeconds(newStart);
		clip.setEndTimeSeconds(newEnd);
		modifiedClips.put(key, new ModifiedClipBounds(
			track.getId(), clip.getId(), originalStart, originalEnd, newStart, newEnd));
	}
}
