package com.beatblock.timeline.interaction;

import com.beatblock.BeatBlockClient;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.editing.TimelineSelectionNudge;
import com.beatblock.timeline.editor.HitResult;
import com.beatblock.timeline.editor.HitType;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.SelectionBox;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.ui.preferences.BeatBlockShortcutHandler;
import com.beatblock.ui.preferences.BeatBlockShortcutId;
import imgui.ImGui;
import imgui.flag.ImGuiKey;
import imgui.flag.ImGuiMouseCursor;
import org.jspecify.annotations.Nullable;

import java.util.function.BiConsumer;
import java.util.function.DoubleConsumer;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.CAMERA_EDGE_HIT_PX;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_DELETE_CONFIRM;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_EVENT_CONTEXT;
import static com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots.buildForLayout;

/**
 * Track content area interaction handler: clip drag, event drag, camera clip edge resize,
 * marquee box selection, keyboard shortcuts, and content right-click context selection.
 */
final class TimelineContentInteraction {

	private @Nullable TimelineClipDragSession clipDragSession;
	private @Nullable TimelineEventDragSession eventDragSession;
	private @Nullable ImpactMarkerDragSession impactMarkerDragSession;
	private MusicalAnimationBarTrimHandler.@Nullable Session animationTrimSession;
	private TimelineCameraClipResizeHandler.@Nullable Session cameraResizeSession;

	void cancelLiveDocumentPreview(Timeline timeline, InteractionState interactionState) {
		if (interactionState != null
			&& interactionState.getMode() == InteractionMode.DRAG_IMPACT_MARKER
			&& impactMarkerDragSession != null) {
			ImpactMarkerDragHandler.revert(timeline, impactMarkerDragSession);
			ImpactMarkerDragHandler.clearPreview(interactionState);
			impactMarkerDragSession = null;
		}
		if (interactionState != null
			&& interactionState.getMode() == InteractionMode.RESIZE_ANIMATION_EVENT
			&& animationTrimSession != null) {
			MusicalAnimationBarTrimHandler.revert(timeline, animationTrimSession);
			animationTrimSession = null;
		}
		TimelineGestureLifecycle.cancelLiveDocumentPreview(
			timeline,
			interactionState,
			eventDragSession,
			clipDragSession,
			cameraResizeSession,
			() -> eventDragSession = null,
			() -> clipDragSession = null,
			() -> cameraResizeSession = null
		);
	}

	void finishOnMouseRelease(
		Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		TimelineViewState viewState,
		InteractionState interactionState,
		SelectionState selectionState,
		@Nullable SelectionBox selectionBox,
		TimelineLayout layout,
		@Nullable TimelineTrackListState trackListState,
		float mx,
		float my
	) {
		if (interactionState.getMode() == InteractionMode.RESIZE_CLIP) {
			TimelineDragCommitSupport.finishResizeClipDrag(
				timeline,
				timelineEditor,
				interactionState,
				mx,
				my,
				cameraResizeSession != null ? cameraResizeSession.undoSnapshot() : null,
				() -> cameraResizeSession = null
			);
		}
		if (interactionState.getMode() == InteractionMode.DRAG_CLIP && interactionState.getActiveClipId() != null) {
			TimelineClipDragCoordinator.finishOnMouseRelease(
				timeline, timelineEditor, clipDragSession, interactionState, selectionState, mx, my
			);
			clipDragSession = null;
		}
		if (interactionState.getMode() == InteractionMode.DRAG_EVENT && interactionState.getActiveEventId() != null) {
			TimelineEventDragHandler.finishOnMouseRelease(
				timeline, timelineEditor, eventDragSession, interactionState, selectionState, trackListState, mx, my
			);
			eventDragSession = null;
		}
		if (interactionState.getMode() == InteractionMode.DRAG_IMPACT_MARKER
			&& interactionState.getActiveEventId() != null) {
			ImpactMarkerDragHandler.finishOnMouseRelease(
				timeline, timelineEditor, impactMarkerDragSession, interactionState, trackListState, mx, my);
			impactMarkerDragSession = null;
		}
		if (interactionState.getMode() == InteractionMode.RESIZE_ANIMATION_EVENT
			&& interactionState.getActiveEventId() != null) {
			// BB-364: pass real track list so Locked re-check is not a no-op.
			MusicalAnimationBarTrimHandler.finishOnMouseRelease(
				timeline, timelineEditor, animationTrimSession, interactionState, trackListState, mx, my);
			animationTrimSession = null;
		}
		if (interactionState.getMode() == InteractionMode.BOX_SELECT
			&& selectionBox != null && selectionBox.isActive()) {
			TimelineBoxSelectHandler.applySelection(
				timeline, layout, viewState, trackListState, selectionBox, selectionState);
		}
		interactionState.setMode(InteractionMode.NONE);
		interactionState.clearActive();
		if (selectionBox != null) selectionBox.setActive(false);
	}

