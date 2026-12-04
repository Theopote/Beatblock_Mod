package com.beatblock.timeline.interaction;

import com.beatblock.timeline.MarkerEditPolicy;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.command.MoveMarkerCommand;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import imgui.ImGui;
import imgui.flag.ImGuiKey;
import imgui.flag.ImGuiMouseCursor;
import org.jspecify.annotations.Nullable;

import java.util.function.BiConsumer;

import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_MARKER_CONTEXT;
import static com.beatblock.timeline.interaction.TimelineInteractionConstants.POPUP_MARKER_CREATE;

/**
 * Ruler & playhead interaction handler: playhead scrubbing, loop in/out handles,
 * marker drag/create/context, and Ctrl+wheel timeline zoom.
 */
final class PlayheadScrubInteraction {

	private PlayheadScrubInteraction() {}

	/**
	 * Handles active ruler-level drag modes ({@code LOOP_IN_DRAG}, {@code LOOP_OUT_DRAG}, {@code MARKER_DRAG}).
	 *
	 * @return {@code true} if an active ruler drag consumed the frame
	 */
	static boolean handleActiveRulerDrag(
		Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		TimelineViewState viewState,
		InteractionState interactionState,
		@Nullable TimelineToolbarState toolbarState,
		@Nullable TimelineClock clock,
		TimelineLayout layout,
		double duration,
		float mx,
		Runnable onCancelLivePreview,
		BiConsumer<TimelineClock, Double> seeker
	) {
		InteractionMode mode = interactionState.getMode();
		if (toolbarState != null && mode == InteractionMode.LOOP_IN_DRAG) {
			double t = viewState.screenToTime(mx - layout.contentLeft);
			applyLoopInDrag(t, duration, toolbarState, clock, ImGui.isMouseReleased(0), interactionState, seeker);
			return true;
		}
		if (mode == InteractionMode.MARKER_DRAG) {
			updateMarkerDrag(
				timeline,
				timelineEditor,
				viewState,
				interactionState,
				toolbarState,
				clock,
				layout,
				duration,
				mx,
				ImGui.isKeyPressed(ImGuiKey.Escape) || (!ImGui.isMouseDown(0) && !ImGui.isMouseReleased(0)),
				ImGui.isMouseReleased(0),
				onCancelLivePreview,
				seeker
			);
			return true;
		}
		if (toolbarState != null && mode == InteractionMode.LOOP_OUT_DRAG) {
			double t = viewState.screenToTime(mx - layout.contentLeft);
			applyLoopOutDrag(t, duration, toolbarState, clock, ImGui.isMouseReleased(0), interactionState, seeker);
			return true;
		}
		return false;
	}

	static void applyLoopInDrag(
		double rawTimeSeconds,
		double duration,
		TimelineToolbarState toolbarState,
		@Nullable TimelineClock clock,
		boolean mouseReleased,
		InteractionState interactionState,
		BiConsumer<TimelineClock, Double> seeker
	) {
		double t = Math.max(0, Math.min(rawTimeSeconds, duration));
		toolbarState.setLoopInSeconds(t);
		if (toolbarState.getLoopOutSeconds() > 0 && toolbarState.getLoopOutSeconds() <= t) {
			toolbarState.setLoopOutSeconds(t + 0.1);
		}
		if (clock != null) seeker.accept(clock, t);
		if (mouseReleased) {
			interactionState.setMode(InteractionMode.NONE);
		}
	}

	static void applyLoopOutDrag(
		double rawTimeSeconds,
		double duration,
		TimelineToolbarState toolbarState,
		@Nullable TimelineClock clock,
		boolean mouseReleased,
		InteractionState interactionState,
		BiConsumer<TimelineClock, Double> seeker
	) {
		double t = Math.max(0, Math.min(rawTimeSeconds, duration));
		double loopIn = toolbarState.getLoopInSeconds();
		toolbarState.setLoopOutSeconds(Math.max(t, loopIn + 0.1));
		if (clock != null) seeker.accept(clock, toolbarState.getLoopOutSeconds());
		if (mouseReleased) {
			interactionState.setMode(InteractionMode.NONE);
		}
	}

	static void applyPlayheadScrub(
		double rawTimeSeconds,
		double duration,
		@Nullable TimelineClock clock,
		BiConsumer<TimelineClock, Double> seeker
	) {
		if (clock != null) {
			seeker.accept(clock, Math.max(0, Math.min(rawTimeSeconds, duration)));
		}
	}

