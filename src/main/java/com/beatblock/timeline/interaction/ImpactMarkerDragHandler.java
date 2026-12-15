package com.beatblock.timeline.interaction;

import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.ImpactMarkerEdit;
import com.beatblock.timeline.editing.TimelineEventEditActions;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import java.util.HashMap;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.DRAG_THRESHOLD_PX;

/**
 * Impact-marker drag: preview-only during gesture; one Undo commit on release (BB-353).
 */
public final class ImpactMarkerDragHandler {

	private ImpactMarkerDragHandler() {
	}

	public static ImpactMarkerDragSession tryBeginFromHit(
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
		if (hit.getHitType() != com.beatblock.timeline.editor.HitType.IMPACT_MARKER) {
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
		double start = event.getTimeSeconds();
		double duration = params.durationSeconds();
		double offset = ImpactAnchorTiming.normalizedOffsetSeconds(event.getParameters(), duration);
		double impact = start + offset;
		interactionState.setMode(InteractionMode.DRAG_IMPACT_MARKER);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveEventId(hit.getEventId());
		interactionState.setActiveClipId(hit.getClipId());
		interactionState.setActiveTrackId(hit.getTrackId());
		interactionState.setImpactMarkerPreview(hit.getEventId(), impact);
		return new ImpactMarkerDragSession(
			hit.getTrackId(),
			hit.getClipId(),
			hit.getEventId(),
			AnimationEventSnapshot.capture(event, ref.clip()),
			start,
			duration,
			params.animationType(),
			impact
		);
	}

	public static void applyDuringDrag(
		Timeline timeline,
		ImpactMarkerDragSession session,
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
		if (ref == null || ref.event() == null) {
			return;
		}
		double rawImpact = viewState.screenToTime(mx - layout.contentLeft);
		double snappedImpact = DragController.snapTime(
			rawImpact, session.eventId(), timeline, toolbarState, viewState, interactionState);

		AnimationEventSnapshot before = session.before();
		var result = ImpactMarkerEdit.applyOffset(
			new HashMap<>(before.parameters()),
			session.animationType(),
			session.startSeconds(),
			session.durationSeconds(),
			snappedImpact
		);
		if (result instanceof ImpactMarkerEdit.Result.Err) {
			interactionState.clearAlignmentGuideTimes();
			session.setPreviewImpactSeconds(session.previewImpactSeconds(), false);
			return;
		}
		ImpactMarkerEdit.Result.Ok ok = (ImpactMarkerEdit.Result.Ok) result;
		session.setPreviewImpactSeconds(ok.impactTimeSeconds(), true);
		interactionState.setImpactMarkerPreview(session.eventId(), ok.impactTimeSeconds());
	}

	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		ImpactMarkerDragSession session,
		InteractionState interactionState,
		TimelineTrackListState trackListState,
		float mx,
		float my
	) {
		if (session == null || interactionState == null) {
			return;
		}
		try {
			float dx = mx - interactionState.getMouseStartX();
			float dy = my - interactionState.getMouseStartY();
			boolean belowThreshold = dx * dx + dy * dy < DRAG_THRESHOLD_PX * DRAG_THRESHOLD_PX;
			AnimationEventSnapshot before = session.before();
			if (belowThreshold || !session.previewValid() || editor == null || before == null) {
				return;
			}
			// BB-364: refuse lock / stale target on commit.
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, session.trackId())) {
				return;
			}
			TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
			if (ref == null || ref.event() == null || ref.clip() == null) {
				return;
			}
			// BB-368 / BB-374: refuse if non-marker params or event/clip timing changed externally.
			if (!GestureParamIntegrity.markerParamsUnchangedExceptOwned(
				before.parameters(), ref.event().getParameters())) {
				return;
			}
			if (Math.abs(before.timeSeconds() - ref.event().getTimeSeconds()) > 1e-9
				|| Math.abs(before.clipStartSeconds() - ref.clip().getStartTimeSeconds()) > 1e-9
				|| Math.abs(before.clipEndSeconds() - ref.clip().getEndTimeSeconds()) > 1e-9) {
				return;
			}
			var result = ImpactMarkerEdit.applyOffset(
				new HashMap<>(before.parameters()),
				session.animationType(),
				session.startSeconds(),
				session.durationSeconds(),
				session.previewImpactSeconds()
			);
			if (!(result instanceof ImpactMarkerEdit.Result.Ok ok)) {
				return;
			}
			AnimationEventSnapshot after = new AnimationEventSnapshot(
				before.timeSeconds(),
				ok.parameters(),
				before.clipStartSeconds(),
				before.clipEndSeconds(),
				before.clipEventTimesById(),
				before.timelineMetadata(),
				before.timelineDurationSeconds()
			);
			if (snapshotsEqualForImpact(before, after)) {
				return;
			}
			TimelineEventEditActions.execute(
				timeline,
				editor.getCommandManager(),
				session.trackId(),
				session.clipId(),
				session.eventId(),
				before,
				after
			);
		} finally {
			interactionState.clearImpactMarkerPreview();
		}
	}

	/** Escape / tests without track list. */
	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		ImpactMarkerDragSession session,
		InteractionState interactionState,
		float mx,
		float my
	) {
		finishOnMouseRelease(timeline, editor, session, interactionState, null, mx, my);
	}

	/** Escape / refuse: document was never mutated during drag. */
	public static void revert(Timeline timeline, ImpactMarkerDragSession session) {
		// No document restore needed (BB-353 preview-only drag).
	}

	public static void clearPreview(InteractionState interactionState) {
		if (interactionState != null) {
			interactionState.clearImpactMarkerPreview();
		}
	}

	private static boolean snapshotsEqualForImpact(AnimationEventSnapshot before, AnimationEventSnapshot after) {
		if (before == null || after == null) {
			return true;
		}
		if (Math.abs(before.timeSeconds() - after.timeSeconds()) > 1e-12) {
			return false;
		}
		Object beforeOffset = before.parameters().get(ImpactAnchorTiming.KEY_OFFSET);
		Object afterOffset = after.parameters().get(ImpactAnchorTiming.KEY_OFFSET);
		if (beforeOffset instanceof Number bn && afterOffset instanceof Number an) {
			return Math.abs(bn.doubleValue() - an.doubleValue()) < 1e-12;
		}
		return before.parameters().equals(after.parameters());
	}
}