	boolean handleShortcutsAndWheel(
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		TimelineLayout layout,
		TimelineInteractionPopupState popupState,
		@Nullable TimelineToolbarState toolbarState,
		@Nullable InteractionState interactionState,
		float mx,
		float my,
		boolean alt,
		boolean allowKeyboard,
		boolean allowWheel,
		Runnable onCopy,
		Runnable onCut,
		DoubleConsumer onPasteAt,
		Runnable onDuplicate,
		Runnable onSplit,
		Runnable onTogglePlayback,
		DoubleConsumer onNudgePlayhead
	) {
		if (allowKeyboard && ImGui.getIO() != null && !ImGui.getIO().getWantTextInput()) {
			handleEditKeyboardShortcuts(
				timeline,
				viewState,
				selectionState,
				trackListState,
				layout,
				popupState,
				toolbarState,
				interactionState,
				mx,
				my,
				onCopy,
				onCut,
				onPasteAt,
				onDuplicate,
				onSplit,
				onTogglePlayback,
				onNudgePlayhead
			);
		}

		if (!allowWheel) {
			return false;
		}

		float wheel = ImGui.getIO().getMouseWheel();
		float wheelH = ImGui.getIO().getMouseWheelH();
		boolean overTime = layout.contentContains(mx, my) || layout.rulerContains(mx, my);
		boolean overTracks = layout.contentContains(mx, my) || layout.headerContains(mx, my);
		TimelineWheelArbitration.Action wheelAction = TimelineWheelArbitration.decide(
			ImGui.getIO().getKeyCtrl(), alt, ImGui.getIO().getKeyShift(), wheel, wheelH);
		switch (wheelAction) {
			case TIME_ZOOM -> {
				if (overTime) {
					PlayheadScrubInteraction.applyZoomWheel(viewState, layout, mx, wheel);
				}
				ImGui.getIO().setMouseWheel(0f);
			}
			case TRACK_HEIGHT -> {
				// Consume even at min/max and over group headers or gaps. Child uses NoScrollWithMouse.
				if (trackListState != null) {
					TimelineTrackHeightInteraction.adjust(trackListState, layout, my, wheel * 2f);
				}
				ImGui.getIO().setMouseWheel(0f);
			}
			case TIME_PAN -> {
				if (overTime) {
					float panWheel = wheelH != 0f ? wheelH : wheel;
					viewState.pan(panWheel * 48f);
				}
				ImGui.getIO().setMouseWheel(0f);
				ImGui.getIO().setMouseWheelH(0f);
			}
			case VERTICAL_SCROLL -> {
				// The track child owns this handler, including empty space under the last row.
				float delta = TimelineWheelArbitration.verticalScrollDelta(wheel, ImGui.getFontSize());
				ImGui.setScrollY(Math.max(0f, ImGui.getScrollY() - delta));
				ImGui.getIO().setMouseWheel(0f);
			}
			case NONE -> {
			}
		}
		if (trackListState != null && alt && ImGui.isMouseClicked(2) && overTracks) {
			TimelineTrackHeightInteraction.reset(trackListState, layout, my);
			return true;
		}
		return false;
	}

