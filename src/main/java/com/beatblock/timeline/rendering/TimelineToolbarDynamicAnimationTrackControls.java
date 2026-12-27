package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.track.CreateAnimationTrackCommand;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;

/** EE.1: minimal entry to add document-backed animation tracks (non-Creator editor). */
final class TimelineToolbarDynamicAnimationTrackControls {

	void render(TimelineEditor editor) {
		if (editor == null) {
			return;
		}
		var timeline = editor.getTimeline();
		// Keep the menu accessible at the limit so it can explain why Add is disabled.
		if (ImGui.button(BBTexts.get("beatblock.timeline.track_menu") + "##eeTrackMenu")) {
			ImGui.openPopup("##eeAnimationTrackMenu");
		}
		if (ImGui.isItemHovered()) {
			ImGui.setTooltip(BBTexts.get("beatblock.timeline.track_menu.tooltip"));
		}
		if (ImGui.beginPopup("##eeAnimationTrackMenu")) {
			boolean canAdd = DynamicAnimationTrackSupport.canCreateMore(timeline);
			if (!canAdd) {
				ImGui.beginDisabled();
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.timeline.add_animation_track"))) {
				editor.getCommandManager().execute(new CreateAnimationTrackCommand(timeline));
			}
			if (!canAdd) {
				ImGui.endDisabled();
				ImGui.textDisabled(BBTexts.get("beatblock.timeline.add_animation_track.limit",
					DynamicAnimationTrackSupport.MAX_TRACKS));
			}
			ImGui.endPopup();
		}
	}
}