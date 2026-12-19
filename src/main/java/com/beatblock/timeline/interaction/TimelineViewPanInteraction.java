package com.beatblock.timeline.interaction;

import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.rendering.TimelineLayout;
import imgui.ImGui;
import imgui.flag.ImGuiMouseCursor;

/**
 * Middle-button drag pans the time view ({@link InteractionMode#PAN_VIEW}).
 * Only updates {@link TimelineViewState#viewStartTimeSeconds}; track headers stay fixed.
 * Alt+middle remains owned by {@link TimelineTrackHeightInteraction} height reset.
 */
final class TimelineViewPanInteraction {

	private TimelineViewPanInteraction() {}

	static boolean isOverPanArea(TimelineLayout layout, float mx, float my) {
		return layout != null && (layout.contentContains(mx, my) || layout.rulerContains(mx, my));
	}

	/**
	 * Begin pan on middle-click when Alt is not held and no other gesture is active.
	 *
	 * @return true if pan started
	 */
	static boolean tryBegin(
		InteractionState interactionState,
		TimelineLayout layout,
		float mx,
		float my,
		boolean alt
	) {
		if (interactionState == null || layout == null || alt) {
			return false;
		}
		if (interactionState.getMode() != InteractionMode.NONE) {
			return false;
		}
		if (!isOverPanArea(layout, mx, my)) {
			return false;
		}
		interactionState.setMode(InteractionMode.PAN_VIEW);
		interactionState.setMouseStart(mx, my);
		ImGui.setMouseCursor(ImGuiMouseCursor.Hand);
		return true;
	}

	/**
	 * Continue or finish an active middle-button pan.
	 * Keeps running even if the pointer leaves the hovered child window.
	 *
	 * @return true if this frame owned input (caller should return)
	 */
	static boolean handleActive(TimelineViewState viewState, InteractionState interactionState, float mx) {
		if (interactionState == null || interactionState.getMode() != InteractionMode.PAN_VIEW) {
			return false;
		}
		if (ImGui.isMouseReleased(2) || !ImGui.isMouseDown(2)) {
			finish(interactionState);
			return true;
		}
		applyDuringDrag(viewState, interactionState, mx);
		ImGui.setMouseCursor(ImGuiMouseCursor.Hand);
		return true;
	}

	/** Apply horizontal mouse delta to the time view; keeps duration/zoom unchanged. */
	static void applyDuringDrag(TimelineViewState viewState, InteractionState interactionState, float mx) {
		if (viewState == null || interactionState == null
			|| interactionState.getMode() != InteractionMode.PAN_VIEW) {
			return;
		}
		float dx = mx - interactionState.getMouseStartX();
		if (dx == 0f) {
			return;
		}
		viewState.pan(dx);
		interactionState.setMouseStart(mx, interactionState.getMouseStartY());
	}

	static void finish(InteractionState interactionState) {
		if (interactionState == null || interactionState.getMode() != InteractionMode.PAN_VIEW) {
			return;
		}
		interactionState.setMode(InteractionMode.NONE);
		interactionState.clearActive();
	}
}
