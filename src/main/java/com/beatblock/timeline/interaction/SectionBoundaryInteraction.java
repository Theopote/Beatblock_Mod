package com.beatblock.timeline.interaction;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanEditor;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CommandRollbackFailedException;
import com.beatblock.timeline.command.DocumentSnapshotCommand;
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.marker.SectionMarkerStructureBridge;
import com.beatblock.timeline.rendering.ChoreographyMusicalStructureRenderer;
import com.beatblock.timeline.rendering.ChoreographySectionBandRenderer;
import com.beatblock.timeline.rendering.SectionEditPopupCoordinator;
import com.beatblock.timeline.rendering.TimelineLayout;
import imgui.ImGui;
import imgui.flag.ImGuiHoveredFlags;
import imgui.flag.ImGuiKey;
import org.jspecify.annotations.Nullable;

/**
 * Choreography section band & boundary drag interaction handler.
 * <p>
 * BB-328: drag updates preview only; mouse release commits Plan / markers / compile
 * through {@link DocumentSnapshotCommand} as one Undo.
 */
final class SectionBoundaryInteraction {

	private SectionBoundaryInteraction() {}

	static void begin(Timeline timeline, InteractionState interactionState, int boundaryIndex) {
		if (interactionState == null || timeline == null || boundaryIndex < 1) return;
		var plan = ChoreographyPlanStore.loadPlan(timeline);
		if (plan == null || boundaryIndex >= plan.sections().size()) return;
		if (!ChoreographyPlanEditor.canMoveBoundary(plan, boundaryIndex)) return;
		double startSeconds = plan.sections().get(boundaryIndex).startSeconds();
		interactionState.setMode(InteractionMode.SECTION_BOUNDARY_DRAG);
		interactionState.setSectionBoundaryIndex(boundaryIndex);
		interactionState.setSectionBoundaryDragStartSeconds(startSeconds);
		interactionState.setSectionBoundaryPreviewSeconds(startSeconds);
	}

	static void handleActiveDrag(
		Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		TimelineViewState viewState,
		InteractionState interactionState,
		TimelineLayout layout,
		float mx
	) {
		boolean cancelRequested = ImGui.isKeyPressed(ImGuiKey.Escape)
			|| (!ImGui.isMouseDown(0) && !ImGui.isMouseReleased(0));
		update(
			timeline,
			timelineEditor,
			viewState,
			interactionState,
			layout,
			mx,
			cancelRequested,
			ImGui.isMouseReleased(0)
		);
	}

	static void update(
		Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		TimelineViewState viewState,
		InteractionState interactionState,
		TimelineLayout layout,
		float mx,
		boolean cancelRequested,
		boolean mouseReleased
	) {
		if (cancelRequested) {
			cancel(timeline, interactionState);
			return;
		}
		int boundaryIndex = interactionState.getSectionBoundaryIndex();
		var plan = ChoreographyPlanStore.loadPlan(timeline);
		if (plan == null || boundaryIndex < 1 || boundaryIndex >= plan.sections().size()) {
			interactionState.setMode(InteractionMode.NONE);
			interactionState.clearActive();
			return;
		}
		// Preview only — never save authoritative Plan while dragging (BB-328).
		double newTime = viewState.screenToTime(mx - layout.contentLeft);
		ChoreographyPlan previewPlan = ChoreographyPlanEditor.moveSectionBoundary(plan, boundaryIndex, newTime);
		double previewTime = previewPlan.sections().get(boundaryIndex).startSeconds();
		interactionState.setSectionBoundaryPreviewSeconds(previewTime);

		if (mouseReleased) {
			try {
				double originalTime = interactionState.getSectionBoundaryDragStartSeconds();
				if (Math.abs(previewTime - originalTime) > 1e-6) {
					commitBoundaryRecompile(
						timeline, timelineEditor, plan, boundaryIndex, originalTime, previewTime);
					if (timelineEditor != null) {
						timelineEditor.syncClockDuration();
					}
				}
			} finally {
				interactionState.setMode(InteractionMode.NONE);
				interactionState.clearActive();
			}
		}
	}

