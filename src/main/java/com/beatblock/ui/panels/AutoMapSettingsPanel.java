package com.beatblock.ui.panels;

import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.AutoMapSettingsStore;
import com.beatblock.automap.engine.AutoMapStyle;
import com.beatblock.automap.engine.Complexity;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.timeline.generation.GenerationReapplyGuard;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.notification.ToastNotificationSystem;
import com.beatblock.ui.presenter.AutoMapSettingsPanelPresenter;
import com.beatblock.ui.presenter.PresenterFactories;
import com.beatblock.ui.presenter.StageTargetOption;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.type.ImFloat;
import imgui.type.ImInt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Smart Auto-Map 设置弹窗：风格、复杂度、目标映射、per-feature minGap、镜头/粒子开关。
 */
public final class AutoMapSettingsPanel {

	private final AutoMapSettingsPanelPresenter presenter;
	private final GenerationReapplyConfirmDialog generationReapplyConfirm = new GenerationReapplyConfirmDialog();
	private boolean requestCloseAfterGenerate;
	private long lastReadinessCheck;
	private @org.jspecify.annotations.Nullable String readinessMessage;
	private final AutoMapSettings settings = AutoMapSettingsStore.current();
	private final ImInt styleIndex = new ImInt(settings.getStyle().ordinal());
	private final ImInt complexityIndex = new ImInt(settings.getComplexity().ordinal());
	private final ImFloat minGapLow = new ImFloat(0f);
	private final ImFloat minGapMid = new ImFloat(0f);
	private final ImFloat minGapHigh = new ImFloat(0f);


	public AutoMapSettingsPanel() {
		this(PresenterFactories.autoMapSettingsPanelPresenter());
	}

	AutoMapSettingsPanel(AutoMapSettingsPanelPresenter presenter) {
		this.presenter = presenter;
		minGapLow.set((float) settings.getMinGapLow());
		minGapMid.set((float) settings.getMinGapMid());
		minGapHigh.set((float) settings.getMinGapHigh());
	}

	private static String[] styleLabels() {
		return BBTexts.labels(
			"beatblock.automap.style.edm",
			"beatblock.automap.style.cinematic",
			"beatblock.automap.style.ambient",
			"beatblock.automap.style.chaos",
			"beatblock.automap.style.minimal"
		);
	}

	private static String[] complexityLabels() {
		return BBTexts.labels(
			"beatblock.automap.complexity.low",
			"beatblock.automap.complexity.medium",
			"beatblock.automap.complexity.high",
			"beatblock.automap.complexity.extreme"
		);
	}