	private static void handleEditKeyboardShortcuts(
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		@Nullable TimelineTrackListState trackListState,
		TimelineLayout layout,
		TimelineInteractionPopupState popupState,
		@Nullable TimelineToolbarState toolbarState,
		@Nullable InteractionState interactionState,
		float mx,
		float my,
		Runnable onCopy,
		Runnable onCut,
		DoubleConsumer onPasteAt,
		Runnable onDuplicate,
		Runnable onSplit,
		Runnable onTogglePlayback,
		DoubleConsumer onNudgePlayhead
	) {
		if (BeatBlockShortcutHandler.isPressed(BeatBlockShortcutId.DELETE)
			&& TimelineInteractionDeleteSupport.hasDeletableSelection(timeline, selectionState, trackListState)) {
			ImGui.openPopup(POPUP_DELETE_CONFIRM);
		}
		if (BeatBlockShortcutHandler.isPressed(BeatBlockShortcutId.COPY)) {
			onCopy.run();
		}
		if (BeatBlockShortcutHandler.isPressed(BeatBlockShortcutId.CUT)) {
			onCut.run();
		}
		if (BeatBlockShortcutHandler.isPressed(BeatBlockShortcutId.PASTE)) {
			double anchor = popupState.contextTimeSeconds;
			if (layout.contentContains(mx, my)) {
				float localX = Math.max(0, Math.min(mx - layout.contentLeft, layout.contentWidth));
				anchor = viewState.screenToTime(localX);
			}
			onPasteAt.accept(anchor);
		}
		if (BeatBlockShortcutHandler.isPressed(BeatBlockShortcutId.DUPLICATE)) {
			onDuplicate.run();
		}
		if (BeatBlockShortcutHandler.isPressed(BeatBlockShortcutId.SPLIT)) {
			onSplit.run();
		}

		boolean recording = toolbarState != null && toolbarState.isRecordMode();
		if (!recording && ImGui.isKeyPressed(ImGuiKey.Space)) {
			onTogglePlayback.run();
		}

		boolean gestureBusy = interactionState != null && interactionState.getMode() != InteractionMode.NONE;
		if (!gestureBusy
			&& (ImGui.isKeyPressed(ImGuiKey.LeftArrow) || ImGui.isKeyPressed(ImGuiKey.RightArrow))) {
			boolean right = ImGui.isKeyPressed(ImGuiKey.RightArrow);
			boolean coarse = ImGui.getIO().getKeyShift();
			double step = TimelineSelectionNudge.stepSeconds(coarse, viewState);
			double delta = right ? step : -step;
			onNudgePlayhead.accept(delta);
		}
	}

