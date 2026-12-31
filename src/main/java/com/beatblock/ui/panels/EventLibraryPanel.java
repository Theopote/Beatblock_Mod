package com.beatblock.ui.panels;

import com.beatblock.ui.eventlibrary.EventTemplateItem;
import com.beatblock.ui.eventlibrary.EventTemplateStatus;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.layout.BeatBlockDockPanelBegin;
import com.beatblock.ui.layout.BeatBlockDockSpaceLayoutBuilder;
import com.beatblock.ui.notification.ToastNotificationSystem;
import com.beatblock.ui.presenter.EventLibraryPanelPresenter;
import com.beatblock.ui.presenter.PresenterFactories;
import com.beatblock.ui.util.UiNumberFormatter;
import imgui.ImGui;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;
import imgui.type.ImString;

import java.util.List;
import java.util.Locale;

/**
 * 事件库：保存/复用动画事件配置模板。
 * <p>
 * Broken templates stay visible with a warning; Insert is disabled, but Update / Rename / Delete remain.
 */
public final class EventLibraryPanel {

	private static final int WINDOW_FLAGS = ImGuiWindowFlags.NoCollapse;
	private static final int NAME_CAPACITY = 128;
	private static final String DELETE_CONFIRM_POPUP = "##EventLibraryDeleteConfirm";

	private final EventLibraryPanelPresenter presenter;
	private final ImString saveNameBuffer = new ImString(NAME_CAPACITY);
	private final ImString renameBuffer = new ImString(NAME_CAPACITY);
	private String renamingTemplateId = "";
	private String pendingDeleteTemplateId = "";
	private String pendingDeleteTemplateName = "";
	private boolean requestDeleteConfirmPopup;

	public EventLibraryPanel() {
		this(PresenterFactories.eventLibraryPanelPresenter());
	}

	EventLibraryPanel(EventLibraryPanelPresenter presenter) {
		this.presenter = presenter;
	}

	public void render(ImBoolean pOpen) {
		if (!pOpen.get()) {
			BeatBlockDockPanelBegin.markClosed(BeatBlockDockSpaceLayoutBuilder.eventLibraryWindow());
			return;
		}
		if (!BeatBlockDockPanelBegin.begin(BeatBlockDockSpaceLayoutBuilder.eventLibraryWindow(), pOpen, WINDOW_FLAGS)) {
			return;
		}
		try {
			var state = presenter.viewState();
			ImGui.text(BBTexts.get("beatblock.event_library.title"));
			ImGui.separator();
			ImGui.textWrapped(BBTexts.get("beatblock.event_library.hint"));

			if (!state.libraryReady()) {
				ImGui.spacing();
				ImGui.textWrapped(state.libraryErrorMessage());
				if (!state.statusMessage().isBlank()) {
					ImGui.spacing();
					ImGui.textWrapped(state.statusMessage());
				}
				return;
			}

			if (!state.editorReady()) {
				ImGui.textDisabled(BBTexts.get("beatblock.common.timeline_not_initialized"));
				return;
			}

			renderSaveSection(state);
			ImGui.separator();
			if (!state.statusMessage().isBlank()) {
				ImGui.spacing();
				ImGui.textWrapped(state.statusMessage());
			}
			renderTemplateList(state);
			renderDeleteConfirmPopup();
		} finally {
			BeatBlockDockPanelBegin.endWithRecord(BeatBlockDockSpaceLayoutBuilder.eventLibraryWindow());
		}
	}

	private void renderSaveSection(EventLibraryPanelPresenter.ViewState state) {
		ImGui.text(BBTexts.get("beatblock.event_library.save_section"));
		if (state.hasSelection()) {
			ImGui.textWrapped(state.selectedEventSummary());
		} else {
			ImGui.textWrapped(BBTexts.get("beatblock.event_library.no_selection"));
		}
		String save = BBTexts.get("beatblock.event_library.save");
		float reserve = buttonWidth(save) + ImGui.getStyle().getItemSpacingX();
		boolean inline = ImGui.getContentRegionAvailX() >= reserve + ImGui.getFontSize() * 8;
		ImGui.setNextItemWidth(inline ? -reserve : -1f);
		ImGui.inputTextWithHint("##eventLibName", BBTexts.get("beatblock.event_library.name_hint"), saveNameBuffer);
		if (inline) ImGui.sameLine();
		if (!state.hasSelection()) ImGui.beginDisabled();
		if (ImGui.button(save + "##eventLibSave")) {
			var outcome = presenter.saveFromSelection(saveNameBuffer.get());
			notify(outcome);
			if (outcome.success()) {
				saveNameBuffer.set("");
			}
		}
		if (!state.hasSelection()) ImGui.endDisabled();
	}

	private void renderTemplateList(EventLibraryPanelPresenter.ViewState state) {
		List<EventTemplateItem> templates = state.templates();
		ImGui.text(BBTexts.get("beatblock.event_library.list_section", templates.size()));
		if (templates.isEmpty()) {
			ImGui.textDisabled(BBTexts.get("beatblock.event_library.empty"));
			return;
		}
		if (ImGui.beginChild("##eventLibList", 0, 0, true)) {
			for (EventTemplateItem item : templates) {
				ImGui.pushID(item.id());
				renderTemplateRow(item, state);
				ImGui.popID();
				ImGui.separator();
			}
		}
		ImGui.endChild();
	}

