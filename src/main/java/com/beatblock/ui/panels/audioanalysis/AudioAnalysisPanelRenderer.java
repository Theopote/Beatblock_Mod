package com.beatblock.ui.panels.audioanalysis;

import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.icons.Icons;
import com.beatblock.ui.imgui.IconButtonStyle;
import imgui.ImGui;
import imgui.flag.ImGuiMouseCursor;
import imgui.flag.ImGuiStyleVar;
import imgui.flag.ImGuiWindowFlags;

import java.util.List;

/** 音频解析面板 ImGui 渲染入口（供 {@code AudioAnalysisPanel} 调用）。 */
public final class AudioAnalysisPanelRenderer {

	private AudioAnalysisPanelRenderer() {
	}

	public static float outerPaddingX() {
		return AudioAnalysisPanelImGui.PANEL_OUTER_PADDING_X;
	}

	public static float outerPaddingY() {
		return AudioAnalysisPanelImGui.PANEL_OUTER_PADDING_Y;
	}

	record Layout(float listWidth, float listHeight, float detailWidth, float detailHeight, boolean stacked) {}

	// Constrain only this frame. Resizing the dock must not overwrite the user's split ratio.
	static Layout layout(float width, float height, boolean expanded, float ratio) {
		float w = Math.max(1f, width);
		float h = Math.max(96f, height);
		if (!expanded) {
			boolean stacked = w < AudioAnalysisPanelImGui.MIN_LIST_PANEL_WIDTH + AudioAnalysisPanelImGui.ICON_BTN;
			return new Layout(stacked ? w : w - AudioAnalysisPanelImGui.ICON_BTN, h, 0, 0, stacked);
		}
		float available = w - AudioAnalysisPanelImGui.PANEL_GAP;
		float minList = Math.max(160f, AudioAnalysisPanelImGui.MIN_LIST_PANEL_WIDTH);
		float minDetail = Math.max(200f, AudioAnalysisPanelImGui.MIN_DETAIL_PANEL_WIDTH);
		if (available < minList + minDetail) {
			float listHeight = Math.max(96f, (h - 4f) * 0.4f);
			return new Layout(w, listHeight, w, Math.max(120f, h - listHeight - 4f), true);
		}
		float detail = Math.round(AudioAnalysisPanelImGui.clamp(w * ratio,
			minDetail, available - minList));
		return new Layout(available - detail, h, detail, h, false);
	}

	public static void renderContent(AudioAnalysisPanelHost host) {
		AudioAnalysisPanelUiState uiState = host.uiState();
		AudioAnalysisToolbarControls.renderToolbar(host);
		AudioAnalysisRuntimeControls.renderPythonRuntimeHint(host);

		ImGui.setCursorPosX(ImGui.getCursorStartPosX());

		List<AudioAsset> assets = host.presenter().listAssets();

		float totalW = Math.max(1f, ImGui.getContentRegionAvailX());
		float totalH = ImGui.getContentRegionAvailY() - AudioAnalysisPanelImGui.FOOTER_RESERVED_HEIGHT;
		Layout layout = layout(totalW, totalH, uiState.detailExpanded(), uiState.detailRatio());
		float splitterW = AudioAnalysisPanelImGui.PANEL_GAP;

		ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding,
			AudioAnalysisPanelImGui.LIST_PANEL_PADDING,
			AudioAnalysisPanelImGui.LIST_PANEL_PADDING);
		ImGui.beginChild("##AudioList", layout.listWidth(), layout.listHeight(), false, 0);
		ImGui.popStyleVar();
		try {
			AudioAnalysisDropZoneControls.renderDropZone(host);
			ImGui.spacing();
			AudioAnalysisAssetListControls.renderAssetList(host, assets);
		} finally {
			ImGui.endChild();
		}

		if (uiState.detailExpanded()) {
			if (!layout.stacked()) {
				ImGui.sameLine(0f, 0f);
				ImGui.invisibleButton("##detail_splitter", splitterW, layout.listHeight());
				if (ImGui.isItemHovered() || ImGui.isItemActive()) {
					ImGui.setMouseCursor(ImGuiMouseCursor.ResizeEW);
				}
				if (ImGui.isItemActive()) {
					float next = (layout.detailWidth() - ImGui.getIO().getMouseDeltaX()) / totalW;
					float ratio = layout(totalW, totalH, true, next).detailWidth() / totalW;
					uiState.setDetailRatio(ratio);
					ImGui.setTooltip(BBTexts.get("beatblock.audio.splitter_ratio", (1f - ratio) * 100f, ratio * 100f));
				} else if (ImGui.isItemHovered()) {
					ImGui.setTooltip(BBTexts.get("beatblock.audio.splitter.tooltip"));
				}
				ImGui.sameLine(0f, 0f);
			}
			ImGui.pushStyleVar(ImGuiStyleVar.ChildRounding, 0f);
			ImGui.pushStyleVar(ImGuiStyleVar.WindowPadding,
				AudioAnalysisPanelImGui.DETAIL_PANEL_PADDING,
				AudioAnalysisPanelImGui.DETAIL_PANEL_PADDING);
			ImGui.beginChild("##AudioDetail", layout.detailWidth(), layout.detailHeight(), true, ImGuiWindowFlags.HorizontalScrollbar);
			ImGui.popStyleVar(2);
			try {
				AudioAnalysisAssetDetailControls.renderDetailPanel(host, uiState.selectedAsset());
			} finally {
				ImGui.endChild();
			}
		} else {
			if (!layout.stacked()) ImGui.sameLine(0f, 0f);
			IconButtonStyle.pushBeatBlockIconButton();
			if (ImGui.button(Icons.Layout.RIGHT_EXPAND + "##expand",
				AudioAnalysisPanelImGui.ICON_BTN, AudioAnalysisPanelImGui.ICON_BTN)) {
				uiState.setDetailExpanded(true);
			}
			IconButtonStyle.popBeatBlockIconButton();
			if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.audio.expand_detail.tooltip"));
		}

		ImGui.separator();
		AudioAnalysisAssetListControls.renderFooter(host, assets);
	}

	public static @org.jspecify.annotations.Nullable String chooseFilePath(AudioAnalysisPanelHost host) {
		return AudioAnalysisFilePicker.choose(host.uiState().importPath(),
			msg -> host.uiState().setPanelHint(msg, true));
	}

	public static void chooseFilePathAsync(
		AudioAnalysisPanelHost host,
		java.util.function.Consumer<String> onSelected
	) {
		AudioAnalysisFilePicker.chooseAsync(
			host.uiState().importPath(),
			onSelected,
			msg -> host.uiState().setPanelHint(msg, true)
		);
	}
}