	public boolean render(Consumer<SmartAutoMapEngine.AutoMapResult> onResult) {
		float maxWidth = ImGui.getMainViewport().getWorkSizeX();
		float maxHeight = ImGui.getMainViewport().getWorkSizeY();
		ImGui.setNextWindowSizeConstraints(Math.min(260f, maxWidth), Math.min(220f, maxHeight), maxWidth, maxHeight);
		ImGui.setNextWindowSize(Math.min(440f, maxWidth), Math.min(680f, maxHeight), ImGuiCond.FirstUseEver);
		if (!ImGui.begin(BBTexts.get("beatblock.automap.title"))) {
			ImGui.end();
			return false;
		}
		ImGui.textWrapped(BBTexts.get("beatblock.automap.description"));
		ImGui.spacing();

		ImGui.textWrapped(BBTexts.get("beatblock.automap.style"));
		ImGui.setNextItemWidth(-1f);
		if (ImGui.combo("##style", styleIndex, styleLabels())) {
			int i = Math.max(0, Math.min(styleIndex.get(), AutoMapStyle.values().length - 1));
			settings.setStyle(AutoMapStyle.values()[i]);
		}
		if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.automap.style.tooltip"));

		ImGui.textWrapped(BBTexts.get("beatblock.automap.complexity"));
		ImGui.setNextItemWidth(-1f);
		if (ImGui.combo("##complexity", complexityIndex, complexityLabels())) {
			int i = Math.max(0, Math.min(complexityIndex.get(), Complexity.values().length - 1));
			settings.setComplexity(Complexity.values()[i]);
		}
		if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.automap.complexity.tooltip"));

		boolean missingTarget = renderTargetMapping();
		renderMinGapFields();

		boolean cam = settings.isCameraEnabled();
		if (ImGui.checkbox(BBTexts.get("beatblock.automap.camera"), cam)) settings.setCameraEnabled(!cam);
		if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.automap.camera.tooltip"));
		boolean part = settings.isParticlesEnabled();
		if (ImGui.checkbox(BBTexts.get("beatblock.automap.particles"), part)) settings.setParticlesEnabled(!part);
		if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.automap.particles.tooltip"));

		boolean semantic = settings.isSemanticChoreographyEnabled();
		if (ImGui.checkbox(BBTexts.get("beatblock.automap.semantic"), semantic)) {
			settings.setSemanticChoreographyEnabled(!semantic);
		}
		if (ImGui.isItemHovered()) {
			ImGui.setTooltip(BBTexts.get("beatblock.automap.semantic.tooltip"));
		}

		ImGui.spacing();
		ImGui.separator();
		ImGui.spacing();

		syncSettingsFromUi();

		// Resolving imported beatmaps may build a feature timeline. Recheck on submit in generate().
		long now = System.nanoTime();
		if (ImGui.isWindowAppearing() || lastReadinessCheck == 0L || now - lastReadinessCheck >= 500_000_000L) {
			readinessMessage = presenter.generateBlockedReason();
			lastReadinessCheck = now;
		}
		String blocked = missingTarget ? BBTexts.get("beatblock.automap.targets.missing") : readinessMessage;
		if (blocked != null) ImGui.textWrapped(blocked);
		boolean generated = false;
		ImGui.beginDisabled(blocked != null);
		if (ImGui.button(BBTexts.get("beatblock.automap.generate"), -1f, 0)) {
			if (presenter.smartAutoMapRequiresConfirmation()) {
				generationReapplyConfirm.request(
					GenerationReapplyGuard.Kind.SMART_AUTO_MAP,
					presenter.smartAutoMapAffectedEventCount(),
					() -> {
						if (runGenerate(onResult)) {
							requestCloseAfterGenerate = true;
						}
					}
				);
			} else {
				generated = runGenerate(onResult);
			}
		}
		ImGui.endDisabled();

		generationReapplyConfirm.render();
		if (requestCloseAfterGenerate) {
			requestCloseAfterGenerate = false;
			ImGui.end();
			return true;
		}

		ImGui.end();
		return generated;
	}

	private boolean runGenerate(Consumer<SmartAutoMapEngine.AutoMapResult> onResult) {
			if (hasMissingTarget(settings.getTargetObjectIds(), presenter.listStageTargets())) {
			ToastNotificationSystem.showError(BBTexts.get("beatblock.automap.targets.missing"));
			return false;
		}
		var outcome = presenter.generate(settings);
			if (!outcome.result().ok()) {
				// BB-326: show failure, keep panel open for retry — do not treat as close signal.
				String message = outcome.result().messageOrEmpty();
				if (!message.isBlank()) {
					ToastNotificationSystem.showError(message);
				}
				return false;
			}
			if (onResult != null) {
				onResult.accept(outcome.autoMapResult());
			}
			return true;
		}

	private boolean renderTargetMapping() {
		List<StageTargetOption> targets = presenter.listStageTargets();
		List<String> ids = bandTargets(settings.getTargetObjectIds(), targets);
		if (targets.isEmpty()) {
			ImGui.textWrapped(BBTexts.get("beatblock.automap.targets.empty"));
			return !ids.isEmpty();
		}
		ImGui.separator();
		ImGui.textWrapped(BBTexts.get("beatblock.automap.targets"));
		renderTargetCombo("beatblock.automap.target.low", 0, ids, targets);
		renderTargetCombo("beatblock.automap.target.mid", 1, ids, targets);
		renderTargetCombo("beatblock.automap.target.high", 2, ids, targets);
		settings.setTargetObjectIds(ids);
		return hasMissingTarget(ids, targets);
	}

