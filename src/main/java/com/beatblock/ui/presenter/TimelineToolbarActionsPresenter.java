package com.beatblock.ui.presenter;

import com.beatblock.automap.AutoMapConfigFactory;
import com.beatblock.automap.AutoMapGenerator;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.binding.AnimationBindingEngine;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CommandRollbackFailedException;
import com.beatblock.timeline.command.DocumentSnapshotCommand;
import com.beatblock.timeline.generation.StepSequenceBaker;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.presenter.RhythmDropPanelPresenter.GenerateRequest;
import net.minecraft.util.math.Vec3d;

import java.util.function.Supplier;

/**
 * 时间线工具栏生成动作：Binding Map、Auto Map、STEP 烘焙。
 */
public final class TimelineToolbarActionsPresenter {

	public record ActionOutcome(String message, boolean success, int count) {}

	private final Supplier<Timeline> timeline;
	private final Supplier<TimelineEditor> timelineEditor;
	private final Supplier<Vec3d> cameraPosition;
	private final RhythmDropPanelPresenter rhythmDropPresenter;

	public TimelineToolbarActionsPresenter(
		Supplier<Timeline> timeline,
		Supplier<TimelineEditor> timelineEditor,
		Supplier<Vec3d> cameraPosition
	) {
		this(timeline, timelineEditor, cameraPosition, PresenterFactories.rhythmDropPanelPresenter());
	}

	TimelineToolbarActionsPresenter(
		Supplier<Timeline> timeline,
		Supplier<TimelineEditor> timelineEditor,
		Supplier<Vec3d> cameraPosition,
		RhythmDropPanelPresenter rhythmDropPresenter
	) {
		this.timeline = timeline;
		this.timelineEditor = timelineEditor;
		this.cameraPosition = cameraPosition;
		this.rhythmDropPresenter = rhythmDropPresenter;
	}

	public ActionOutcome runBindingMap() {
		Timeline current = timeline.get();
		if (current == null) {
			return new ActionOutcome(BBTexts.get("beatblock.message.binding_map_skipped"), false, -1);
		}
		int count = AnimationBindingEngine.applyRules(current, TimelineTrackMeta.ROW_ANIM_BLOCK, true);
		syncClockDuration();
		return new ActionOutcome(BBTexts.get("beatblock.message.binding_map_generated", count), count > 0, count);
	}

	public ActionOutcome runAutoMap() {
		Timeline current = timeline.get();
		if (current == null) {
			return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_skipped"), false, -1);
		}
		TimelineEditor editor = timelineEditor.get();
		if (editor == null) {
			return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_refused"), false, -1);
		}
		CommandManager commands = editor.getCommandManager();
		if (commands.isHistoryCorrupt()) {
			return new ActionOutcome(historyCorruptMessage(commands), false, -1);
		}
		if (commands.hasPendingDocumentTransaction()) {
			return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_refused"), false, -1);
		}

		BuildLayerManager layers = resolveLayerManager();
		var config = AutoMapConfigFactory.forToolbar();
		DocumentSnapshotCommand<Integer> command;
		try {
			command = DocumentSnapshotCommand.runAndCapture(
				current,
				layers,
				() -> AutoMapGenerator.generate(current, config, true)
			);
		} catch (CommandRollbackFailedException dualFailure) {
			commands.reportRollbackFailed(dualFailure);
			return new ActionOutcome(historyCorruptMessage(commands), false, -1);
		} catch (RuntimeException failure) {
			return new ActionOutcome(ordinaryFailureMessage(failure), false, -1);
		}

		boolean committed;
		try {
			committed = commands.execute(command);
		} catch (CommandRollbackFailedException dualFailure) {
			return new ActionOutcome(historyCorruptMessage(commands), false, -1);
		} catch (RuntimeException failure) {
			return new ActionOutcome(ordinaryFailureMessage(failure), false, -1);
		}
		if (!committed) {
			if (!command.documentChanged()) {
				return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_no_changes"), true, 0);
			}
			if (commands.isHistoryCorrupt()) {
				return new ActionOutcome(historyCorruptMessage(commands), false, -1);
			}
			return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_refused"), false, -1);
		}

		// BB-330: success follows commit, not event count.
		int count = command.result() != null ? command.result() : 0;
		syncClockDuration();
		if (count > 0) {
			return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_generated", count), true, count);
		}
		return new ActionOutcome(BBTexts.get("beatblock.message.auto_map_empty_ok"), true, 0);
	}

