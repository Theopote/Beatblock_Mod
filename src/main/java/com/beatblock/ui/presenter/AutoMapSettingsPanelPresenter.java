package com.beatblock.ui.presenter;

import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.audio.analysis.MusicAnalysisAsset;
import com.beatblock.audio.analysis.MusicAnalysisAssetResolver;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CommandRollbackFailedException;
import com.beatblock.timeline.command.SmartAutoMapGenerateCommand;
import com.beatblock.timeline.generation.GenerationReapplyGuard;
import com.beatblock.ui.i18n.BBTexts;

import java.util.List;
import java.util.function.Supplier;

/**
 * Smart Auto-Map 设置弹窗业务逻辑。
 */
public final class AutoMapSettingsPanelPresenter {

	public record GenerateOutcome(
		PresenterResult result,
		SmartAutoMapEngine.AutoMapResult autoMapResult
	) {}

	private final Supplier<BeatBlockContext> context;

	public AutoMapSettingsPanelPresenter(Supplier<BeatBlockContext> context) {
		this.context = context;
	}

	public MusicAnalysisAsset resolveMusicAnalysis() {
		BeatBlockContext ctx = context.get();
		return MusicAnalysisAssetResolver.resolve(ctx.timeline(), ctx.audioAnalysisEngine());
	}

	public Timeline timeline() {
		return context.get().timeline();
	}

	public List<StageTargetOption> listStageTargets() {
		var engine = context.get().blockAnimationEngine();
		StageObjectSystem system = engine != null ? engine.getStageObjectSystem() : null;
		return StageTargetOption.fromSystem(system);
	}

	public void applyDefaultTargets(AutoMapSettings settings) {
		if (settings == null) return;
		if (!settings.getTargetObjectIds().isEmpty()) return;
		settings.setTargetObjectIds(StageTargetOption.defaultTargetIds(listStageTargets()));
	}

	public String generateBlockedReason() {
		if (resolveMusicAnalysis() == null) {
			return BBTexts.get("beatblock.message.import_music_first");
		}
		if (timeline() == null) {
			return BBTexts.get("beatblock.message.timeline_unavailable");
		}
		CommandManager commands = context.get().commandManager();
		if (commands != null && commands.isHistoryCorrupt()) {
			String reason = commands.historyCorruptReason();
			return reason != null && !reason.isBlank()
				? BBTexts.get("beatblock.edit.history_corrupt_with_reason", reason)
				: BBTexts.get("beatblock.edit.history_corrupt");
		}
		if (commands != null && commands.hasPendingDocumentTransaction()) {
			return BBTexts.get("beatblock.automap.generate_refused");
		}
		return null;
	}

	public boolean canGenerate() {
		return generateBlockedReason() == null;
	}

	public boolean smartAutoMapRequiresConfirmation() {
		return GenerationReapplyGuard.requiresConfirmation(timeline(), GenerationReapplyGuard.Kind.SMART_AUTO_MAP);
	}

	public int smartAutoMapAffectedEventCount() {
		return GenerationReapplyGuard.affectedEventCount(timeline(), GenerationReapplyGuard.Kind.SMART_AUTO_MAP);
	}

	public GenerateOutcome generate(AutoMapSettings settings) {
		String blocked = generateBlockedReason();
		if (blocked != null) {
			return new GenerateOutcome(PresenterResult.failure(blocked), null);
		}
		MusicAnalysisAsset analysis = resolveMusicAnalysis();
		BeatBlockContext ctx = context.get();
		Timeline timeline = timeline();
		BuildLayerManager layers = null;
		var engine = ctx.blockAnimationEngine();
		if (engine != null) {
			layers = engine.getBuildLayerManager();
		}
		SmartAutoMapEngine.AutoMapResult result;
		CommandManager commands = ctx.commandManager();
		if (commands != null) {
			// Re-check immediately before mutation (BB-212).
			if (commands.isHistoryCorrupt()) {
				return new GenerateOutcome(
					PresenterResult.failure(generateBlockedReason()),
					null
				);
			}
			SmartAutoMapGenerateCommand command;
				try {
					command = SmartAutoMapGenerateCommand.runAndCapture(
						analysis.featureTimeline(), settings, timeline, layers);
				} catch (CommandRollbackFailedException dualFailure) {
					// BB-316: dual failure happens before execute — still mark history corrupt.
					commands.reportRollbackFailed(dualFailure);
					return new GenerateOutcome(
						PresenterResult.failure(historyCorruptMessage(commands)),
						null
					);
				} catch (RuntimeException failure) {
					// BB-326: ordinary fail + successful Before restore — retryable, not corrupt.
					return new GenerateOutcome(
						PresenterResult.failure(ordinaryFailureMessage(failure)),
						null
					);
				}
				boolean committed;
				try {
					committed = commands.execute(command);
				} catch (CommandRollbackFailedException dualFailure) {
					return new GenerateOutcome(
						PresenterResult.failure(historyCorruptMessage(commands)),
						command.result()
					);
				} catch (RuntimeException failure) {
					return new GenerateOutcome(
						PresenterResult.failure(ordinaryFailureMessage(failure)),
						command.result()
					);
				}
			if (!committed) {
				// No-op generate refuses history without corrupting it (BB-227).
				if (!command.documentChanged()) {
					return new GenerateOutcome(
						PresenterResult.success(BBTexts.get("beatblock.automap.generate_no_changes")),
						command.result()
					);
				}
				if (commands.isHistoryCorrupt()) {
					return new GenerateOutcome(
						PresenterResult.failure(BBTexts.get("beatblock.edit.history_corrupt")),
						command.result()
					);
				}
				return new GenerateOutcome(
					PresenterResult.failure(BBTexts.get("beatblock.automap.generate_refused")),
					command.result()
				);
			}
			result = command.result();
		} else {
			// A-04 / R3 residual: refuse bare generate without CommandManager snapshot protection.
			return new GenerateOutcome(
				PresenterResult.failure(BBTexts.get("beatblock.automap.generate_refused")),
				null
			);
		}
		var editor = ctx.timelineEditor();
		if (editor != null) {
			editor.syncClockDuration();
		}
		return new GenerateOutcome(PresenterResult.success(""), result);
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
		return BBTexts.get("beatblock.automap.generate_failed", detail);
	}
}
