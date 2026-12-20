package com.beatblock.timeline.editing;

import com.beatblock.ui.i18n.BBTexts;
import org.jspecify.annotations.Nullable;

/**
 * Maps internal split refuse tokens to short UI strings (EE-307).
 */
public final class SplitRefuseMessages {

	private SplitRefuseMessages() {}

	public static String localize(@Nullable String reason) {
		if (reason == null || reason.isBlank()) {
			return BBTexts.get("beatblock.message.split_unavailable");
		}
		if ("track_locked".equals(reason)) {
			return BBTexts.get("beatblock.timeline.interaction.track_locked");
		}
		if (reason.startsWith("unsupported camera segment kind")) {
			return BBTexts.get("beatblock.message.split_camera_unsupported");
		}
		if (reason.contains("non-LINEAR ease")) {
			return BBTexts.get("beatblock.message.split_camera_ease");
		}
		if (reason.contains("no path keyframes")) {
			return BBTexts.get("beatblock.message.split_camera_unsupported");
		}
		if (reason.contains("single-owned animation")
			|| reason.contains("without animation events")) {
			return BBTexts.get("beatblock.message.split_animation_unsupported");
		}
		if (reason.contains("minimum") || reason.contains("shorter")) {
			return BBTexts.get("beatblock.message.split_too_short");
		}
		return BBTexts.get("beatblock.message.split_unavailable");
	}
}