	private void renderTemplateRow(EventTemplateItem item, EventLibraryPanelPresenter.ViewState state) {
		var template = item.template();
		boolean canInsert = item.canApply();
		boolean unhealthy = item.status() != EventTemplateStatus.VALID;
		String playheadLabel = UiNumberFormatter.format(state.playheadSeconds());

		if (unhealthy) {
			ImGui.textWrapped("⚠ " + template.name());
			if (!item.warning().isBlank()) {
				ImGui.textWrapped(item.warning());
			}
			ImGui.textWrapped(String.format(Locale.ROOT, "%s · %.2fs · E=%.2f",
				template.animationTypeId().isBlank() ? "—" : template.animationTypeId(),
				template.durationSeconds(),
				template.energy()));
		} else {
			ImGui.textWrapped(String.format(Locale.ROOT, "%s · %s (%.2fs, E=%.2f)",
				template.name(),
				template.animationTypeId(),
				template.durationSeconds(),
				template.energy()));
		}

		if (template.id().equals(renamingTemplateId)) {
			renderRenameEditor(template.id());
			return;
		}

		if (!canInsert) ImGui.beginDisabled();
		if (ImGui.smallButton(BBTexts.get("beatblock.event_library.insert_at", playheadLabel))) {
			notify(presenter.applyTemplate(template.id()));
		}
		if (!canInsert) ImGui.endDisabled();
		if (ImGui.isItemHovered(ImGuiHoveredFlags.AllowWhenDisabled)) {
			ImGui.setTooltip(canInsert
				? BBTexts.get("beatblock.event_library.apply.tooltip", playheadLabel)
				: (item.warning().isBlank()
					? BBTexts.get("beatblock.event_library.apply_blocked")
					: item.warning()));
		}

		continueRowIfFits(BBTexts.get("beatblock.event_library.update"));
		if (!state.hasSelection()) ImGui.beginDisabled();
		if (ImGui.smallButton(BBTexts.get("beatblock.event_library.update"))) {
			notify(presenter.updateFromSelection(template.id()));
		}
		if (!state.hasSelection()) ImGui.endDisabled();
		if (ImGui.isItemHovered(ImGuiHoveredFlags.AllowWhenDisabled)) {
			ImGui.setTooltip(state.hasSelection()
				? BBTexts.get("beatblock.event_library.update.tooltip")
				: BBTexts.get("beatblock.event_library.no_selection"));
		}

		continueRowIfFits(BBTexts.get("beatblock.event_library.rename"));
		if (ImGui.smallButton(BBTexts.get("beatblock.event_library.rename"))) {
			renamingTemplateId = template.id();
			renameBuffer.set(template.name());
		}

		continueRowIfFits(BBTexts.get("beatblock.common.delete"));
		if (ImGui.smallButton(BBTexts.get("beatblock.common.delete"))) {
			pendingDeleteTemplateId = template.id();
			pendingDeleteTemplateName = template.name();
			requestDeleteConfirmPopup = true;
		}
	}

	private static float buttonWidth(String label) {
		return ImGui.calcTextSize(label).x + 2f * ImGui.getStyle().getFramePaddingX();
	}

	private static void continueRowIfFits(String label) {
		float right = ImGui.getCursorScreenPosX() + ImGui.getContentRegionAvailX();
		if (ImGui.getItemRectMaxX() + ImGui.getStyle().getItemSpacingX() + buttonWidth(label) <= right) {
			ImGui.sameLine();
		}
	}

	private void renderRenameEditor(String templateId) {
		ImGui.setNextItemWidth(-1f);
		ImGui.inputTextWithHint("##eventLibRename", BBTexts.get("beatblock.event_library.name_hint"), renameBuffer);
		if (ImGui.smallButton(BBTexts.get("beatblock.common.save") + "##renameSave")) {
			var outcome = presenter.renameTemplate(templateId, renameBuffer.get());
			notify(outcome);
			if (outcome.success()) {
				cancelRename();
			}
		}
		continueRowIfFits(BBTexts.get("beatblock.common.cancel"));
		if (ImGui.smallButton(BBTexts.get("beatblock.common.cancel") + "##renameCancel")) {
			cancelRename();
		}
	}

	private void renderDeleteConfirmPopup() {
		if (requestDeleteConfirmPopup && !pendingDeleteTemplateId.isBlank()) {
			ImGui.openPopup(DELETE_CONFIRM_POPUP);
			requestDeleteConfirmPopup = false;
		}
		if (pendingDeleteTemplateId.isBlank()) {
			return;
		}

		ImGui.setNextWindowSize(400f, 0f, ImGuiCond.Appearing);
		if (!ImGui.beginPopupModal(DELETE_CONFIRM_POPUP)) {
			return;
		}

		ImGui.textWrapped(BBTexts.get("beatblock.event_library.delete_confirm", pendingDeleteTemplateName));
		ImGui.spacing();
		if (ImGui.button(BBTexts.get("beatblock.event_library.confirm_delete") + "##eventLibDeleteOk", 120f, 0f)) {
			var outcome = presenter.deleteTemplate(pendingDeleteTemplateId);
			notify(outcome);
			if (outcome.success() && pendingDeleteTemplateId.equals(renamingTemplateId)) {
				cancelRename();
			}
			clearPendingDelete();
			ImGui.closeCurrentPopup();
		}
		ImGui.sameLine();
		if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##eventLibDeleteCancel", 120f, 0f)) {
			clearPendingDelete();
			ImGui.closeCurrentPopup();
		}
		ImGui.endPopup();
	}

	private void clearPendingDelete() {
		pendingDeleteTemplateId = "";
		pendingDeleteTemplateName = "";
		requestDeleteConfirmPopup = false;
	}

	private void cancelRename() {
		renamingTemplateId = "";
		renameBuffer.set("");
	}

	private static void notify(EventLibraryPanelPresenter.ApplyOutcome outcome) {
		if (outcome.message() == null || outcome.message().isBlank()) {
			return;
		}
		if (outcome.success()) {
			ToastNotificationSystem.showSuccess(outcome.message());
		} else {
			ToastNotificationSystem.showError(outcome.message());
		}
	}
}
