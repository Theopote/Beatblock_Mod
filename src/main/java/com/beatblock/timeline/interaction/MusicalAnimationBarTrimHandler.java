package com.beatblock.timeline.interaction;

import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.MusicalAnimationBarTrim;
import com.beatblock.timeline.editing.TimelineEventEditActions;
import com.beatblock.timeline.editing.TimelineEventMovePolicy;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import java.util.HashMap;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.DRAG_THRESHOLD_PX;

/**
 * Musical animation-bar L/R trim (BB-354 / BB-358).
 * Each frame is computed from the gesture-start snapshot — no cumulative min/max expansion.
 */
public final class MusicalAnimationBarTrimHandler {

	public record Session(
		String trackId,
		String clipId,
		String eventId,
		boolean left,
		AnimationEventSnapshot before,
		double initialStart,
		double initialDuration,
		String animationType,
		boolean singleOwned
	) {}

	private MusicalAnimationBarTrimHandler() {
	}

	public static Session tryBeginFromHit(
		Timeline timeline,
		HitResult hit,
		InteractionState interactionState,
		TimelineTrackListState trackListState,
		float mx,
		float my
	) {
		if (timeline == null || hit == null || interactionState == null) {
			return null;
		}
		boolean left = hit.getHitType() == HitType.ANIMATION_TRIM_LEFT;
		boolean right = hit.getHitType() == HitType.ANIMATION_TRIM_RIGHT;
		if (!left && !right) {
			return null;
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, hit.getTrackId())) {
			return null;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, hit.getEventId());
		if (ref == null || ref.event() == null || ref.clip() == null) {
			return null;
		}
		TimelineEvent event = ref.event();
		AnimationEventParams params = AnimationEventParams.fromParameterMap(event.getParameters());
		interactionState.setMode(InteractionMode.RESIZE_ANIMATION_EVENT);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveEventId(hit.getEventId());
		interactionState.setActiveClipId(hit.getClipId());
		interactionState.setActiveTrackId(hit.getTrackId());
		interactionState.setResizeLeft(left);
		return new Session(
			hit.getTrackId(),
			hit.getClipId(),
			hit.getEventId(),
			left,
			AnimationEventSnapshot.capture(event, ref.clip(), timeline, ref.clip().getId()),
			event.getTimeSeconds(),
			params.durationSeconds(),
			params.animationType(),
			TimelineEventMovePolicy.isSingleAnimationOwnedClip(ref.clip())
		);
	}

	public static void applyDuringDrag(
		Timeline timeline,
		Session session,
		TimelineViewState viewState,
		TimelineLayout layout,
		TimelineToolbarState toolbarState,
		InteractionState interactionState,
		float mx
	) {
		if (timeline == null || session == null || viewState == null || layout == null || interactionState == null) {
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
		if (ref == null || ref.event() == null || ref.clip() == null) {
			return;
		}
		TimelineEvent event = ref.event();
		Clip clip = ref.clip();
		// BB-374: refuse preview write if non-trim params diverged (e.g. external Energy edit).
		if (!GestureParamIntegrity.trimParamsUnchangedExceptOwned(
			session.before().parameters(), event.getParameters())) {
			interactionState.clearAlignmentGuideTimes();
			return;
		}
		double mouseT = viewState.screenToTime(mx - layout.contentLeft);
		double snapped = DragController.snapTime(
			mouseT, session.eventId(), timeline, toolbarState, viewState, interactionState);

		MusicalAnimationBarTrim.Result result;
		if (session.left()) {
			result = MusicalAnimationBarTrim.trimLeft(
				new HashMap<>(session.before().parameters()),
				session.animationType(),
				session.initialStart(),
				session.initialDuration(),
				snapped
			);
		} else {
			result = MusicalAnimationBarTrim.trimRight(
				new HashMap<>(session.before().parameters()),
				session.animationType(),
				session.initialStart(),
				session.initialDuration(),
				snapped
			);
		}
		if (result instanceof MusicalAnimationBarTrim.Result.Err) {
			interactionState.clearAlignmentGuideTimes();
			return;
		}
		MusicalAnimationBarTrim.Result.Ok ok = (MusicalAnimationBarTrim.Result.Ok) result;
		if (session.left() && Math.abs(ok.timeSeconds() - snapped) > 1e-6) {
			interactionState.clearAlignmentGuideTimes();
		}
		if (!session.left()) {
			double appliedEnd = ok.timeSeconds() + ok.durationSeconds();
			if (Math.abs(appliedEnd - snapped) > 1e-6) {
				interactionState.clearAlignmentGuideTimes();
			}
		}

		event.setTimeSeconds(ok.timeSeconds());
		// BB-374: overlay trim-owned keys only — keep live Energy/Bounce/etc.
		event.setParameters(GestureParamIntegrity.mergeOwnedKeys(
			event.getParameters(), ok.parameters(), GestureParamIntegrity.TRIM_OWNED));
		// BB-369: multi-event parent uses union bounds (siblings kept); single-owned uses exact span.
		applyClipBounds(timeline, clip, session, ok.timeSeconds(), ok.durationSeconds());
		if (Timeline.isAnimationEventsTrackId(session.trackId())) {
			timeline.markAnimationEventsDirty(session.trackId());
		}
	}

	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		Session session,
		InteractionState interactionState,
		TimelineTrackListState trackListState,
		float mx,
		float my
	) {
		if (session == null || interactionState == null) {
			return;
		}
		float dx = mx - interactionState.getMouseStartX();
		float dy = my - interactionState.getMouseStartY();
		boolean belowThreshold = dx * dx + dy * dy < DRAG_THRESHOLD_PX * DRAG_THRESHOLD_PX;
		if (belowThreshold) {
			revert(timeline, session);
			return;
		}
		if (editor == null || session.before() == null) {
			revert(timeline, session);
			return;
		}
		// BB-358: re-check lock / existence before commit.
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, session.trackId())) {
			revert(timeline, session);
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
		if (ref == null || ref.event() == null || ref.clip() == null) {
			revert(timeline, session);
			return;
		}
		// BB-368: refuse if non-trim-owned params were edited externally during drag.
		if (!GestureParamIntegrity.trimParamsUnchangedExceptOwned(
			session.before().parameters(), ref.event().getParameters())) {
			revert(timeline, session);
			return;
		}
		AnimationEventSnapshot after = TimelineDragCommitSupport.withFinalTimelineDuration(
			session.before(),
			AnimationEventSnapshot.capture(ref.event(), ref.clip(), timeline, ref.clip().getId())
		);
		revert(timeline, session);
		boolean applied = TimelineEventEditActions.execute(
			timeline,
			editor.getCommandManager(),
			session.trackId(),
			session.clipId(),
			session.eventId(),
			session.before(),
			after
		);
		if (!applied) {
			revert(timeline, session);
		}
	}

	/** Overload without track list — Escape / simple callers. */
	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		Session session,
		InteractionState interactionState,
		float mx,
		float my
	) {
		finishOnMouseRelease(timeline, editor, session, interactionState, null, mx, my);
	}

	/**
	 * BB-374: restore trim-owned timing/impact + clip/timeline bounds only.
	 * Preserves external non-trim parameter edits (Energy, Bounce, …).
	 */
	public static void revert(Timeline timeline, Session session) {
		if (timeline == null || session == null || session.before() == null) {
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
		if (ref == null || ref.event() == null || ref.clip() == null) {
			return;
		}
		AnimationEventSnapshot before = session.before();
		TimelineEvent event = ref.event();
		Clip clip = ref.clip();
		event.setTimeSeconds(before.timeSeconds());
		event.setParameters(GestureParamIntegrity.mergeOwnedKeys(
			event.getParameters(), before.parameters(), GestureParamIntegrity.TRIM_OWNED));
		clip.setStartTimeSeconds(before.clipStartSeconds());
		clip.setEndTimeSeconds(before.clipEndSeconds());
		if (before.timelineDurationSeconds() > 0.0) {
			timeline.setDurationSeconds(before.timelineDurationSeconds());
		}
		if (Timeline.isAnimationEventsTrackId(session.trackId())) {
			timeline.markAnimationEventsDirty(session.trackId());
		}
	}

	private static void applyClipBounds(
		Timeline timeline,
		Clip clip,
		Session session,
		double start,
		double duration
	) {
		if (session.singleOwned()) {
			// Exact candidate bounds (BB-358 / BB-366).
			clip.setStartTimeSeconds(start);
			clip.setEndTimeSeconds(start + duration);
			return;
		}
		// BB-369: multi-event parent = union of all members after applying trim candidate.
		double unionStart = start;
		double unionEnd = start + duration;
		for (TimelineEvent sibling : clip.getEvents()) {
			if (sibling == null || sibling.getId().equals(session.eventId())) {
				continue;
			}
			double s = sibling.getTimeSeconds();
			double e = eventEndSeconds(sibling);
			unionStart = Math.min(unionStart, s);
			unionEnd = Math.max(unionEnd, e);
		}
		clip.setStartTimeSeconds(Math.max(0.0, unionStart));
		clip.setEndTimeSeconds(Math.max(unionStart, unionEnd));
		// BB-366: do not ratchet timeline duration during live preview; commit finalizes it.
	}

	/** Full end time for union / coverage checks (ANIMATION uses duration; others use start). */
	public static double eventEndSeconds(TimelineEvent event) {
		if (event == null) {
			return 0.0;
		}
		double start = event.getTimeSeconds();
		if (event.getType() != EventType.ANIMATION) {
			return start;
		}
		AnimationEventParams params = AnimationEventParams.fromParameterMap(event.getParameters());
		return start + Math.max(0.01, params.durationSeconds());
	}
}