	/**
	 * Commit boundary via {@link DocumentSnapshotCommand}: Plan save, marker projection,
	 * and compile as one Undo (BB-328).
	 */
	static void commitBoundaryRecompile(
		@Nullable Timeline timeline,
		@Nullable TimelineEditor timelineEditor,
		ChoreographyPlan planAtDragStart,
		int boundaryIndex,
		double originalTime,
		double finalTime
	) {
		if (timeline == null || planAtDragStart == null) {
			return;
		}
		CommandManager commands = resolveCommandManager(timelineEditor);
		if (commands == null
			|| commands.isHistoryCorrupt()
			|| commands.hasPendingDocumentTransaction()) {
			return;
		}

		ChoreographyPlan planAtFinal = ChoreographyPlanEditor.moveSectionBoundary(
			planAtDragStart, boundaryIndex, finalTime);
		BuildLayerManager layerManager = currentLayerManager();
		DocumentSnapshotCommand<Boolean> command;
		try {
			command = DocumentSnapshotCommand.runAndCapture(timeline, layerManager, () -> {
				ChoreographyPlanStore.save(
					timeline, planAtFinal, ChoreographyPlanStore.loadConfig(timeline));
				SectionMarkerStructureBridge.projectPlanBoundaryOntoMarkers(
					timeline, originalTime, finalTime);
				ChoreographyPlanCompiler.compileAll(
					timeline, planAtFinal, ChoreographyCompileOptions.smartAutoMap(), layerManager);
				return Boolean.TRUE;
			});
		} catch (CommandRollbackFailedException dualFailure) {
			commands.reportRollbackFailed(dualFailure);
			throw dualFailure;
		}
		boolean committed;
		try {
			committed = commands.execute(command);
		} catch (CommandRollbackFailedException dualFailure) {
			throw dualFailure;
		}
		if (!committed && command.documentChanged() && commands.isHistoryCorrupt()) {
			throw new CommandRollbackFailedException(
				"section-boundary commit refused with corrupt history");
		}
	}

	/**
	 * Test / thin entry: commit a plan recompile through {@link DocumentSnapshotCommand}
	 * using the live editor CommandManager when available.
	 */
	static void recompileWithDocumentSnapshot(Timeline timeline, ChoreographyPlan plan) {
		TimelineEditor editor = resolveTimelineEditor();
		CommandManager commands = resolveCommandManager(editor);
		BuildLayerManager layerManager = currentLayerManager();
		if (commands == null) {
			// Fallback for fixtures without editor: still use DocumentSnapshotCommand restore.
			DocumentSnapshotCommand.runAndCapture(timeline, layerManager, () -> {
				ChoreographyPlanCompiler.compileAll(
					timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layerManager);
				return Boolean.TRUE;
			});
			return;
		}
		if (commands.isHistoryCorrupt() || commands.hasPendingDocumentTransaction()) {
			return;
		}
		DocumentSnapshotCommand<Boolean> command = DocumentSnapshotCommand.runAndCapture(
			timeline,
			layerManager,
			() -> {
				ChoreographyPlanCompiler.compileAll(
					timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layerManager);
				return Boolean.TRUE;
			}
		);
		commands.execute(command);
	}

	/** Reverts an in-progress section boundary drag; Plan was never mutated during preview. */
	static void cancel(@Nullable Timeline timeline, @Nullable InteractionState interactionState) {
		if (interactionState == null) return;
		interactionState.setMode(InteractionMode.NONE);
		interactionState.clearActive();
	}

