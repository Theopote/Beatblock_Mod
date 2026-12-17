package com.beatblock.ui.properties.editors;

import com.beatblock.automap.spatial.SpatialMotionPresets;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.util.UiNumberFormatter;
import imgui.ImGui;

import java.util.Map;

/**
 * AE.3.4: apply one of eight honest spatial motion presets into form buffers.
 */
public final class SpatialPresetSection implements EventPropertySection {

	@Override
	public Tab tab() {
		return Tab.SPATIAL;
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
		ImGui.text(BBTexts.get("beatblock.event.spatial.preset"));
		int i = 0;
		for (SpatialMotionPresets preset : SpatialMotionPresets.values()) {
			if (i > 0 && (i % 2) == 0) {
				// two buttons per row
			} else if (i > 0) {
				ImGui.sameLine();
			}
			String label = BBTexts.get(preset.labelKey()) + "##spatialPreset" + preset.name();
			if (ImGui.button(label)) {
				applyPreset(context, host, preset);
				host.validationError = null;
			}
			i++;
		}
	}

	private static void applyPreset(
		EventEditContext context,
		AnimationPropertyEditor host,
		SpatialMotionPresets preset
	) {
		SpatialParams spatial = preset.spatial();
		context.inheritGroupSpatial.set(spatial.inheritGroupSpatial());
		context.spatialReverse.set(spatial.reverse());
		int modeIndex = AnimationPropertyEditor.indexOfValue(
			AnimationPropertyEditor.SPATIAL_MODE_VALUES, spatial.mode().name());
		context.spatialModeIndex.set(Math.max(0, modeIndex));
		int alignIndex = AnimationPropertyEditor.indexOfValue(
			AnimationPropertyEditor.IMPACT_ALIGN_VALUES, spatial.impactAlign().name());
		context.impactAlignIndex.set(Math.max(0, alignIndex));
		if (spatial.hasExplicitDelay()) {
			host.spatialDelayBuffer.set(UiNumberFormatter.format(spatial.sequentialDelaySeconds()));
		} else {
			host.spatialDelayBuffer.set("");
		}
		if (spatial.hasExplicitSpan()) {
			host.propagationSpanBuffer.set(UiNumberFormatter.format(spatial.propagationSpanSeconds()));
		} else {
			host.propagationSpanBuffer.set("");
		}
		int animIndex = AnimationPropertyEditor.indexOfOption(
			context.animationOptions(), preset.animationTypeId());
		if (animIndex >= 0) {
			context.animationIndex.set(animIndex);
		}

		Map<String, Object> extra = preset.extraParams();
		Object pulse = extra.get(PulseMotionStyle.KEY);
		if (pulse != null) {
			host.pulseStyleIndex.set(MotionQualitySection.pulseStyleIndex(String.valueOf(pulse)));
		}
		if (preset.impactMode() == ImpactAnchorMode.MUSICAL_IMPACT) {
			host.impactModeIndex.set(1);
			if (preset.anticipationSeconds() > 0.0) {
				host.impactAnticipationBuffer.set(UiNumberFormatter.format(preset.anticipationSeconds()));
			}
		} else {
			host.impactModeIndex.set(0);
		}
	}
}
