package com.beatblock.timeline.interaction;

/**
 * One wheel sample produces one timeline operation.
 * Priority when modifiers overlap: Ctrl, then Alt, then Shift / horizontal wheel, then plain vertical scroll.
 */
public final class TimelineWheelArbitration {

	/** Matches ImGui's default wheel step of {@code fontSize * 5}. */
	public static final float VERTICAL_SCROLL_FONT_STEPS = 5f;

	public enum Action {
		NONE,
		VERTICAL_SCROLL,
		TRACK_HEIGHT,
		TIME_ZOOM,
		TIME_PAN
	}

	private TimelineWheelArbitration() {}

	public static Action decide(boolean ctrl, boolean alt, boolean shift, float wheel, float wheelH) {
		boolean vertical = wheel != 0f;
		boolean horizontal = wheelH != 0f;
		if (!vertical && !horizontal) {
			return Action.NONE;
		}
		if (ctrl && vertical) {
			return Action.TIME_ZOOM;
		}
		if (alt && vertical) {
			return Action.TRACK_HEIGHT;
		}
		if ((shift && vertical) || horizontal) {
			return Action.TIME_PAN;
		}
		if (vertical) {
			return Action.VERTICAL_SCROLL;
		}
		return Action.NONE;
	}

	public static float verticalScrollDelta(float wheel, float fontSize) {
		float size = fontSize > 0f ? fontSize : 13f;
		return wheel * size * VERTICAL_SCROLL_FONT_STEPS;
	}
}
