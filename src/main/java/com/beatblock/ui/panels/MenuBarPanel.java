package com.beatblock.ui.panels;

import com.beatblock.ui.BeatBlockPanelVisibility;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.timeline.rendering.TimelineBindingEditorPopup;
import com.beatblock.timeline.rendering.TimelineSectionEditPopup;
import com.beatblock.timeline.rendering.SectionEditPopupCoordinator;
import com.beatblock.ui.presenter.MenuBarPresenter;
import com.beatblock.ui.presenter.PresenterFactories;
import com.beatblock.ui.presenter.TimelineActionDispatcher;
import com.beatblock.ui.presenter.TimelineActionId;
import com.beatblock.ui.presenter.TimelineToolbarFeedbackPresenter;
import com.beatblock.ui.notification.ToastNotificationSystem;
import com.beatblock.ui.preferences.BeatBlockShortcutId;
import com.beatblock.ui.preferences.UiPreferences;
import com.beatblock.timeline.project.ProjectSessionController;
import com.beatblock.timeline.project.UnsavedChangesCoordinator;
import imgui.ImGui;
import imgui.flag.ImGuiWindowFlags;
import imgui.type.ImBoolean;
import imgui.type.ImString;

/**
 * 顶部通栏菜单栏：文件、编辑、视图、演出、帮助。
 */
public class MenuBarPanel {

	private static final int IMPORT_PATH_CAPACITY = 512;

	private final MenuBarPresenter presenter;
	private final BeatBlockPanelVisibility panels;
	private final EditorNavigationCallbacks callbacks;
	private final TimelineActionDispatcher timelineActions;
	private final TimelineToolbarFeedbackPresenter showFeedback;
	private final TimelineBindingEditorPopup bindingEditorPopup;
	private final TimelineSectionEditPopup sectionEditPopup;
	private boolean showImportDialog;
	private boolean showOpenProjectDialog;
	private boolean showSaveProjectDialog;
	private boolean showAboutDialog;
	private boolean showShortcutsDialog;
	private boolean showUnsavedDialog;
	private boolean requestBindingEditorPopup;
	private final GenerationReapplyConfirmDialog generationReapplyConfirm = new GenerationReapplyConfirmDialog();
	private final BuildLayerWorldWriteConfirmDialog worldWriteConfirm = new BuildLayerWorldWriteConfirmDialog();
	private final ImString importPath = new ImString(IMPORT_PATH_CAPACITY);
	private final ImString openProjectPath = new ImString(IMPORT_PATH_CAPACITY);
	private final ImString saveProjectPath = new ImString(IMPORT_PATH_CAPACITY);
	private String projectDialogMessage = "";
	private String importDialogMessage = "";
	private boolean awaitingSaveAsForUnsavedGate;
	/** Runs after {@link ImGui#endMainMenuBar()} so CurrentWindow stays the menu bar (ImGui 1.92+ assert). */
	private Runnable pendingMenuAction;

	public MenuBarPanel(BeatBlockPanelVisibility panels, EditorNavigationCallbacks callbacks) {
		this(panels, callbacks, PresenterFactories.menuBarPresenter());
	}

	MenuBarPanel(BeatBlockPanelVisibility panels, EditorNavigationCallbacks callbacks, MenuBarPresenter presenter) {
		this.presenter = presenter;
		this.panels = panels != null ? panels : new BeatBlockPanelVisibility();
		this.callbacks = callbacks != null ? callbacks : EditorNavigationCallbacks.empty();
		this.timelineActions = PresenterFactories.timelineActionDispatcher();
		this.showFeedback = PresenterFactories.timelineToolbarFeedbackPresenter();
		this.bindingEditorPopup = new TimelineBindingEditorPopup(
			PresenterFactories.timelineBindingEditorPresenter(), showFeedback);
		this.sectionEditPopup = new TimelineSectionEditPopup(
			PresenterFactories.timelineSectionEditPresenter(), showFeedback);
	}

