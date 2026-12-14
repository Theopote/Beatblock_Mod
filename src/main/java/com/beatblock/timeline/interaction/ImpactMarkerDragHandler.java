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
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import java.util.HashMap;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.DRAG_THRESHOLD_PX;

/** Impact-marker drag: offset-only edit with undo (AE.1.3). */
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
		interactionState.setMode(InteractionMode.DRAG_IMPACT_MARKER);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveEventId(hit.getEventId());
		interactionState.setActiveClipId(hit.getClipId());
		interactionState.setActiveTrackId(hit.getTrackId());
		return new ImpactMarkerDragSession(
			hit.getTrackId(),
			hit.getClipId(),
			hit.getEventId(),
			AnimationEventSnapshot.capture(ref.event(), ref.clip())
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
		if (timeline == null || session == null || viewState == null || layout == null) {
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
		if (ref == null || ref.event() == null) {
			return;
		}
		TimelineEvent event = ref.event();
		AnimationEventParams params = AnimationEventParams.fromParameterMap(event.getParameters());
		double start = event.getTimeSeconds();
		double duration = params.durationSeconds();
		double rawImpact = viewState.screenToTime(mx - layout.contentLeft);
		double snappedImpact = DragController.snapTime(
			rawImpact, session.eventId(), timeline, toolbarState, viewState, interactionState);

		var result = ImpactMarkerEdit.applyOffset(
			new HashMap<>(event.getParameters()),
			params.animationType(),
			start,
			duration,
			snappedImpact
		);
		if (result instanceof ImpactMarkerEdit.Result.Err) {
			return;
		}
		ImpactMarkerEdit.Result.Ok ok = (ImpactMarkerEdit.Result.Ok) result;
		event.setParameters(ok.parameters());
		if (Timeline.isAnimationEventsTrackId(session.trackId())) {
			timeline.markAnimationEventsDirty(session.trackId());
		}
	}

	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		ImpactMarkerDragSession session,
		InteractionState interactionState,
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
		if (editor == null) {
			revert(timeline, session);
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
		if (ref == null || ref.event() == null || ref.clip() == null || session.before() == null) {
			revert(timeline, session);
			return;
		}
		AnimationEventSnapshot after = AnimationEventSnapshot.capture(ref.event(), ref.clip());
		TimelineEventEditActions.execute(
			timeline,
			editor.getCommandManager(),
			session.trackId(),
			session.clipId(),
			session.eventId(),
			session.before(),
			after
		);
	}

	public static void revert(Timeline timeline, ImpactMarkerDragSession session) {
		if (timeline == null || session == null || session.before() == null) {
			return;
		}
		TimelineEventRef ref = TimelineEventRefs.find(timeline, session.eventId());
		if (ref == null || ref.event() == null || ref.clip() == null) {
			return;
		}
		session.before().applyTo(ref.event(), ref.clip(), timeline);
		if (Timeline.isAnimationEventsTrackId(session.trackId())) {
			timeline.markAnimationEventsDirty(session.trackId());
		}
	}
}