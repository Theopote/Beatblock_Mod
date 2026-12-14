package com.beatblock.ui.properties.editors;

import com.beatblock.timeline.editing.ImpactAnchorEventParamsEditor;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import imgui.type.ImInt;

/**
 * Musical Impact Anchor properties for Pulse / RhythmDrop (AE.1.3 Phase B).
 */
public final class ImpactAnchorSection implements EventPropertySection {

	private static final String[] MODE_LABELS = {
		"Legacy Start",
		"Musical Impact"
	};

	@Override
	public Tab tab() {
		return Tab.BASIC;
	}

	@Override
	public int order() {
		return 20;
	}

	@Override
	public boolean supports(EventEditContext context) {
		return ImpactAnchorEventParamsEditor.supports(context.selectedAnimationId());
	}

	@Override
	public void render(EventEditContext context) {
		AnimationPropertyEditor host = context.editorHost();
		ImGui.spacing();
		ImGui.textDisabled(BBTexts.get("beatblock.event.impact_anchor"));

		ImInt modeIndex = host.impactModeIndex;
		ImGui.setNextItemWidth(-1f);
		if (ImGui.combo("##impactAnchorMode", modeIndex, MODE_LABELS)) {
			host.trackLivePreviewEdit();
		}
		boolean musical = modeIndex.get() == 1;
		if (!musical) {
			ImGui.textWrapped(BBTexts.get("beatblock.event.impact_anchor.legacy_hint"));
			return;
		}

		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(BBTexts.get("beatblock.event.impact_time") + "##impactTime", host.impactTimeBuffer);
		host.trackLivePreviewEdit();

		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(
			BBTexts.get("beatblock.event.anticipation") + "##impactAnticipation",
			host.impactAnticipationBuffer);
		host.trackLivePreviewEdit();

		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(BBTexts.get("beatblock.event.release") + "##impactRelease", host.impactReleaseBuffer);
		host.trackLivePreviewEdit();

		ImGui.textWrapped(BBTexts.get("beatblock.event.impact_anchor.musical_hint"));
	}

	static ImpactAnchorMode modeFromIndex(int index) {
		return index == 1 ? ImpactAnchorMode.MUSICAL_IMPACT : ImpactAnchorMode.LEGACY_START;
	}

	static int indexFromModeRaw(String modeRaw) {
		return ImpactAnchorEventParamsEditor.parseMode(modeRaw) == ImpactAnchorMode.MUSICAL_IMPACT ? 1 : 0;
	}
}