	public void render() {
		pendingMenuAction = null;
		if (ImGui.beginMainMenuBar()) {
			try {
				renderFileMenu();
				renderEditMenu();
				renderViewMenu();
				renderShowMenu();
				renderHelpMenu();
			} finally {
				// EndMainMenuBar requires CurrentWindow to still be the menu-bar (MenuBarAppending).
				// Nested beginMenu/endMenu use try/finally so an exception cannot leave a menu open.
				ImGui.endMainMenuBar();
			}
		}
		runPendingMenuAction();
		renderImportDialog();
		renderOpenProjectDialog();
		renderSaveProjectDialog();
		renderUnsavedChangesDialog();
		renderShortcutsDialog();
		renderAboutDialog();
		generationReapplyConfirm.render();
		worldWriteConfirm.render();
		if (requestBindingEditorPopup) {
			ImGui.openPopup(TimelineBindingEditorPopup.POPUP_ID);
			requestBindingEditorPopup = false;
		}
		if (SectionEditPopupCoordinator.consumeOpenRequest()) {
			sectionEditPopup.prepareForOpen(SectionEditPopupCoordinator.consumeSectionIndex());
			ImGui.openPopup(TimelineSectionEditPopup.POPUP_ID);
		}
		bindingEditorPopup.renderIfOpen();
		sectionEditPopup.renderIfOpen();
	}

