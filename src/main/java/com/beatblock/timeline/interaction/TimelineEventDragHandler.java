package com.beatblock.timeline.interaction;

import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.DRAG_THRESHOLD_PX;

/** 事件拖动：按下、拖动、释放提交。 */
public final class TimelineEventDragHandler {

	private TimelineEventDragHandler() {}

	/**
	 * Begin an event drag from a content hit.
	 * Locked tracks still receive click selection, but do not enter a drag session.
	 */
	public static TimelineEventDragSession tryBeginFromHit(
		Timeline timeline,
		HitResult hit,
		InteractionState interactionState,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		float mx,
		float my,
		boolean ctrl,
		boolean shift
	) {
		if (timeline == null || hit == null || interactionState == null) return null;
		if (hit.getHitType() != HitType.EVENT && hit.getHitType() != HitType.CLIP) return null;

		if (selectionState != null) {
			TimelineEventSelectionHandler.applyClickSelection(timeline, selectionState, hit, ctrl, shift);
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, hit.getTrackId())) {
			return null;
		}

		return TimelineEventDragSession.begin(
			timeline, hit, selectionState, trackListState, interactionState, mx, my);
	}

	public static void applyDuringDrag(
		Timeline timeline,
		TimelineEventDragSession session,
		InteractionState interactionState,
		TimelineTrackListState trackListState,
		TimelineViewState viewState,
		TimelineLayout layout,
		TimelineToolbarState toolbarState,
		float mx
	) {
		if (timeline == null || interactionState == null || viewState == null || layout == null) return;
		if (interactionState.getActiveEventId() == null
			|| interactionState.getActiveTrackId() == null
			|| interactionState.getActiveClipId() == null) {
			return;
		}
		if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, interactionState.getActiveTrackId())) {
			return;
		}
		double t = viewState.screenToTime(mx - layout.contentLeft);
		if (session != null && session.memberEventIds().size() > 1) {
			DragController.dragEventGroup(
				timeline, session, t, toolbarState, viewState, interactionState);
			return;
		}
		DragController.dragEvent(
			timeline,
			interactionState.getActiveTrackId(),
			interactionState.getActiveClipId(),
			interactionState.getActiveEventId(),
			t,
			toolbarState,
			viewState,
			interactionState
		);
	}

	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		TimelineEventDragSession session,
		InteractionState interactionState,
		SelectionState selectionState,
		TimelineTrackListState trackListState,
		float mx,
		float my
	) {
		if (session == null || interactionState == null || interactionState.getActiveEventId() == null) return;

		float dx = mx - interactionState.getMouseStartX();
		float dy = my - interactionState.getMouseStartY();
		boolean belowThreshold = dx * dx + dy * dy < DRAG_THRESHOLD_PX * DRAG_THRESHOLD_PX;
		if (belowThreshold) {
			TimelineDragCommitSupport.revertEventDrag(timeline, session);
		} else {
			TimelineDragCommitSupport.commitEventDrag(timeline, editor, session, trackListState);
		}
		session.clear();
	}

	/** Escape / tests without track list. */
	public static void finishOnMouseRelease(
		Timeline timeline,
		TimelineEditor editor,
		TimelineEventDragSession session,
		InteractionState interactionState,
		SelectionState selectionState,
		float mx,
		float my
	) {
		finishOnMouseRelease(timeline, editor, session, interactionState, selectionState, null, mx, my);
	}
}