	static void renderHoverAndCursor(
		Timeline timeline,
		TimelineViewState viewState,
		InteractionState interactionState,
		TimelineLayout layout,
		ChoreographySectionHitTest.Hit sectionHit,
		float mx,
		float my
	) {
		if (interactionState != null
			&& interactionState.getMode() == InteractionMode.SECTION_BOUNDARY_DRAG
			&& viewState != null
			&& layout != null) {
			float x = layout.contentLeft
				+ viewState.timeToScreen(interactionState.getSectionBoundaryPreviewSeconds());
			float top = layout.rulerTop;
			float bottom = layout.contentTop + layout.contentHeight;
			ImGui.getWindowDrawList().addLine(x, top, x, bottom, 0xFF_FF_AA_44, 2f);
		}
		if (interactionState != null && interactionState.getMode() != InteractionMode.NONE) return;
		int hoverFlags = ImGuiHoveredFlags.AllowWhenBlockedByActiveItem | ImGuiHoveredFlags.AllowWhenBlockedByPopup;
		if (sectionHit.kind() != ChoreographySectionHitTest.HitKind.NONE) {
			ChoreographyPlan sectionPlan = ChoreographyPlanStore.loadPlan(timeline);
			ChoreographySectionBandRenderer.applyHoverCursor(sectionPlan, sectionHit);
			if (ImGui.isWindowHovered(hoverFlags)) {
				ChoreographySectionBandRenderer.renderHoverTooltip(timeline, sectionHit);
			}
		} else if (layout.rulerContains(mx, my) && ImGui.isWindowHovered(hoverFlags)) {
			ChoreographyPlan phrasePlan = ChoreographyPlanStore.loadPlan(timeline);
			if (phrasePlan != null) {
				ChoreographyMusicalStructureRenderer.applyPhraseHoverCursor(phrasePlan, viewState, layout, mx, my);
			}
			ChoreographyMusicalStructureRenderer.renderPhraseHoverTooltip(timeline, viewState, layout, mx, my);
		}
	}

	static boolean tryHandleLeftClick(
		boolean alt,
		Timeline timeline,
		TimelineViewState viewState,
		InteractionState interactionState,
		TimelineLayout layout,
		ChoreographySectionHitTest.Hit sectionHit,
		float mx,
		float my
	) {
		if (alt) return false;
		if (sectionHit.isBoundary()) {
			begin(timeline, interactionState, sectionHit.boundaryIndex());
			return true;
		}
		if (sectionHit.isBody()) {
			SectionEditPopupCoordinator.requestOpen(sectionHit.sectionIndex());
			return true;
		}
		int phraseSectionIndex = ChoreographyMusicalStructureRenderer.resolveSectionIndexForPhraseClick(
			timeline, viewState, layout, mx, my
		);
		if (phraseSectionIndex >= 0) {
			SectionEditPopupCoordinator.requestOpen(phraseSectionIndex);
			return true;
		}
		return false;
	}

	static boolean tryOpenSectionContextOnRightClick(
		Timeline timeline,
		TimelineViewState viewState,
		TimelineLayout layout,
		ChoreographySectionHitTest.Hit sectionHit,
		float mx,
		float my
	) {
		if (sectionHit.isBody()) {
			SectionEditPopupCoordinator.requestOpen(sectionHit.sectionIndex());
			return true;
		}
		int phraseSectionIndex = ChoreographyMusicalStructureRenderer.resolveSectionIndexForPhraseClick(
			timeline, viewState, layout, mx, my
		);
		if (phraseSectionIndex >= 0) {
			SectionEditPopupCoordinator.requestOpen(phraseSectionIndex);
			return true;
		}
		return false;
	}

	private static @Nullable BuildLayerManager currentLayerManager() {
		var ctx = BeatBlock.getContextOrNull();
		return ctx != null ? ctx.buildLayerManager() : null;
	}

	private static @Nullable TimelineEditor resolveTimelineEditor() {
		var ctx = BeatBlock.getContextOrNull();
		return ctx != null ? ctx.timelineEditor() : null;
	}

	private static @Nullable CommandManager resolveCommandManager(@Nullable TimelineEditor editor) {
		if (editor != null) {
			return editor.getCommandManager();
		}
		var ctx = BeatBlock.getContextOrNull();
		return ctx != null ? ctx.commandManager() : null;
	}
}