	private void renderFileMenu() {
		if (!ImGui.beginMenu(BBTexts.get("beatblock.menu.file"))) return;
		try {
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.new_music_video"))) {
				deferMenuAction(callbacks.onOpenQuickStartWizard());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.new_music_video"));
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.new_project"), "Ctrl+N")) {
				deferMenuAction(this::requestNewProject);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.open_project"), shortcut(BeatBlockShortcutId.OPEN_PROJECT))) {
				deferMenuAction(this::requestOpenProject);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.save_project"), shortcut(BeatBlockShortcutId.SAVE_PROJECT))) {
				deferMenuAction(this::requestSaveProject);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.save_project_as"))) {
				deferMenuAction(this::requestSaveProjectAs);
			}
			ImGui.separator();
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.import_music"), shortcut(BeatBlockShortcutId.IMPORT_MUSIC))) {
				deferMenuAction(this::requestImportMusic);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.export_video"))) {
				deferMenuAction(callbacks.onOpenVideoExport());
			}
			ImGui.separator();
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.close_beatblock"), "Esc")) {
				deferMenuAction(this::requestCloseBeatBlock);
			}
		} finally {
			ImGui.endMenu();
		}
	}

	private void renderEditMenu() {
		if (!ImGui.beginMenu(BBTexts.get("beatblock.menu.edit"))) return;
		try {
			var undoRedo = presenter.undoRedoState();
			if (undoRedo.historyCorrupt()) {
				ImGui.textColored(1f, 0.45f, 0.45f, 1f, BBTexts.get("beatblock.edit.history_corrupt_menu"));
				if (undoRedo.historyCorruptReason() != null && !undoRedo.historyCorruptReason().isBlank()) {
					ImGui.textWrapped(undoRedo.historyCorruptReason());
				}
				ImGui.separator();
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.undo"), shortcut(BeatBlockShortcutId.UNDO), false, undoRedo.canUndo())) {
				deferMenuAction(presenter::undo);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.redo"), shortcut(BeatBlockShortcutId.REDO), false, undoRedo.canRedo())) {
				deferMenuAction(presenter::redo);
			}
			ImGui.separator();
			var editState = presenter.editViewState();
			if (ImGui.menuItem(BBTexts.get("beatblock.common.cut"), shortcut(BeatBlockShortcutId.CUT), false, editState.hasSelection())) {
				deferMenuAction(presenter::cutTimelineSelection);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.common.copy"), shortcut(BeatBlockShortcutId.COPY), false, editState.hasSelection())) {
				deferMenuAction(presenter::copyTimelineSelection);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.paste_at_playhead"), shortcut(BeatBlockShortcutId.PASTE), false, editState.hasClipboard())) {
				deferMenuAction(presenter::pasteTimelineAtPlayhead);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.common.duplicate"), shortcut(BeatBlockShortcutId.DUPLICATE), false, editState.canDuplicate())) {
				deferMenuAction(presenter::duplicateTimelineSelection);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.common.split"), shortcut(BeatBlockShortcutId.SPLIT), false, editState.canSplitAtPlayhead())) {
				deferMenuAction(presenter::splitTimelineAtPlayhead);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.common.delete"), shortcut(BeatBlockShortcutId.DELETE), false, editState.canDelete())) {
				deferMenuAction(presenter::deleteTimelineSelection);
			}
		} finally {
			ImGui.endMenu();
		}
	}

	private void renderViewMenu() {
		if (!ImGui.beginMenu(BBTexts.get("beatblock.menu.view"))) return;
		try {
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.close_all_panels"))) {
				deferMenuAction(panels::closeAll);
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.open_all_panels"))) {
				deferMenuAction(panels::openAll);
			}
			ImGui.separator();
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.reset_layout"))) {
				deferMenuAction(callbacks.onResetLayout());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.reset_layout"));
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.save_layout"))) {
				// load/save ini mid-menu-bar corrupts CurrentWindow for EndMainMenuBar (ImGui 1.92+).
				deferMenuAction(callbacks.onSaveLayout());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.save_layout"));
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.load_layout"))) {
				deferMenuAction(callbacks.onLoadLayout());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.load_layout"));
			}
			ImGui.separator();
			if (ImGui.beginMenu(BBTexts.get("beatblock.menu.panels"))) {
				try {
					panelToggleItem(BBTexts.get("beatblock.panel.audio_analysis"), panels.audioAnalysis);
					panelToggleItem(BBTexts.get("beatblock.panel.tool"), panels.tool);
					panelToggleItem(BBTexts.get("beatblock.panel.marker"), panels.marker);
					panelToggleItem(BBTexts.get("beatblock.panel.timeline_properties"), panels.timelineProperties);
					panelToggleItem(BBTexts.get("beatblock.panel.timeline"), panels.timeline);
					panelToggleItem(BBTexts.get("beatblock.panel.animation_library"), panels.animationLibrary);
					panelToggleItem(BBTexts.get("beatblock.panel.selection_properties"), panels.selectionProperties);
					panelToggleItem(BBTexts.get("beatblock.panel.stage_explorer"), panels.stageExplorer);
					panelToggleItem(BBTexts.get("beatblock.panel.rhythm_drop"), panels.rhythmDrop);
					panelToggleItem(BBTexts.get("beatblock.panel.undo_history"), panels.undoHistory);
					panelToggleItem(BBTexts.get("beatblock.panel.event_library"), panels.eventLibrary);
					panelToggleItem(BBTexts.get("beatblock.panel.camera_creator"), panels.cameraCreator);
					panelToggleItem(BBTexts.get("beatblock.panel.vfx_creator"), panels.vfxCreator);
					panelToggleItem(BBTexts.get("beatblock.panel.performance_monitor"), panels.performanceMonitor);
					panelToggleItem(BBTexts.get("beatblock.panel.preferences"), panels.preferences);
				} finally {
					ImGui.endMenu();
				}
			}
		} finally {
			ImGui.endMenu();
		}
	}

	private void renderShowMenu() {
		if (!ImGui.beginMenu(BBTexts.get("beatblock.menu.show"))) return;
		try {
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.smart_auto_map"), BBTexts.get("beatblock.menu.smart_auto_map_shortcut"))) {
				deferMenuAction(callbacks.onOpenSmartAutoMap());
			}
			if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.tooltip.smart_auto_map"));
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.generate_rhythm_drop"), shortcut(BeatBlockShortcutId.GENERATE_RHYTHM_DROP))) {
				deferMenuAction(callbacks.onGenerateRhythmDrop());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.generate_rhythm_drop"));
			}
			ImGui.separator();
			if (ImGui.beginMenu(BBTexts.get("beatblock.menu.mapping_and_generation"))) {
				try {
					if (ImGui.menuItem(BBTexts.get("beatblock.menu.generate_from_bindings"))) {
						deferMenuAction(() -> requestGenerationAction(TimelineActionId.RUN_BINDING_MAP));
					}
					if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.timeline.binding_map.tooltip"));
					if (ImGui.menuItem(BBTexts.get("beatblock.timeline.auto_map"))) {
						deferMenuAction(() -> requestGenerationAction(TimelineActionId.RUN_AUTO_MAP));
					}
					if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.timeline.auto_map.tooltip"));
					if (ImGui.menuItem(BBTexts.get("beatblock.menu.bake_step_events"))) {
						deferMenuAction(() -> showOutcome(timelineActions.execute(TimelineActionId.BAKE_STEP)));
					}
					if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.timeline.bake_step.tooltip"));
				} finally {
					ImGui.endMenu();
				}
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.apply_creation_preset"))) {
				deferMenuAction(callbacks.onApplyCreationPresetToTimeline());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.apply_creation_preset"));
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.timeline.bindings"))) {
				requestBindingEditorPopup = true;
			}
			if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.timeline.binding_editor.tooltip"));
			if (ImGui.menuItem(BBTexts.get("beatblock.section_edit.menu"))) {
				SectionEditPopupCoordinator.requestOpen();
			}
			if (ImGui.isItemHovered()) ImGui.setTooltip(BBTexts.get("beatblock.section_edit.menu.tooltip"));
		} finally {
			ImGui.endMenu();
		}
	}

	private void renderHelpMenu() {
		if (!ImGui.beginMenu(BBTexts.get("beatblock.menu.help"))) return;
		try {
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.environment_setup"))) {
				deferMenuAction(callbacks.onOpenEnvironmentSetup());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.environment_setup"));
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.creator_home"))) {
				deferMenuAction(callbacks.onOpenCreatorHome());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.creator_home"));
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.getting_started"))) {
				deferMenuAction(callbacks.onOpenQuickStartWizard());
			}
			if (ImGui.isItemHovered()) {
				ImGui.setTooltip(BBTexts.get("beatblock.tooltip.getting_started"));
			}
			ImGui.separator();
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.shortcuts"))) {
				showShortcutsDialog = true;
			}
			if (ImGui.menuItem(BBTexts.get("beatblock.menu.about"))) {
				showAboutDialog = true;
			}
		} finally {
			ImGui.endMenu();
		}
	}

	private void deferMenuAction(Runnable action) {
		if (action != null) {
			pendingMenuAction = action;
		}
	}

	private void runPendingMenuAction() {
		Runnable action = pendingMenuAction;
		pendingMenuAction = null;
		if (action != null) {
			action.run();
		}
	}

	public void requestBindingEditor() {
		requestBindingEditorPopup = true;
	}

	private void requestGenerationAction(TimelineActionId actionId) {
		if (timelineActions.requiresConfirmation(actionId)) {
			var kind = timelineActions.reapplyKindFor(actionId);
			if (kind != null) {
				generationReapplyConfirm.request(
					kind,
					timelineActions.affectedEventCount(actionId),
					() -> showOutcome(timelineActions.execute(actionId))
				);
				return;
			}
		}
		showOutcome(timelineActions.execute(actionId));
	}

	private static void showOutcome(TimelineActionDispatcher.ActionResult outcome) {
		if (outcome == null || outcome.message() == null || outcome.message().isBlank()) return;
		if (outcome.success()) {
			ToastNotificationSystem.showSuccess(outcome.message());
		} else {
			ToastNotificationSystem.showError(outcome.message());
		}
	}

	private static String shortcut(BeatBlockShortcutId id) {
		return UiPreferences.shortcut(id);
	}

	public void requestImportMusic() {
		showImportDialog = true;
		importDialogMessage = "";
		importPath.set("");
	}

	public void requestNewProject() {
		var gate = presenter.unsavedChanges().request(
			UnsavedChangesCoordinator.Intent.NEW_PROJECT, presenter.isDirty());
		if (gate == UnsavedChangesCoordinator.Gate.NEEDS_CONFIRM) {
			showUnsavedDialog = true;
			return;
		}
		showPresenterResult(presenter.newProject());
	}

	public void requestOpenProject() {
		var gate = presenter.unsavedChanges().request(
			UnsavedChangesCoordinator.Intent.OPEN_PROJECT, presenter.isDirty());
		if (gate == UnsavedChangesCoordinator.Gate.NEEDS_CONFIRM) {
			showUnsavedDialog = true;
			return;
		}
		openOpenProjectDialog();
	}

	public void requestCloseBeatBlock() {
		var gate = presenter.unsavedChanges().request(
			UnsavedChangesCoordinator.Intent.CLOSE_BEATBLOCK, presenter.isDirty());
		if (gate == UnsavedChangesCoordinator.Gate.NEEDS_CONFIRM) {
			showUnsavedDialog = true;
			return;
		}
		presenter.closeBeatBlock(callbacks.onCloseRequest());
	}

	public void requestSaveProject() {
		var outcome = presenter.save();
		if (outcome.route() == ProjectSessionController.SaveRoute.NEEDS_SAVE_AS) {
			requestSaveProjectAs();
			return;
		}
		showPresenterResult(outcome.result());
	}

	private void requestSaveProjectAs() {
		showSaveProjectDialog = true;
		projectDialogMessage = "";
		saveProjectPath.set(presenter.defaultSaveProjectPath());
	}

	private void openOpenProjectDialog() {
		showOpenProjectDialog = true;
		projectDialogMessage = "";
		openProjectPath.set("");
	}

	private void continuePendingLifecycleAction(UnsavedChangesCoordinator.Intent action) {
		showUnsavedDialog = false;
		awaitingSaveAsForUnsavedGate = false;
		if (action == null) {
			return;
		}
		switch (action) {
			case NEW_PROJECT -> showPresenterResult(presenter.newProject());
			case OPEN_PROJECT -> openOpenProjectDialog();
			case CLOSE_BEATBLOCK -> presenter.closeBeatBlock(callbacks.onCloseRequest());
		}
	}

	private void renderUnsavedChangesDialog() {
		if (!showUnsavedDialog) return;
		ImGui.setNextWindowSize(420, 0);
		if (ImGui.begin(BBTexts.get("beatblock.dialog.unsaved_changes"), ImGuiWindowFlags.AlwaysAutoResize)) {
			ImGui.textWrapped(BBTexts.get("beatblock.dialog.unsaved_changes.message"));
			ImGui.spacing();
			if (ImGui.button(BBTexts.get("beatblock.common.save"))) {
				var choice = presenter.unsavedChanges().chooseSave(presenter.hasProjectPath());
				if (choice == UnsavedChangesCoordinator.SaveChoice.SAVE_AS) {
					showUnsavedDialog = false;
					awaitingSaveAsForUnsavedGate = true;
					requestSaveProjectAs();
				} else if (choice == UnsavedChangesCoordinator.SaveChoice.SAVE) {
					var outcome = presenter.save();
					showPresenterResult(outcome.result());
					if (outcome.ok()) {
						continuePendingLifecycleAction(
							presenter.unsavedChanges().continueAfterSuccessfulSave());
					}
				}
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.common.dont_save"))) {
				continuePendingLifecycleAction(presenter.unsavedChanges().confirmDiscard());
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##unsaved")) {
				presenter.unsavedChanges().cancel();
				showUnsavedDialog = false;
				awaitingSaveAsForUnsavedGate = false;
			}
		}
		ImGui.end();
	}

	private static void showPresenterResult(com.beatblock.ui.presenter.PresenterResult result) {
		if (result == null || result.messageOrEmpty().isBlank()) return;
		if (result.ok()) ToastNotificationSystem.showSuccess(result.messageOrEmpty());
		else ToastNotificationSystem.showError(result.messageOrEmpty());
	}

	private static void panelToggleItem(String label, ImBoolean open) {
		boolean v = open.get();
		if (ImGui.menuItem(label, null, v)) {
			open.set(!v);
		}
	}

	private void renderImportDialog() {
		if (!showImportDialog) return;
		ImGui.setNextWindowSize(400, 0);
		if (ImGui.begin(BBTexts.get("beatblock.dialog.import_music"), ImGuiWindowFlags.AlwaysAutoResize)) {
			ImGui.text(BBTexts.get("beatblock.dialog.wav_path"));
			ImGui.setNextItemWidth(-96f);
			ImGui.inputText("##path", importPath);
			ImGui.sameLine();
			boolean browseBusy = com.beatblock.ui.util.NativeFileDialogs.isDialogOpen();
			if (browseBusy) ImGui.beginDisabled();
			if (ImGui.button(BBTexts.get("beatblock.audio.browse") + "##importBrowse", 84f, 0f)) {
				com.beatblock.ui.util.NativeFileDialogs.openAudioFileAsync(
					importPath.get(),
					chosen -> {
						importPath.set(chosen);
						importDialogMessage = "";
					},
					err -> importDialogMessage = err
				);
			}
			if (browseBusy) ImGui.endDisabled();
			if (ImGui.button(BBTexts.get("beatblock.common.import"))) {
				var result = presenter.importAudio(importPath.get());
				importDialogMessage = result.messageOrEmpty();
				if (result.ok()) {
					showImportDialog = false;
					showPresenterResult(result);
				}
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.common.cancel"))) {
				showImportDialog = false;
			}
			if (!importDialogMessage.isBlank()) {
				ImGui.spacing();
				ImGui.textWrapped(importDialogMessage);
			}
		}
		ImGui.end();
	}

	private void renderOpenProjectDialog() {
		if (!showOpenProjectDialog) return;
		ImGui.setNextWindowSize(460, 0);
		if (ImGui.begin(BBTexts.get("beatblock.dialog.open_project"), ImGuiWindowFlags.AlwaysAutoResize)) {
			ImGui.text(BBTexts.get("beatblock.dialog.project_path"));
			ImGui.setNextItemWidth(-96f);
			ImGui.inputText("##openOscPath", openProjectPath);
			ImGui.sameLine();
			boolean browseBusy = com.beatblock.ui.util.NativeFileDialogs.isDialogOpen();
			if (browseBusy) ImGui.beginDisabled();
			if (ImGui.button(BBTexts.get("beatblock.audio.browse") + "##openOscBrowse", 84f, 0f)) {
				com.beatblock.ui.util.NativeFileDialogs.openProjectFileAsync(
					openProjectPath.get(),
					chosen -> {
						openProjectPath.set(chosen);
						projectDialogMessage = "";
					},
					err -> projectDialogMessage = err
				);
			}
			if (browseBusy) ImGui.endDisabled();
			if (ImGui.button(BBTexts.get("beatblock.common.open"))) {
				var result = presenter.openProject(openProjectPath.get());
				projectDialogMessage = result.messageOrEmpty();
				if (result.ok()) {
					showOpenProjectDialog = false;
					showPresenterResult(result);
					requestPendingWorldWriteConfirmation();
				}
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##openOsc")) {
				showOpenProjectDialog = false;
			}
			if (!projectDialogMessage.isBlank()) {
				ImGui.spacing();
				ImGui.textWrapped(projectDialogMessage);
			}
		}
		ImGui.end();
	}

	private void requestPendingWorldWriteConfirmation() {
		var plan = presenter.pendingWorldWritePlan();
		if (plan == null) {
			return;
		}
		worldWriteConfirm.request(
			plan,
			() -> showPresenterResult(presenter.confirmPendingWorldWrite()),
			presenter::cancelPendingWorldWrite
		);
	}

	private void renderSaveProjectDialog() {
		if (!showSaveProjectDialog) return;
		ImGui.setNextWindowSize(460, 0);
		if (ImGui.begin(BBTexts.get("beatblock.dialog.save_project"), ImGuiWindowFlags.AlwaysAutoResize)) {
			ImGui.text(BBTexts.get("beatblock.dialog.save_path"));
			ImGui.setNextItemWidth(-96f);
			ImGui.inputText("##saveOscPath", saveProjectPath);
			ImGui.sameLine();
			boolean browseBusy = com.beatblock.ui.util.NativeFileDialogs.isDialogOpen();
			if (browseBusy) ImGui.beginDisabled();
			if (ImGui.button(BBTexts.get("beatblock.audio.browse") + "##saveOscBrowse", 84f, 0f)) {
				com.beatblock.ui.util.NativeFileDialogs.saveProjectFileAsync(
					saveProjectPath.get(),
					chosen -> {
						saveProjectPath.set(chosen);
						projectDialogMessage = "";
					},
					err -> projectDialogMessage = err
				);
			}
			if (browseBusy) ImGui.endDisabled();
			if (ImGui.button(BBTexts.get("beatblock.common.save"))) {
				var result = presenter.saveAs(saveProjectPath.get());
				projectDialogMessage = result.messageOrEmpty();
				if (result.ok()) {
					showSaveProjectDialog = false;
					showPresenterResult(result);
					if (awaitingSaveAsForUnsavedGate || presenter.unsavedChanges().hasPending()) {
						continuePendingLifecycleAction(
							presenter.unsavedChanges().continueAfterSuccessfulSave());
					}
				}
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.common.cancel") + "##saveOsc")) {
				showSaveProjectDialog = false;
				if (awaitingSaveAsForUnsavedGate) {
					presenter.unsavedChanges().cancel();
					awaitingSaveAsForUnsavedGate = false;
				}
			}
			if (!projectDialogMessage.isBlank()) {
				ImGui.spacing();
				ImGui.textWrapped(projectDialogMessage);
			}
		}
		ImGui.end();
	}

	private void renderShortcutsDialog() {
		if (!showShortcutsDialog) return;
		ImGui.setNextWindowSize(460, 0);
		if (ImGui.begin(BBTexts.get("beatblock.dialog.shortcuts"), ImGuiWindowFlags.AlwaysAutoResize)) {
			var snapshot = com.beatblock.ui.preferences.ShortcutOverviewBuilder.buildCurrent();
			ImGui.textWrapped(BBTexts.get("beatblock.dialog.shortcuts.hint"));
			ImGui.spacing();
			if (snapshot.hasConflicts()) {
				for (String err : snapshot.conflictMessages()) {
					ImGui.textColored(1f, 0.45f, 0.45f, 1f, "⚠ " + err);
				}
				ImGui.spacing();
			}
			if (ImGui.beginChild("##shortcutsList", 0f, 260f, true)) {
				for (var row : snapshot.rows()) {
					ImGui.text(row.label());
					ImGui.sameLine(260f);
					if (row.customized()) {
						ImGui.textColored(0.45f, 0.85f, 1f, 1f, row.currentChord());
					} else {
						ImGui.textDisabled(row.currentChord());
					}
				}
			}
			ImGui.endChild();
			ImGui.spacing();
			if (ImGui.button(BBTexts.get("beatblock.dialog.shortcuts.customize"))) {
				showShortcutsDialog = false;
				panels.preferences.set(true);
			}
			ImGui.sameLine();
			if (ImGui.button(BBTexts.get("beatblock.common.close") + "##shortcutsClose")) {
				showShortcutsDialog = false;
			}
		}
		ImGui.end();
	}

	private void renderAboutDialog() {
		if (!showAboutDialog) return;
		ImGui.setNextWindowSize(360, 0);
		if (ImGui.begin(BBTexts.get("beatblock.dialog.about"), ImGuiWindowFlags.AlwaysAutoResize)) {
			ImGui.text(BBTexts.get("beatblock.common.brand"));
			ImGui.text(BBTexts.get("beatblock.about.tagline"));
			ImGui.spacing();
			ImGui.textWrapped(BBTexts.get("beatblock.about.description"));
			ImGui.spacing();
			ImGui.text(BBTexts.get("beatblock.about.powered_by"));
			ImGui.spacing();
			if (ImGui.button(BBTexts.get("beatblock.common.ok"))) {
				showAboutDialog = false;
			}
		}
		ImGui.end();
	}
}