	static void applyZoomWheel(TimelineViewState viewState, TimelineLayout layout, float mx, float wheel) {
		float anchorX = mx - layout.contentLeft;
		anchorX = Math.max(0, Math.min(anchorX, layout.contentWidth));
		double anchorTime = viewState.screenToTime(anchorX);
		float zoomFactor = (float) Math.pow(1.15, wheel);
		float newZoom = viewState.getZoom() * zoomFactor;
		viewState.zoomAt(anchorTime, anchorX, newZoom);
		if (layout.contentWidth > 0) {
			viewState.setViewEndTimeSeconds(viewState.screenToTime(layout.contentWidth));
		}
	}

	static void updateLoopHandleHoverCursor(
		@Nullable TimelineToolbarState toolbarState,
		InteractionState interactionState,
		TimelineViewState viewState,
		TimelineLayout layout,
		float mx,
		float my
	) {
		if (toolbarState != null && layout.rulerContains(mx, my) && interactionState.getMode() == InteractionMode.NONE) {
			if (TimelineRulerHitTest.isMouseOverLoopInHandle(mx, my, layout, viewState, toolbarState)
				|| TimelineRulerHitTest.isMouseOverLoopOutHandle(mx, my, layout, viewState, toolbarState)) {
				ImGui.setMouseCursor(ImGuiMouseCursor.ResizeEW);
			}
		}
	}

	static boolean handleAltLoopOutRightClick(
		boolean alt,
		@Nullable TimelineToolbarState toolbarState,
		TimelineViewState viewState,
		TimelineLayout layout,
		double duration,
		float mx,
		float my
	) {
		if (alt && toolbarState != null && layout.rulerContains(mx, my) && ImGui.isMouseClicked(1)) {
			double t = Math.max(0, Math.min(viewState.screenToTime(mx - layout.contentLeft), duration));
			double loopIn = toolbarState.getLoopInSeconds();
			toolbarState.setLoopOutSeconds(Math.max(t, loopIn + 0.1));
			return true;
		}
		return false;
	}

	static boolean handleRulerDoubleClickAddMarker(
		boolean alt,
		Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		@Nullable TimelineToolbarState toolbarState,
		TimelineViewState viewState,
		@Nullable TimelineClock clock,
		TimelineLayout layout,
		double duration,
		float mx,
		float my,
		BiConsumer<TimelineClock, Double> seeker
	) {
		if (!alt && ImGui.isMouseDoubleClicked(0) && layout.rulerContains(mx, my)) {
			boolean overLoopHandle = toolbarState != null
				&& (TimelineRulerHitTest.isMouseOverLoopInHandle(mx, my, layout, viewState, toolbarState)
					|| TimelineRulerHitTest.isMouseOverLoopOutHandle(mx, my, layout, viewState, toolbarState));
			int markerIndex = TimelineRulerHitTest.findMarkerIndexAtMouse(timeline, viewState, layout, mx, my);
			if (!overLoopHandle && markerIndex < 0) {
				double t = Math.max(0, Math.min(viewState.screenToTime(mx - layout.contentLeft), duration));
				TimelineRulerHitTest.addMarkerAtTime(timeline, timelineEditor, t);
				if (clock != null) seeker.accept(clock, t);
				return true;
			}
		}
		return false;
	}

	static void openMarkerContextOrCreatePopup(
		Timeline timeline,
		TimelineViewState viewState,
		TimelineLayout layout,
		TimelineInteractionPopupState popupState,
		double duration,
		float mx,
		float my,
		@Nullable Runnable onNoMarkerHit
	) {
		int markerIndex = TimelineRulerHitTest.findMarkerIndexAtMouse(timeline, viewState, layout, mx, my);
		if (markerIndex >= 0) {
			TimelineMarker marker = timeline.getMarkers().get(markerIndex);
			popupState.contextMarkerId = marker.getId();
			popupState.markerNameBuffer.set(marker.getName());
			ImGui.openPopup(POPUP_MARKER_CONTEXT);
			return;
		}
		if (onNoMarkerHit != null) {
			onNoMarkerHit.run();
			return;
		}
		double t = Math.max(0, Math.min(viewState.screenToTime(mx - layout.contentLeft), duration));
		popupState.contextMarkerId = null;
		popupState.contextTimeSeconds = t;
		ImGui.openPopup(POPUP_MARKER_CREATE);
	}

