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
		if (!DynamicAnimationTrackSupport.canCreateMore(timeline)) {
			ImGui.beginDisabled();
		}
		if (ImGui.button(BBTexts.get("beatblock.timeline.add_animation_track") + "##eeAddAnimTrack")) {
			editor.getCommandManager().execute(new CreateAnimationTrackCommand(timeline));
		}
		if (!DynamicAnimationTrackSupport.canCreateMore(timeline)) {
			ImGui.endDisabled();
		}
		if (DynamicAnimationTrackSupport.canCreateMore(timeline) && ImGui.isItemHovered()) {
			ImGui.setTooltip(BBTexts.get("beatblock.timeline.add_animation_track.tooltip"));
		}
	}
}