	public ActionOutcome runGenerateRhythmDrops() {
		var outcome = rhythmDropPresenter.generateFromSelectionWithDefaults();
		PresenterResult result = outcome.result();
		syncClockDuration();
		return new ActionOutcome(
			result.messageOrEmpty().isBlank()
				? (result.ok()
					? BBTexts.get("beatblock.message.rhythm_drop_ok")
					: BBTexts.get("beatblock.message.rhythm_drop_failed"))
				: result.messageOrEmpty(),
			result.ok(),
			rhythmDropPresenter.viewState().selectionCount()
		);
	}

	public ActionOutcome runGenerateRhythmDrops(GenerateRequest request) {
		var outcome = rhythmDropPresenter.generateFromSelection(request);
		PresenterResult result = outcome.result();
		syncClockDuration();
		return new ActionOutcome(
			result.messageOrEmpty().isBlank()
				? (result.ok()
					? BBTexts.get("beatblock.message.rhythm_drop_ok")
					: BBTexts.get("beatblock.message.rhythm_drop_failed"))
				: result.messageOrEmpty(),
			result.ok(),
			rhythmDropPresenter.viewState().selectionCount()
		);
	}

	public ActionOutcome runBakeStepSequences() {
		Timeline current = timeline.get();
		if (current == null) {
			return new ActionOutcome(BBTexts.get("beatblock.message.bake_step_skipped"), false, 0);
		}
		TimelineEditor editor = timelineEditor.get();
		Vec3d camera = cameraPosition != null ? cameraPosition.get() : Vec3d.ZERO;
		StepSequenceBaker.BakeResult result = StepSequenceBaker.bake(
			current,
			editor != null ? editor.getCommandManager() : null,
			camera != null ? camera : Vec3d.ZERO
		);
		syncClockDuration();
		if (result.stepEventsBaked() <= 0) {
			String detail = result.stepEventsSkipped() > 0
				? BBTexts.get("beatblock.message.bake_step_detail_skipped", result.stepEventsSkipped())
				: BBTexts.get("beatblock.message.bake_step_detail_none");
			return new ActionOutcome(BBTexts.get("beatblock.message.bake_step_nothing", detail), false, 0);
		}
		return new ActionOutcome(
			BBTexts.get(
				"beatblock.message.bake_step_ok",
				result.stepEventsBaked(),
				result.burstEventsCreated()
			),
			true,
			result.burstEventsCreated()
		);
	}

	private BuildLayerManager resolveLayerManager() {
		var ctx = com.beatblock.BeatBlock.getContextOrNull();
		return ctx != null ? ctx.buildLayerManager() : null;
	}

	private void syncClockDuration() {
		TimelineEditor editor = timelineEditor.get();
		if (editor != null) {
			editor.syncClockDuration();
		}
	}

	private static String historyCorruptMessage(CommandManager commands) {
		String reason = commands.historyCorruptReason();
		return reason != null && !reason.isBlank()
			? BBTexts.get("beatblock.edit.history_corrupt_with_reason", reason)
			: BBTexts.get("beatblock.edit.history_corrupt");
	}

	private static String ordinaryFailureMessage(RuntimeException failure) {
		String detail = failure.getMessage();
		if (detail == null || detail.isBlank()) {
			detail = failure.getClass().getSimpleName();
		}
		return BBTexts.get("beatblock.message.auto_map_failed", detail);
	}
}
