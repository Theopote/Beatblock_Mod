package com.beatblock.ui.properties.editors;

import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.influence.WeightedDropMotion;
import com.beatblock.timeline.editing.MotionQualityEventParamsEditor;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.util.UiNumberFormatter;
import imgui.ImGui;
import imgui.type.ImInt;

/**
 * RhythmDrop / Pulse motion quality — Musical mode only (BB-355).
 * Height uses {@code meteorHeight} SoT; Energy lives in Event Timing (0–1).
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
		if (!MotionQualityEventParamsEditor.supports(context.selectedAnimationId())) {
			return false;
		}
		return ImpactAnchorSection.modeFromIndex(context.editorHost().impactModeIndex.get())
			== ImpactAnchorMode.MUSICAL_IMPACT;
	}

	@Override
	public void render(EventEditContext context) {
		AnimationPropertyEditor host = context.editorHost();
		String animationId = context.selectedAnimationId();
		ImGui.spacing();
		ImGui.textDisabled(BBTexts.get("beatblock.event.motion_quality"));

		if ("RhythmDrop".equals(animationId)) {
			sliderAndInput(
				BBTexts.get("beatblock.event.drop_height") + "##dropHeight",
				host.meteorHeightBuffer,
				0.1f,
				40f,
				host);

			sliderAndInput(
				BBTexts.get("beatblock.event.drop_bounce") + "##dropBounce",
				host.dropBounceBuffer,
				0f,
				1f,
				host);

			if (ImGui.collapsingHeader(BBTexts.get("beatblock.event.motion_advanced") + "##dropMotion")) {
				sliderAndInput(
					BBTexts.get("beatblock.event.drop_damping") + "##dropDamping",
					host.dropDampingBuffer,
					WeightedDropMotion.DAMPING_MIN,
					WeightedDropMotion.DAMPING_MAX,
					host);
				sliderAndInput(
					BBTexts.get("beatblock.event.drop_compression") + "##dropCompression",
					host.dropCompressionBuffer,
					0f,
					1f,
					host);
			}
		} else if ("Pulse".equals(animationId)) {
			ImInt styleIndex = host.pulseStyleIndex;
			ImGui.setNextItemWidth(-1f);
			if (ImGui.combo(BBTexts.get("beatblock.event.pulse_style") + "##pulseStyle", styleIndex, PULSE_STYLE_LABELS)) {
				host.trackLivePreviewEdit();
			}
		}
	}

	private static void sliderAndInput(
		String label,
		imgui.type.ImString buffer,
		float min,
		float max,
		AnimationPropertyEditor host
	) {
		float[] value = { parseFloat(buffer.get(), min) };
		value[0] = Math.max(min, Math.min(max, value[0]));
		ImGui.setNextItemWidth(-1f);
		if (ImGui.sliderFloat(label, value, min, max)) {
			buffer.set(UiNumberFormatter.format(value[0]));
			host.trackLivePreviewEdit();
		}
		ImGui.setNextItemWidth(-1f);
		if (ImGui.inputText("##num_" + label, buffer)) {
			host.trackLivePreviewEdit();
		}
	}

	private static float parseFloat(String raw, float fallback) {
		try {
			float v = Float.parseFloat(raw != null ? raw.trim() : "");
			return Float.isFinite(v) ? v : fallback;
		} catch (Exception ignored) {
			return fallback;
		}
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
