package com.beatblock.ui.properties.editors;

import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.editing.MotionQualityEventParamsEditor;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import imgui.type.ImInt;

/**
 * RhythmDrop / Pulse motion quality params (AE.1.3 Phase E).
 */
public final class MotionQualitySection implements EventPropertySection {

	private static final String[] PULSE_STYLE_LABELS = {
		PulseMotionStyle.SOFT.name(),
		PulseMotionStyle.PUNCH.name(),
		PulseMotionStyle.ELASTIC.name()
	};

	@Override
	public Tab tab() {
		return Tab.BASIC;
	}

	@Override
	public int order() {
		return 25;
	}

	@Override
	public boolean supports(EventEditContext context) {
		return MotionQualityEventParamsEditor.supports(context.selectedAnimationId());
	}

	@Override
	public void render(EventEditContext context) {
		AnimationPropertyEditor host = context.editorHost();
		String animationId = context.selectedAnimationId();
		ImGui.spacing();
		ImGui.textDisabled(BBTexts.get("beatblock.event.motion_quality"));

		if ("RhythmDrop".equals(animationId)) {
			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.drop_height") + "##dropHeight", host.dropHeightBuffer);
			host.trackLivePreviewEdit();

			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.drop_bounce") + "##dropBounce", host.dropBounceBuffer);
			host.trackLivePreviewEdit();

			if (ImGui.collapsingHeader(BBTexts.get("beatblock.event.motion_advanced") + "##dropMotion")) {
				ImGui.setNextItemWidth(-1f);
				ImGui.inputText(BBTexts.get("beatblock.event.drop_damping") + "##dropDamping", host.dropDampingBuffer);
				host.trackLivePreviewEdit();

				ImGui.setNextItemWidth(-1f);
				ImGui.inputText(
					BBTexts.get("beatblock.event.drop_compression") + "##dropCompression",
					host.dropCompressionBuffer);
				host.trackLivePreviewEdit();
			}
		} else if ("Pulse".equals(animationId)) {
			ImInt styleIndex = host.pulseStyleIndex;
			ImGui.setNextItemWidth(-1f);
			if (ImGui.combo(BBTexts.get("beatblock.event.pulse_style") + "##pulseStyle", styleIndex, PULSE_STYLE_LABELS)) {
				host.trackLivePreviewEdit();
			}
		}

		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(BBTexts.get("beatblock.event.motion_energy") + "##motionEnergy", host.motionEnergyBuffer);
		host.trackLivePreviewEdit();
	}

	static int pulseStyleIndex(String raw) {
		try {
			PulseMotionStyle style = PulseMotionStyle.valueOf(raw.trim().toUpperCase());
			return switch (style) {
				case SOFT -> 0;
				case PUNCH -> 1;
				case ELASTIC -> 2;
			};
		} catch (Exception ignored) {
			return 1;
		}
	}

	static String pulseStyleValue(int index) {
		return switch (Math.max(0, Math.min(2, index))) {
			case 0 -> PulseMotionStyle.SOFT.name();
			case 2 -> PulseMotionStyle.ELASTIC.name();
			default -> PulseMotionStyle.PUNCH.name();
		};
	}
}
