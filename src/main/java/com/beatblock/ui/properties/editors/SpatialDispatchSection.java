package com.beatblock.ui.properties.editors;

import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import imgui.flag.ImGuiCol;
import imgui.flag.ImGuiTreeNodeFlags;

/**
 * AE.3.3 Spatial Motion Property Editor: three authoring blocks
 * (range / timing / music align) plus advanced fold.
 */
public final class SpatialDispatchSection implements EventPropertySection {

	private static String[] spatialModeLabels(boolean stepDispatch) {
		if (stepDispatch) {
			// BB-427: STEP does not expand MIRROR/ALTERNATE — hide them in the combo.
			return BBTexts.labels(
				"beatblock.event.spatial.all",
				"beatblock.event.spatial.sequential",
				"beatblock.event.spatial.radial",
				"beatblock.event.spatial.random",
				"beatblock.event.spatial.spiral"
			);
		}
		return BBTexts.labels(
			"beatblock.event.spatial.all",
			"beatblock.event.spatial.sequential",
			"beatblock.event.spatial.radial",
			"beatblock.event.spatial.random",
			"beatblock.event.spatial.spiral",
			"beatblock.event.spatial.mirror",
			"beatblock.event.spatial.alternate"
		);
	}

	private static String[] impactAlignLabels() {
		return BBTexts.labels(
			"beatblock.event.spatial.align.first",
			"beatblock.event.spatial.align.mid",
			"beatblock.event.spatial.align.last"
		);
	}

	@Override
	public Tab tab() {
		return Tab.SPATIAL;
	}

	@Override
	public int order() {
		return 20;
	}

	@Override
	public boolean supports(EventEditContext context) {
		return true;
	}

	@Override
	public void render(EventEditContext context) {
		AnimationPropertyEditor host = context.editorHost();

		ImGui.pushStyleColor(ImGuiCol.Text, 0.55f, 0.82f, 1.0f, 1.0f);
		ImGui.text(BBTexts.get("beatblock.event.spatial.block.range"));
		ImGui.popStyleColor();
		if (ImGui.checkbox(
			BBTexts.get("beatblock.event.inherit_spatial") + "##eventInheritGroupSpatial",
			context.inheritGroupSpatial
		)) {
			host.validationError = null;
		}
		if (!context.inheritGroupSpatial.get()) {
			boolean step = context.stepDispatch.get();
			if (step) {
				// BB-436: show STEP-compatible combo without silently wiping BURST MIRROR/ALTERNATE intent.
				context.stepSpatialModeIndex.set(
					AnimationPropertyEditor.stepDisplayIndexForPreferred(context.spatialModeIndex.get()));
				if (ImGui.combo(
					BBTexts.get("beatblock.event.spatial_mode") + "##eventSpatialMode",
					context.stepSpatialModeIndex,
					spatialModeLabels(true)
				)) {
					int stepIdx = Math.max(0, Math.min(
						context.stepSpatialModeIndex.get(),
						AnimationPropertyEditor.STEP_SPATIAL_MODE_VALUES.length - 1));
					String chosen = AnimationPropertyEditor.STEP_SPATIAL_MODE_VALUES[stepIdx];
					context.spatialModeIndex.set(
						AnimationPropertyEditor.indexOfValue(
							AnimationPropertyEditor.SPATIAL_MODE_VALUES, chosen));
					host.validationError = null;
				}
				if (!AnimationPropertyEditor.isStepCompatibleSpatialMode(
					AnimationPropertyEditor.SPATIAL_MODE_VALUES[
						Math.max(0, Math.min(context.spatialModeIndex.get(),
							AnimationPropertyEditor.SPATIAL_MODE_VALUES.length - 1))])) {
					ImGui.textDisabled("STEP uses ALL until mode is changed (BURST MIRROR/ALTERNATE kept)");
				}
			} else if (ImGui.combo(
				BBTexts.get("beatblock.event.spatial_mode") + "##eventSpatialMode",
				context.spatialModeIndex,
				spatialModeLabels(false)
			)) {
				host.validationError = null;
			}
			ImGui.textDisabled(BBTexts.get("beatblock.event.spatial.axis_hint"));
			if (ImGui.checkbox(
				BBTexts.get("beatblock.event.spatial.reverse") + "##eventSpatialReverse",
				context.spatialReverse
			)) {
				host.validationError = null;
			}
			ImGui.textDisabled(BBTexts.get("beatblock.event.spatial.converge_hint"));
		}

		ImGui.spacing();
		ImGui.pushStyleColor(ImGuiCol.Text, 0.70f, 0.95f, 0.65f, 1.0f);
		ImGui.text(BBTexts.get("beatblock.event.spatial.block.timing"));
		ImGui.popStyleColor();
		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(
			BBTexts.get("beatblock.event.duration") + "##eventDurationSpatial",
			host.durationBuffer
		);
		ImGui.setNextItemWidth(-1f);
		ImGui.inputText(
			BBTexts.get("beatblock.event.spatial.span") + "##eventPropagationSpan",
			host.propagationSpanBuffer
		);
		double localMotion = parseDoubleSafe(host.durationBuffer.get(), 0.5);
		double span = parseDoubleSafe(host.propagationSpanBuffer.get(), 0.0);
		if (span < 0.0) span = 0.0;
		ImGui.textDisabled(
			BBTexts.get("beatblock.event.spatial.group_duration")
				+ ": " + String.format("%.3f", localMotion + span) + " s"
		);
		if (ImGui.collapsingHeader(
			BBTexts.get("beatblock.event.spatial.advanced") + "##eventSpatialAdvanced",
			ImGuiTreeNodeFlags.DefaultOpen == 0 ? 0 : 0
		)) {
			if (!context.inheritGroupSpatial.get()) {
				ImGui.setNextItemWidth(-1f);
				ImGui.inputText(
					BBTexts.get("beatblock.event.spatial_delay") + "##eventSpatialDelay",
					host.spatialDelayBuffer
				);
			}
			ImGui.textDisabled(BBTexts.get("beatblock.event.spatial.intensity_hint"));
		}

		ImGui.spacing();
		ImGui.pushStyleColor(ImGuiCol.Text, 1.0f, 0.82f, 0.45f, 1.0f);
		ImGui.text(BBTexts.get("beatblock.event.spatial.block.align"));
		ImGui.popStyleColor();
		if (ImGui.combo(
			BBTexts.get("beatblock.event.spatial.impact_align") + "##eventImpactAlign",
			context.impactAlignIndex,
			impactAlignLabels()
		)) {
			host.validationError = null;
		}

		if (context.selectedActionMode() == TimelineAnimationActionMode.PLACE) {
			ImGui.spacing();
			ImGui.setNextItemWidth(-1f);
			ImGui.inputText(BBTexts.get("beatblock.event.place_block") + "##eventPlaceBlock", host.placeBlockBuffer);
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.event.place_block.tooltip"));
			}
		}
	}

	private static double parseDoubleSafe(String raw, double fallback) {
		if (raw == null || raw.isBlank()) return fallback;
		try {
			return Double.parseDouble(raw.trim());
		} catch (NumberFormatException ex) {
			return fallback;
		}
	}
}