	void updateHoverCursors(
		Timeline timeline,
		@Nullable TimelineTrackListState trackListState,
		@Nullable TimelineToolbarState toolbarState,
		InteractionState interactionState,
		TimelineViewState viewState,
		TimelineLayout layout,
		float mx,
		float my
	) {
		if (trackListState != null
			&& TimelineRulerHitTest.isMouseOverDivider(mx, my, layout)
			&& interactionState.getMode() == InteractionMode.NONE) {
			ImGui.setMouseCursor(ImGuiMouseCursor.ResizeEW);
		}
		PlayheadScrubInteraction.updateLoopHandleHoverCursor(toolbarState, interactionState, viewState, layout, mx, my);
		if (trackListState != null && layout.contentContains(mx, my)
			&& interactionState.getMode() == InteractionMode.NONE
			&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_CAMERA)) {
			int camRow = layout.findRowAtScreenY(my);
			if (camRow == TimelineTrackMeta.ROW_CAMERA && layout.isRowVisible(camRow)) {
				float rowSy = layout.getRowScreenY(camRow);
				float rowH = layout.getRowHeight(camRow);
				if (CameraTrackHitTest.hitClipEdge(timeline, mx, my, rowSy, rowH,
					layout.contentLeft, layout.contentWidth, viewState, CAMERA_EDGE_HIT_PX) != null) {
					ImGui.setMouseCursor(ImGuiMouseCursor.ResizeEW);
				}
			}
		}
	}

	void handleRightClickContext(
		Timeline timeline,
		TimelineViewState viewState,
		SelectionState selectionState,
		TimelineLayout layout,
		@Nullable TimelineTrackListState trackListState,
		TimelineInteractionPopupState popupState,
		float mx,
		float my
	) {
		boolean inContent = layout.contentContains(mx, my);
		boolean inTrackHeader = mx >= layout.trackHeaderLeft && mx < layout.contentLeft
			&& my >= layout.contentTop && my <= layout.contentTop + layout.contentHeight;
		if (!inContent && !inTrackHeader) {
			return;
		}
		popupState.contextTimeSeconds = inContent
			? viewState.screenToTime(Math.max(0, Math.min(mx - layout.contentLeft, layout.contentWidth)))
			: popupState.contextTimeSeconds;
		HitResult hit = inContent
			? TimelineContentHitTest.hitContentAtMouse(timeline, viewState, layout, trackListState, mx, my)
			: HitResult.empty();
		if (!inContent) {
			var visibleRow = layout.findVisibleRowAtScreenY(my);
			if (visibleRow != null && visibleRow.trackId() != null) {
				popupState.contextTrackId = visibleRow.trackId();
			} else {
				int headerRow = layout.findRowAtScreenY(my);
				if (TimelineTrackMeta.isBuildLayerSubRow(headerRow)) {
					popupState.contextTrackId = BuildLayerTrackSupport.trackIdForRow(timeline, headerRow);
				} else if (TimelineTrackMeta.isDynamicAnimationSubRow(headerRow)) {
					popupState.contextTrackId = com.beatblock.timeline.rendering.TimelineTrackRowBindings.trackIdForRow(
						headerRow,
						timeline,
						com.beatblock.timeline.rendering.TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(
							timeline));
				} else {
					popupState.contextTrackId = null;
				}
			}
			popupState.contextClipId = null;
		} else {
			popupState.contextTrackId = hit.getTrackId();
			popupState.contextClipId = hit.getClipId();
		}
		BeatBlockClient.LOGGER.debug(
			"[TimelineInteraction.handleMouse] Right-click detected: contextTrackId={}, contextClipId={}, hitTrackId={}, hitClipId={}, hitEventId={}",
			popupState.contextTrackId, popupState.contextClipId, hit.getTrackId(), hit.getClipId(), hit.getEventId()
		);
		if (Timeline.TRACK_ID_CAMERA.equals(hit.getTrackId())) {
			if (hit.getClipId() != null) {
				popupState.contextCameraShowPath.set(CameraPathMetadata.isPathVisible(timeline, hit.getClipId()));
			}
			if (hit.getEventId() != null) {
				popupState.contextEventId = hit.getEventId();
				selectionState.clearEvents();
				selectionState.selectEvent(hit.getEventId());
				if (hit.getClipId() != null) selectionState.selectClip(hit.getClipId());
			} else if (hit.getClipId() != null && !selectionState.isClipSelected(hit.getClipId())) {
				selectionState.clearEvents();
				selectionState.clearClips();
				selectionState.selectClip(hit.getClipId());
			}
		} else {
			if (hit.getClipId() != null && !selectionState.isClipSelected(hit.getClipId())) {
				selectionState.clearEvents();
				selectionState.clearClips();
				selectionState.selectClip(hit.getClipId());
			}
			if (hit.getEventId() != null) {
				popupState.contextEventId = hit.getEventId();
				if (!selectionState.isEventSelected(hit.getEventId())) {
					selectionState.selectEvent(hit.getEventId());
				}
				if (hit.getClipId() != null) selectionState.selectClip(hit.getClipId());
			}
		}
		ImGui.openPopup(POPUP_EVENT_CONTEXT);
	}

	void handleActiveDrag(
		Timeline timeline,
		TimelineViewState viewState,
		InteractionState interactionState,
		@Nullable TimelineClock clock,
		@Nullable SelectionBox selectionBox,
		@Nullable TimelineTrackListState trackListState,
		TimelineLayout layout,
		@Nullable TimelineToolbarState toolbarState,
		double duration,
		float mx,
		float my,
		BiConsumer<TimelineClock, Double> seeker
	) {
		InteractionMode mode = interactionState.getMode();
		if (mode == InteractionMode.SCRUB_TIME && clock != null) {
			PlayheadScrubInteraction.applyPlayheadScrub(viewState.screenToTime(mx - layout.contentLeft), duration, clock, seeker);
			return;
		}
		if (mode == InteractionMode.RESIZE_CLIP
			&& Timeline.TRACK_ID_CAMERA.equals(interactionState.getActiveTrackId())
			&& interactionState.getActiveClipId() != null
			&& cameraResizeSession != null) {
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_CAMERA)) return;
			TimelineCameraClipResizeHandler.applyDuringDrag(
				timeline, cameraResizeSession, interactionState, viewState, toolbarState, layout, mx
			);
			if (clock != null) seeker.accept(clock, clock.getCurrentTimeSeconds());
			return;
		}
		if (mode == InteractionMode.DRAG_CLIP
			&& interactionState.getActiveClipId() != null
			&& interactionState.getActiveTrackId() != null) {
			TimelineClipDragCoordinator.applyDuringDrag(
				timeline,
				clipDragSession,
				interactionState,
				viewState,
				layout,
				toolbarState,
				trackListState,
				mx,
				clock != null ? () -> seeker.accept(clock, clock.getCurrentTimeSeconds()) : null
			);
			return;
		}
		if (mode == InteractionMode.DRAG_EVENT) {
			TimelineEventDragHandler.applyDuringDrag(
				timeline, eventDragSession, interactionState, trackListState, viewState, layout, toolbarState, mx
			);
			return;
		}
		if (mode == InteractionMode.DRAG_IMPACT_MARKER) {
			ImpactMarkerDragHandler.applyDuringDrag(
				timeline, impactMarkerDragSession, viewState, layout, toolbarState, interactionState, mx);
			return;
		}
		if (mode == InteractionMode.RESIZE_ANIMATION_EVENT) {
			MusicalAnimationBarTrimHandler.applyDuringDrag(
				timeline, animationTrimSession, viewState, layout, toolbarState, interactionState, mx);
			return;
		}
		if (mode == InteractionMode.BOX_SELECT && selectionBox != null) {
			TimelineBoxSelectHandler.updateEnd(selectionBox, mx, my);
		}
	}

	void handleLeftClick(
		Timeline timeline,
		TimelineViewState viewState,
		InteractionState interactionState,
		SelectionState selectionState,
		@Nullable TimelineClock clock,
		@Nullable SelectionBox selectionBox,
		@Nullable TimelineTrackListState trackListState,
		TimelineLayout layout,
		double duration,
		float mx,
		float my,
		boolean ctrl,
		boolean shift,
		BiConsumer<TimelineClock, Double> seeker
	) {
		if (layout.contentContains(mx, my) && trackListState != null
			&& !TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, Timeline.TRACK_ID_CAMERA)) {
			TimelineCameraClipResizeHandler.Session session = TimelineCameraClipResizeHandler.tryBeginOnMouseClick(
				timeline, interactionState, layout, viewState, trackListState, mx, my
			);
			if (session != null) {
				cameraResizeSession = session;
				return;
			}
		}
		for (var slot : buildForLayout(timeline, layout)) {
			if (TimelineInteractiveTrackSlots.isTrackLocked(timeline, trackListState, slot.trackId())) {
				continue;
			}
			var geom = TimelineInteractiveTrackSlots.slotContentGeometry(layout, trackListState, slot);
			if (!geom.visible()) {
				continue;
			}
			float rowScreenY = geom.screenY();
			float rowH = geom.height();
			HitResult hit = HitTestSystem.hitTestTrackContent(
				timeline, slot.trackId(), mx, my,
				layout.contentLeft, rowScreenY, rowH, layout.contentWidth, viewState
			);
			if (hit.isEmpty()) continue;
			if (hit.getHitType() == HitType.CLIP && hit.getEventId() == null
				&& (Timeline.TRACK_ID_AUDIO.equals(hit.getTrackId())
				|| Timeline.TRACK_ID_CAMERA.equals(hit.getTrackId()))) {
				Track hitTrack = timeline.getTrack(hit.getTrackId());
				Clip hitClip = hitTrack != null ? hitTrack.getClip(hit.getClipId()) : null;
				if (hitClip != null) {
					clipDragSession = TimelineClipDragCoordinator.tryBeginFromClipHit(
						timeline, hit, hitClip, interactionState, viewState, layout, mx, my
					);
					if (clipDragSession != null) {
						if (!ctrl) selectionState.clearClips();
						selectionState.selectClip(hit.getClipId());
					}
				}
				return;
			}
			if (hit.getHitType() == HitType.ANIMATION_TRIM_LEFT
				|| hit.getHitType() == HitType.ANIMATION_TRIM_RIGHT) {
				if (selectionState != null) {
					TimelineEventSelectionHandler.applyClickSelection(timeline, selectionState, hit, ctrl, shift);
				}
				animationTrimSession = MusicalAnimationBarTrimHandler.tryBeginFromHit(
					timeline, hit, interactionState, trackListState, mx, my);
				return;
			}
			if (hit.getHitType() == HitType.IMPACT_MARKER) {
				if (selectionState != null) {
					TimelineEventSelectionHandler.applyClickSelection(timeline, selectionState, hit, ctrl, shift);
				}
				impactMarkerDragSession = ImpactMarkerDragHandler.tryBeginFromHit(
					timeline, hit, interactionState, trackListState, mx, my);
				return;
			}
			if (hit.getHitType() == HitType.EVENT || hit.getHitType() == HitType.CLIP) {
				eventDragSession = TimelineEventDragHandler.tryBeginFromHit(
					timeline, hit, interactionState, selectionState, trackListState, mx, my, ctrl, shift
				);
				return;
			}
		}
		if (TimelineRulerHitTest.isMouseOverPlayhead(mx, my, layout, viewState, clock)) {
			double t = viewState.screenToTime(mx - layout.contentLeft);
			interactionState.setMode(InteractionMode.SCRUB_TIME);
			interactionState.setMouseStart(mx, my);
			PlayheadScrubInteraction.applyPlayheadScrub(t, duration, clock, seeker);
			return;
		}
		if (!layout.contentContains(mx, my)) {
			return;
		}
		TimelineBoxSelectHandler.begin(selectionState, selectionBox, interactionState, mx, my, ctrl);
	}
}