	// Preserve explicit IDs across renames and reordering, including missing objects.
	static List<String> bandTargets(List<String> saved, List<StageTargetOption> targets) {
		List<String> ids = new ArrayList<>(saved.isEmpty() ? StageTargetOption.defaultTargetIds(targets) : saved);
		while (!targets.isEmpty() && ids.size() < 3) ids.add(targets.get(0).id());
		return ids;
	}

	static boolean hasMissingTarget(List<String> ids, List<StageTargetOption> targets) {
		return ids.stream().limit(3).anyMatch(id -> targets.stream().noneMatch(t -> t.id().equals(id)));
	}

	private static void renderTargetCombo(String key, int band, List<String> ids, List<StageTargetOption> targets) {
		String selected = ids.get(band);
		StageTargetOption option = targets.get(StageTargetOption.indexOfId(targets, selected));
		String preview = option.id().equals(selected) ? option.displayName() : "⚠ " + selected;
		ImGui.textWrapped(BBTexts.get(key));
		ImGui.setNextItemWidth(-1f);
		if (ImGui.beginCombo("##target" + band, preview)) {
			for (StageTargetOption target : targets) {
				boolean active = target.id().equals(selected);
				if (ImGui.selectable(target.displayName(), active)) ids.set(band, target.id());
				if (active) ImGui.setItemDefaultFocus();
			}
			ImGui.endCombo();
		}
	}

	private void renderMinGapFields() {
		ImGui.textWrapped(BBTexts.get("beatblock.automap.min_gap"));
		if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.automap.min_gap.tooltip"));
		ImGui.textWrapped(BBTexts.get("beatblock.automap.min_gap.low"));
		ImGui.setNextItemWidth(-1f);
		ImGui.inputFloat("##gapLow", minGapLow, 0.01f, 0.05f, "%.2f");
		ImGui.textWrapped(BBTexts.get("beatblock.automap.min_gap.mid"));
		ImGui.setNextItemWidth(-1f);
		ImGui.inputFloat("##gapMid", minGapMid, 0.01f, 0.05f, "%.2f");
		ImGui.textWrapped(BBTexts.get("beatblock.automap.min_gap.high"));
		ImGui.setNextItemWidth(-1f);
		ImGui.inputFloat("##gapHigh", minGapHigh, 0.01f, 0.05f, "%.2f");
	}

	private void syncSettingsFromUi() {
		settings.setStyle(AutoMapStyle.values()[Math.max(0, Math.min(styleIndex.get(), AutoMapStyle.values().length - 1))]);
		settings.setComplexity(Complexity.values()[Math.max(0, Math.min(complexityIndex.get(), Complexity.values().length - 1))]);
		settings.setMinGapLow(minGapLow.get() > 0f ? minGapLow.get() : 0.0);
		settings.setMinGapMid(minGapMid.get() > 0f ? minGapMid.get() : 0.0);
		settings.setMinGapHigh(minGapHigh.get() > 0f ? minGapHigh.get() : 0.0);
	}

	public AutoMapSettings getSettings() {
		syncSettingsFromUi();
		return settings;
	}

	public void setStyleIndex(int index) {
		styleIndex.set(Math.max(0, Math.min(index, AutoMapStyle.values().length - 1)));
		settings.setStyle(AutoMapStyle.values()[styleIndex.get()]);
	}

	public void setComplexityIndex(int index) {
		complexityIndex.set(Math.max(0, Math.min(index, Complexity.values().length - 1)));
		settings.setComplexity(Complexity.values()[complexityIndex.get()]);
	}
}