	/**
	 * Handles left-click on ruler for loop handles, marker drag, Alt+click Loop In, or playhead scrub.
	 *
	 * @return {@code true} if handled (note: callers may check section hits before calling scrub fallback)
	 */
	static boolean handleRulerLoopOrMarkerLeftClick(
		boolean alt,
		Timeline timeline,
		@Nullable TimelineToolbarState toolbarState,
		TimelineViewState viewState,
		InteractionState interactionState,
		@Nullable TimelineClock clock,
		TimelineLayout layout,
		float mx,
		float my,
		BiConsumer<TimelineClock, Double> seeker
	) {
		if (toolbarState != null && TimelineRulerHitTest.isMouseOverLoopInHandle(mx, my, layout, viewState, toolbarState)) {
			interactionState.setMode(InteractionMode.LOOP_IN_DRAG);
			interactionState.setMouseStart(mx, my);
			return true;
		}
		if (toolbarState != null && TimelineRulerHitTest.isMouseOverLoopOutHandle(mx, my, layout, viewState, toolbarState)) {
			interactionState.setMode(InteractionMode.LOOP_OUT_DRAG);
			interactionState.setMouseStart(mx, my);
			return true;
		}
		int markerIndex = TimelineRulerHitTest.findMarkerIndexAtMouse(timeline, viewState, layout, mx, my);
		if (!alt && markerIndex >= 0 && clock != null) {
			TimelineMarker marker = timeline.getMarkers().get(markerIndex);
			seeker.accept(clock, marker.getTimeSeconds());
			beginMarkerDrag(interactionState, marker, mx, my);
			return true;
		}
		return false;
	}

	static void beginLoopInOrScrubOnRulerClick(
		boolean alt,
		@Nullable TimelineToolbarState toolbarState,
		TimelineViewState viewState,
		InteractionState interactionState,
		@Nullable TimelineClock clock,
		TimelineLayout layout,
		double duration,
		float mx,
		float my,
		BiConsumer<TimelineClock, Double> seeker
	) {
		if (alt && toolbarState != null) {
			double t = Math.max(0, Math.min(viewState.screenToTime(mx - layout.contentLeft), duration));
			toolbarState.setLoopInSeconds(t);
			if (toolbarState.getLoopOutSeconds() > 0 && toolbarState.getLoopOutSeconds() <= t) {
				toolbarState.setLoopOutSeconds(t + 0.1);
			}
			return;
		}
		double t = viewState.screenToTime(mx - layout.contentLeft);
		interactionState.setMode(InteractionMode.SCRUB_TIME);
		interactionState.setMouseStart(mx, my);
		applyPlayheadScrub(t, duration, clock, seeker);
	}

	static void beginMarkerDrag(InteractionState interactionState, TimelineMarker marker, float mx, float my) {
		if (interactionState == null || marker == null) return;
		if (MarkerEditPolicy.isLocked(marker)) {
			return;
		}
		interactionState.setMode(InteractionMode.MARKER_DRAG);
		interactionState.setMouseStart(mx, my);
		interactionState.setActiveMarkerId(marker.getId());
		interactionState.setMarkerDragBefore(marker);
		interactionState.setMarkerDragStartTimeSeconds(marker.getTimeSeconds());
		interactionState.setMarkerDragName(marker.getName());
	}

	static void updateMarkerDrag(
		Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		TimelineViewState viewState,
		InteractionState interactionState,
		@Nullable TimelineToolbarState toolbarState,
		@Nullable TimelineClock clock,
		TimelineLayout layout,
		double duration,
		float mx,
		boolean cancelRequested,
		boolean mouseReleased,
		Runnable onCancel,
		BiConsumer<TimelineClock, Double> seeker
	) {
		if (cancelRequested) {
			onCancel.run();
			return;
		}
		String markerId = interactionState.getActiveMarkerId();
		int markerIndex = timeline.findMarkerIndexById(markerId);
		double rawT = viewState.screenToTime(mx - layout.contentLeft);
		double t = DragController.computeMarkerDragTime(
			rawT,
			markerId,
			duration,
			timeline,
			toolbarState,
			viewState,
			interactionState
		);
		if (Double.isNaN(t)) {
			t = Math.max(0, Math.min(rawT, duration));
		}
		TimelineMarker before = interactionState.getMarkerDragBefore();
		if (markerIndex >= 0) {
			timeline.updateMarkerTimeLive(markerId, t);
			if (clock != null) seeker.accept(clock, t);
		}
		if (mouseReleased) {
			double oldT = interactionState.getMarkerDragStartTimeSeconds();
			if (markerId != null && Math.abs(t - oldT) > 1e-6 && timelineEditor != null && before != null) {
				MoveMarkerCommand command = new MoveMarkerCommand(timeline, before, t);
				timelineEditor.getCommandManager().execute(command);
				if (command.wasApplied()) {
					TimelineDocumentChangeNotifier.notifyDocumentEdited();
				} else {
					timeline.replaceMarker(before);
				}
			} else if (before != null && markerIndex >= 0) {
				timeline.replaceMarker(before);
			}
			interactionState.setMode(InteractionMode.NONE);
			interactionState.clearActive();
		}
	}
}
