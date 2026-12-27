package com.beatblock.ui.panels;

import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.layout.BeatBlockDockPanelBegin;
import com.beatblock.ui.layout.BeatBlockDockSpaceLayoutBuilder;
import com.beatblock.ui.presenter.PresenterFactories;
import com.beatblock.ui.presenter.UndoHistoryPanelPresenter;
import imgui.ImGui;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;

import java.util.List;

/** 撤销/重做历史面板：展示可撤销与可重做命令列表。 */
public final class UndoHistoryPanel {

	private static final int WINDOW_FLAGS = ImGuiWindowFlags.NoCollapse;

	private final UndoHistoryPanelPresenter presenter;

	public UndoHistoryPanel() {
		this(PresenterFactories.undoHistoryPanelPresenter());
	}

	UndoHistoryPanel(UndoHistoryPanelPresenter presenter) {
		this.presenter = presenter;
	}

	public void render(ImBoolean pOpen) {
		if (!pOpen.get()) {
			BeatBlockDockPanelBegin.markClosed(BeatBlockDockSpaceLayoutBuilder.undoHistoryWindow());
			return;
		}
		if (!BeatBlockDockPanelBegin.begin(BeatBlockDockSpaceLayoutBuilder.undoHistoryWindow(), pOpen, WINDOW_FLAGS)) {
			return;
		}
		try {
			var state = presenter.viewState();
			ImGui.text(BBTexts.get("beatblock.undo_history.title"));
			ImGui.separator();

			if (!state.editorReady()) {
				ImGui.textDisabled(BBTexts.get("beatblock.common.timeline_not_initialized"));
				return;
			}

			if (state.corrupt()) {
				ImGui.textWrapped(BBTexts.get("beatblock.edit.history_corrupt"));
				return;
			}
			if (state.pending()) ImGui.textWrapped(BBTexts.get("beatblock.undo_history.pending"));
			ImGui.beginDisabled(!state.canUndo());
			if (ImGui.button(BBTexts.get("beatblock.menu.undo") + "##undoHistUndo")) {
				presenter.undo();
			}
			ImGui.endDisabled();
			ImGui.sameLine();
			ImGui.beginDisabled(!state.canRedo());
			if (ImGui.button(BBTexts.get("beatblock.menu.redo") + "##undoHistRedo")) {
				presenter.redo();
			}
			ImGui.endDisabled();
			if (state.undoCount() == 0 && state.redoCount() == 0) {
				if (!state.pending()) ImGui.textDisabled(BBTexts.get("beatblock.undo_history.empty"));
				return;
			}

			ImGui.spacing();
			ImGui.textColored(0.4f, 0.8f, 1f, 1f,
				BBTexts.get("beatblock.undo_history.undo_section", state.undoCount()));
			renderCommandList("##undoList", state.undoDescriptions());

			ImGui.spacing();
			ImGui.textColored(0.7f, 0.9f, 0.7f, 1f,
				BBTexts.get("beatblock.undo_history.redo_section", state.redoCount()));
			renderCommandList("##redoList", state.redoDescriptions());
		} finally {
			BeatBlockDockPanelBegin.endWithRecord(BeatBlockDockSpaceLayoutBuilder.undoHistoryWindow());
		}
	}

	private static void renderCommandList(String id, List<String> descriptions) {
		if (descriptions.isEmpty()) {
			ImGui.textDisabled(BBTexts.get("beatblock.undo_history.none"));
			return;
		}
		if (ImGui.beginChild(id, 0, Math.min(descriptions.size() * ImGui.getTextLineHeightWithSpacing() + 8f, 160f), true)) {
			for (int i = 0; i < descriptions.size(); i++) {
				ImGui.textWrapped((i == 0 ? "▶ " : "  ") + descriptions.get(i));
			}
		}
		ImGui.endChild();
	}
}
