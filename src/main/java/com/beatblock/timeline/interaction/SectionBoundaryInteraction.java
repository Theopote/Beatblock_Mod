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
import com.beatblock.timeline.editor.InteractionMode;
import com.beatblock.timeline.editor.InteractionState;
import com.beatblock.timeline.editor.TimelineViewState;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CommandRollbackFailedException;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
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
 * Supports Esc / focus-loss cancellation that cleanly restores the pre-drag boundary time.
 */
final class SectionBoundaryInteraction {

	private SectionBoundaryInteraction() {}

	static void begin(Timeline timeline, InteractionState interactionState, int boundaryIndex) {
		if (interactionState == null || timeline == null || boundaryIndex < 1) return;
		var plan = ChoreographyPlanStore.loadPlan(timeline);
		if (plan == null || boundaryIndex >= plan.sections().size()) return;
		if (!ChoreographyPlanEditor.canMoveBoundary(plan, boundaryIndex)) return;
		interactionState.setMode(InteractionMode.SECTION_BOUNDARY_DRAG);
		interactionState.setSectionBoundaryIndex(boundaryIndex);
		interactionState.setSectionBoundaryDragStartSeconds(plan.sections().get(boundaryIndex).startSeconds());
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
		double newTime = viewState.screenToTime(mx - layout.contentLeft);
		plan = ChoreographyPlanEditor.moveSectionBoundary(plan, boundaryIndex, newTime);
		ChoreographyPlanStore.save(timeline, plan, ChoreographyPlanStore.loadConfig(timeline));
		if (mouseReleased) {
			// R3-04: always leave drag mode even when compile throws — otherwise cancel()
			// can revert plan while leaving projected markers behind.
			try {
				double originalTime = interactionState.getSectionBoundaryDragStartSeconds();
				double finalTime = plan.sections().get(boundaryIndex).startSeconds();
				if (Math.abs(finalTime - originalTime) > 1e-6) {
					commitBoundaryRecompile(timeline, plan, boundaryIndex, originalTime, finalTime);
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
	 * Commit boundary: snapshot before marker projection, compile, and on failure abort
	 * plan + markers + tracks together (BB-301 / R3-04).
	 */
	static void commitBoundaryRecompile(
		Timeline timeline,
		ChoreographyPlan planAtFinal,
		int boundaryIndex,
		double originalTime,
		double finalTime
	) {
		BuildLayerManager layerManager = currentLayerManager();
		// Capture before marker projection so restore brings markers back with tracks.
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layerManager);
		double beforeDuration = timeline != null ? timeline.getDurationSeconds() : 0.0;
		boolean markersProjected = false;
		try {
			markersProjected = SectionMarkerStructureBridge.projectPlanBoundaryOntoMarkers(
				timeline, originalTime, finalTime);
			ChoreographyPlanCompiler.compileAll(
				timeline, planAtFinal, ChoreographyCompileOptions.smartAutoMap(), layerManager);
		} catch (RuntimeException | Error failure) {
			abortBoundaryCommit(
				timeline, layerManager, before, beforeDuration,
				planAtFinal, boundaryIndex, originalTime, finalTime, markersProjected, failure);
			throw failure;
		}
	}

	/**
	 * Snapshot + compile only (no marker projection). Used by unit tests to prove
	 * mid-compile restore without exercising marker bridge.
	 */
	static void recompileWithDocumentSnapshot(Timeline timeline, ChoreographyPlan plan) {
		BuildLayerManager layerManager = currentLayerManager();
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layerManager);
		double beforeDuration = timeline != null ? timeline.getDurationSeconds() : 0.0;
		try {
			ChoreographyPlanCompiler.compileAll(
				timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layerManager);
		} catch (RuntimeException | Error failure) {
			boolean restoreFailed = false;
			RuntimeException restoreError = null;
			try {
				if (!before.restore(timeline, layerManager) && timeline != null) {
					restoreFailed = true;
					restoreError = new IllegalStateException(
						"section-boundary compile rollback refused required binds");
					failure.addSuppressed(restoreError);
				}
				if (timeline != null) {
					timeline.setDurationSeconds(beforeDuration);
				}
			} catch (RuntimeException | Error rollbackFailure) {
				restoreFailed = true;
				restoreError = rollbackFailure instanceof RuntimeException runtime
					? runtime
					: new RuntimeException(rollbackFailure);
				failure.addSuppressed(restoreError);
			}
			raiseBoundaryDualFailureIfNeeded(failure, restoreFailed, restoreError);
			throw failure;
		}
	}

	/**
	 * Stepwise abort (R4-04 / R4-05): each compensating step runs in its own try so one
	 * failure cannot skip the rest. Reverse marker projection only when forward succeeded.
	 */
	private static void abortBoundaryCommit(
		Timeline timeline,
		@Nullable BuildLayerManager layerManager,
		GenerationDocumentSnapshot before,
		double beforeDuration,
		ChoreographyPlan planAtFinal,
		int boundaryIndex,
		double originalTime,
		double finalTime,
		boolean markersProjected,
		Throwable failure
	) {
		boolean restoreFailed = false;
		RuntimeException restoreError = null;
		try {
			if (!before.restore(timeline, layerManager) && timeline != null) {
				restoreFailed = true;
				restoreError = new IllegalStateException(
					"section-boundary compile rollback refused required binds");
				failure.addSuppressed(restoreError);
			}
		} catch (RuntimeException | Error rollbackFailure) {
			restoreFailed = true;
			restoreError = rollbackFailure instanceof RuntimeException runtime
				? runtime
				: new RuntimeException(rollbackFailure);
			failure.addSuppressed(restoreError);
		}
		if (timeline == null) {
			raiseBoundaryDualFailureIfNeeded(failure, restoreFailed, restoreError);
			return;
		}
		try {
			timeline.setDurationSeconds(beforeDuration);
		} catch (RuntimeException | Error rollbackFailure) {
			restoreFailed = true;
			failure.addSuppressed(rollbackFailure);
		}
		try {
			// Snapshot plan is the live-drag (final) plan — revert to drag-start.
			ChoreographyPlan current = ChoreographyPlanStore.loadPlan(timeline);
			ChoreographyPlan source = current != null ? current : planAtFinal;
			if (source != null && boundaryIndex >= 1 && boundaryIndex < source.sections().size()) {
				ChoreographyPlan aborted = ChoreographyPlanEditor.moveSectionBoundary(
					source, boundaryIndex, originalTime);
				ChoreographyPlanStore.save(
					timeline, aborted, ChoreographyPlanStore.loadConfig(timeline));
			}
		} catch (RuntimeException | Error rollbackFailure) {
			restoreFailed = true;
			failure.addSuppressed(rollbackFailure);
		}
		if (markersProjected) {
			try {
				SectionMarkerStructureBridge.projectPlanBoundaryOntoMarkers(
					timeline, finalTime, originalTime);
			} catch (RuntimeException | Error rollbackFailure) {
				restoreFailed = true;
				failure.addSuppressed(rollbackFailure);
			}
		}
		raiseBoundaryDualFailureIfNeeded(failure, restoreFailed, restoreError);
	}

	/** BB-316: dual failure on section-boundary abort enters CommandManager corrupt gate. */
	private static void raiseBoundaryDualFailureIfNeeded(
		Throwable failure,
		boolean restoreFailed,
		@Nullable RuntimeException restoreError
	) {
		if (!restoreFailed) {
			return;
		}
		RuntimeException primary = failure instanceof RuntimeException runtime
			? runtime
			: new RuntimeException(failure);
		CommandRollbackFailedException dual = new CommandRollbackFailedException(
			"section-boundary compile failed and snapshot restore also failed",
			primary
		);
		if (restoreError != null) {
			dual.addSuppressed(restoreError);
		}
		for (Throwable suppressed : failure.getSuppressed()) {
			if (suppressed != null && suppressed != restoreError) {
				dual.addSuppressed(suppressed);
			}
		}
		var ctx = BeatBlock.getContextOrNull();
		CommandManager commands = ctx != null ? ctx.commandManager() : null;
		if (commands != null) {
			commands.reportRollbackFailed(dual);
		}
		throw dual;
	}

	private static @Nullable BuildLayerManager currentLayerManager() {
		var ctx = BeatBlock.getContextOrNull();
		return ctx != null ? ctx.buildLayerManager() : null;
	}

	/** Reverts an in-progress section boundary drag back to its original timestamp. */
	static void cancel(@Nullable Timeline timeline, @Nullable InteractionState interactionState) {
		if (interactionState == null) return;
		if (timeline != null) {
			int boundaryIndex = interactionState.getSectionBoundaryIndex();
			ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
			if (plan != null && boundaryIndex >= 1 && boundaryIndex < plan.sections().size()) {
				double originalTime = interactionState.getSectionBoundaryDragStartSeconds();
				ChoreographyPlan restored = ChoreographyPlanEditor.moveSectionBoundary(plan, boundaryIndex, originalTime);
				ChoreographyPlanStore.save(timeline, restored, ChoreographyPlanStore.loadConfig(timeline));
			}
		}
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
		if (interactionState.getMode() != InteractionMode.NONE) return;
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
}
