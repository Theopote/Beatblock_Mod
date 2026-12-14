package com.beatblock.ui.properties.editors;

import com.beatblock.timeline.editing.ImpactAnchorEventParamsEditor;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;

/**
 * Start time, duration, energy, energy threshold.
 * BB-361: Musical mode shows Start / Total Duration as read-only derived values.
 */
public final class EventTimingSection implements EventPropertySection {

	@Override
	public Tab tab() {
		return Tab.BASIC;
	}

	@Override
	public int order() {
		return 10;
	}

	@Override
	public boolean supports(EventEditContext context) {
		return true;
	}

	@Override
	public void render(EventEditContext context) {
		AnimationPropertyEditor host = context.editorHost();
		ImGui.text(BBTexts.get("beatblock.event.timing"));

		boolean musicalImpact = ImpactAnchorEventParamsEditor.supports(context.selectedAnimationId())
			&& ImpactAnchorSection.modeFromIndex(host.impactModeIndex.get()) == ImpactAnchorMode.MUSICAL_IMPACT;

		if (musicalImpact) {
			ImGui.beginDisabled();
			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.start_time") + "##eventTime", host.timeBuffer);
			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.duration") + "##eventDuration", host.durationBuffer);
			ImGui.endDisabled();
			ImGui.textDisabled(BBTexts.get("beatblock.event.timing.musical_derived_hint"));
		} else {
			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.start_time") + "##eventTime", host.timeBuffer);
			host.trackLivePreviewEdit();
			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.duration") + "##eventDuration", host.durationBuffer);
			host.trackLivePreviewEdit();
		}

		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(BBTexts.get("beatblock.event.energy") + "##eventEnergy", host.energyBuffer);
		host.trackLivePreviewEdit();
		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(BBTexts.get("beatblock.event.energy_threshold") + "##eventEnergyThreshold", host.energyThresholdBuffer);
		host.trackLivePreviewEdit();
	}
}
