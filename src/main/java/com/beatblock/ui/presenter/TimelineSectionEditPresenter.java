package com.beatblock.ui.presenter;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.choreography.ChoreographyLayer;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanEditor;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.SectionEditProfile;
import com.beatblock.automap.choreography.SectionPlanSource;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.SpatialMotifPhrase;
import com.beatblock.automap.choreography.SpatialMotifSelection;
import com.beatblock.automap.choreography.grammar.ChoreographyGrammarSelection;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.IntensityEnvelope;
import com.beatblock.automap.choreography.grammar.TimingPatternSpec;
import com.beatblock.automap.choreography.grammar.TriggerSpec;
import com.beatblock.automap.choreography.grammar.VariationSpec;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CommandRollbackFailedException;
import com.beatblock.timeline.command.DocumentSnapshotCommand;
import com.beatblock.ui.i18n.BBTexts;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 时间轴 section 编舞编辑业务逻辑。
 */
public final class TimelineSectionEditPresenter {

	public static final String[] MOTION_ANIMATION_IDS = {
		"pulse", "bounce", "slide", "spin", "fade"
	};

	public static final int SPATIAL_MOTIF_AUTO_INDEX = 0;
	public static final int SPATIAL_MOTIF_NONE_INDEX = 1;
	public static final SpatialMotifId[] SPATIAL_MOTIF_IDS = SpatialMotifId.values();

	public static final int GRAMMAR_TRIGGER_AUTO_INDEX = 0;
	public static final int[] GRAMMAR_TRIGGER_INTERVALS = { 2, 4, 8 };

	public static final int GRAMMAR_INTENSITY_AUTO_INDEX = 0;
	public static final String[] GRAMMAR_INTENSITY_CURVES = { "FLAT", "CRESCENDO" };

	public static final int GRAMMAR_VARIATION_AUTO_INDEX = 0;
	public static final String[] GRAMMAR_VARIATION_KINDS = { "NONE", "ALTERNATE_HEIGHT" };

	public static final List<SectionType> SECTION_TYPES = List.of(SectionType.values());

	public record SpatialMotifDropdownOption(int index, String labelKey) {}

	public static List<SpatialMotifDropdownOption> spatialMotifDropdownOptions() {
		List<SpatialMotifDropdownOption> options = new ArrayList<>(2 + SPATIAL_MOTIF_IDS.length);
		options.add(new SpatialMotifDropdownOption(SPATIAL_MOTIF_AUTO_INDEX, "beatblock.section_edit.spatial_motif.auto"));
		options.add(new SpatialMotifDropdownOption(SPATIAL_MOTIF_NONE_INDEX, "beatblock.section_edit.spatial_motif.none"));
		for (SpatialMotifId motifId : SPATIAL_MOTIF_IDS) {
			options.add(new SpatialMotifDropdownOption(
				options.size(),
				"beatblock.section_edit.spatial_motif." + motifId.name().toLowerCase(java.util.Locale.ROOT)
			));
		}
		return List.copyOf(options);
	}

	public static String[] spatialMotifDropdownLabels() {
		List<SpatialMotifDropdownOption> options = spatialMotifDropdownOptions();
		String[] labels = new String[options.size()];
		for (int i = 0; i < options.size(); i++) {
			labels[i] = BBTexts.get(options.get(i).labelKey());
		}
		return labels;
	}

	public static String[] grammarTriggerIntervalLabels() {
		String[] labels = new String[1 + GRAMMAR_TRIGGER_INTERVALS.length];
		labels[0] = BBTexts.get("beatblock.section_edit.grammar.trigger.auto");
		for (int i = 0; i < GRAMMAR_TRIGGER_INTERVALS.length; i++) {
			labels[i + 1] = BBTexts.get(
				"beatblock.section_edit.grammar.trigger.every_n",
				GRAMMAR_TRIGGER_INTERVALS[i]
			);
		}
		return labels;
	}

	public static String[] grammarIntensityLabels() {
		String[] labels = new String[1 + GRAMMAR_INTENSITY_CURVES.length];
		labels[0] = BBTexts.get("beatblock.section_edit.grammar.intensity.auto");
		for (int i = 0; i < GRAMMAR_INTENSITY_CURVES.length; i++) {
			labels[i + 1] = BBTexts.get(
				"beatblock.section_edit.grammar.intensity." + GRAMMAR_INTENSITY_CURVES[i].toLowerCase(java.util.Locale.ROOT)
			);
		}
		return labels;
	}

	public static String[] grammarVariationLabels() {
		String[] labels = new String[1 + GRAMMAR_VARIATION_KINDS.length];
		labels[0] = BBTexts.get("beatblock.section_edit.grammar.variation.auto");
		for (int i = 0; i < GRAMMAR_VARIATION_KINDS.length; i++) {
			labels[i + 1] = BBTexts.get(
				"beatblock.section_edit.grammar.variation." + GRAMMAR_VARIATION_KINDS[i].toLowerCase(java.util.Locale.ROOT)
			);
		}
		return labels;
	}

	public record SectionView(
		int index,
		String label,
		SectionType sectionType,
		double startSeconds,
		double endSeconds,
		double confidence,
		SectionPlanSource source,
		int accentCount,
		int phraseCount,
		int heroCount,
		int cameraCount,
		int vfxCount,
		@org.jspecify.annotations.Nullable SpatialMotifId spatialMotifId,
		@org.jspecify.annotations.Nullable String grammarMotionPreset,
		@org.jspecify.annotations.Nullable Integer grammarTriggerInterval
	) {}

	public record ApplyOutcome(PresenterResult result, int animationEvents, int cameraEvents, int vfxEvents) {}

	private final Supplier<BeatBlockContext> context;

	public TimelineSectionEditPresenter(Supplier<BeatBlockContext> context) {
		this.context = context;
	}

	public Timeline currentTimeline() {
		return context.get().timeline();
	}

	public String unavailableReason() {
		Timeline timeline = currentTimeline();
		if (timeline == null) {
			return BBTexts.get("beatblock.message.timeline_unavailable");
		}
		if (!ChoreographyPlanStore.hasPlan(timeline)) {
			return BBTexts.get("beatblock.section_edit.no_plan");
		}
		CommandManager commands = context.get().commandManager();
		if (commands != null && commands.isHistoryCorrupt()) {
			return historyCorruptMessage(commands);
		}
		return null;
	}

	public boolean canEdit() {
		return unavailableReason() == null;
	}

	public List<SectionView> listSections() {
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return List.of();
		List<SectionView> views = new ArrayList<>(plan.sections().size());
		for (int i = 0; i < plan.sections().size(); i++) {
			var section = plan.sections().get(i);
			ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, i);
			views.add(new SectionView(
				i,
				section.label().isBlank() ? section.sectionType().name() : section.label(),
				section.sectionType(),
				section.startSeconds(),
				section.endSeconds(),
				section.confidence(),
				section.source(),
				ChoreographyPlanEditor.motionPhrasesInSection(plan, i).size(),
				Math.max(
					ChoreographyPlanEditor.phraseLayerPhrasesInSection(plan, i).size(),
					ChoreographyPlanEditor.spatialMotifPhrasesInSection(plan, i).size()
				),
				ChoreographyPlanEditor.heroPhrasesInSection(plan, i).size(),
				ChoreographyPlanEditor.cameraPhrasesInSection(plan, i).size(),
				ChoreographyPlanEditor.vfxPhrasesInSection(plan, i).size(),
				resolveDisplayedSpatialMotif(plan, i),
				grammar != null ? grammar.motion().presetId() : null,
				resolveDisplayedTriggerInterval(grammar, plan.sections().get(i).sectionType())
			));
		}
		return views;
	}

	public SectionEditProfile loadEditProfile(int sectionIndex) {
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return SectionEditProfile.defaults(sectionIndex);
		SectionEditProfile existing = ChoreographyPlanEditor.editForSection(plan, sectionIndex);
		return existing != null ? existing : SectionEditProfile.defaults(sectionIndex);
	}

	public int resolveSpatialMotifDropdownIndex(int sectionIndex, SectionEditProfile profile) {
		if (profile != null && !profile.spatialMotifEnabled()) {
			return SPATIAL_MOTIF_NONE_INDEX;
		}
		if (profile != null && profile.spatialMotifIdOverride() != null) {
			return indexOfSpatialMotif(profile.spatialMotifIdOverride());
		}
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return SPATIAL_MOTIF_AUTO_INDEX;
		ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, sectionIndex);
		if (grammar != null) {
			return indexOfSpatialMotif(grammar.spatial().resolvedPattern());
		}
		SpatialMotifPhrase phrase = ChoreographyPlanEditor.primarySpatialMotifInSection(plan, sectionIndex);
		if (phrase == null) return SPATIAL_MOTIF_AUTO_INDEX;
		return indexOfSpatialMotif(phrase.motifId());
	}

	public int resolveGrammarTriggerDropdownIndex(int sectionIndex, SectionEditProfile profile) {
		if (profile != null && profile.grammarTriggerIntervalOverride() != null) {
			return indexOfGrammarTriggerInterval(profile.grammarTriggerIntervalOverride());
		}
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return GRAMMAR_TRIGGER_AUTO_INDEX;
		ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, sectionIndex);
		if (grammar != null && grammar.trigger() instanceof TriggerSpec.EveryNFeatureHits everyN) {
			return indexOfGrammarTriggerInterval(everyN.interval());
		}
		if (grammar != null && grammar.trigger() instanceof TriggerSpec.EveryNBeats everyN) {
			return indexOfGrammarTriggerInterval(everyN.beats());
		}
		if (sectionIndex >= 0 && sectionIndex < plan.sections().size()) {
			TriggerSpec trigger = ChoreographyGrammarSelection.defaultTrigger(
				plan.sections().get(sectionIndex).sectionType()
			);
			if (trigger instanceof TriggerSpec.EveryNFeatureHits everyN) {
				return indexOfGrammarTriggerInterval(everyN.interval());
			}
			if (trigger instanceof TriggerSpec.EveryNBeats everyN) {
				return indexOfGrammarTriggerInterval(everyN.beats());
			}
		}
		return GRAMMAR_TRIGGER_AUTO_INDEX;
	}

	public int resolveGrammarIntensityDropdownIndex(int sectionIndex, SectionEditProfile profile) {
		if (profile != null && profile.grammarIntensityCurveOverride() != null) {
			return indexOfGrammarIntensity(profile.grammarIntensityCurveOverride());
		}
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return GRAMMAR_INTENSITY_AUTO_INDEX;
		ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, sectionIndex);
		IntensityEnvelope.EnvelopeCurve curve = grammar != null
			? grammar.intensity().curve()
			: (sectionIndex >= 0 && sectionIndex < plan.sections().size()
				? ChoreographyGrammarSelection.intensity(plan.sections().get(sectionIndex).sectionType()).curve()
				: IntensityEnvelope.EnvelopeCurve.FLAT);
		return indexOfGrammarIntensity(curve.name());
	}

	public int resolveGrammarVariationDropdownIndex(int sectionIndex, SectionEditProfile profile) {
		if (profile != null && profile.grammarVariationOverride() != null) {
			return indexOfGrammarVariation(profile.grammarVariationOverride());
		}
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return GRAMMAR_VARIATION_AUTO_INDEX;
		ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, sectionIndex);
		VariationSpec.VariationKind kind = grammar != null
			? grammar.variation().kind()
			: (sectionIndex >= 0 && sectionIndex < plan.sections().size()
				? ChoreographyGrammarSelection.variation(plan.sections().get(sectionIndex).sectionType()).kind()
				: VariationSpec.VariationKind.NONE);
		return indexOfGrammarVariation(kind.name());
	}

	public float resolveGrammarStaggerSeconds(int sectionIndex, SectionEditProfile profile) {
		if (profile != null && profile.grammarStaggerStepOverride() != null) {
			return profile.grammarStaggerStepOverride().floatValue();
		}
		ChoreographyPlan plan = loadPlan();
		if (plan == null) return 0.06f;
		ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, sectionIndex);
		if (grammar != null && grammar.timing() instanceof TimingPatternSpec.Stagger stagger) {
			return (float) stagger.stepSeconds();
		}
		if (sectionIndex >= 0 && sectionIndex < plan.sections().size()) {
			TimingPatternSpec timing = ChoreographyGrammarSelection.timing(
				plan.sections().get(sectionIndex).sectionType()
			);
			if (timing instanceof TimingPatternSpec.Stagger stagger) {
				return (float) stagger.stepSeconds();
			}
		}
		return 0.06f;
	}

	public SectionEditProfile applySpatialMotifDropdownIndex(SectionEditProfile profile, int dropdownIndex) {
		if (profile == null) return SectionEditProfile.defaults(0);
		if (dropdownIndex <= SPATIAL_MOTIF_AUTO_INDEX) {
			return profile.withSpatialMotifAuto();
		}
		if (dropdownIndex == SPATIAL_MOTIF_NONE_INDEX) {
			return profile.withSpatialMotifEnabled(false);
		}
		int motifIndex = dropdownIndex - 2;
		if (motifIndex < 0 || motifIndex >= SPATIAL_MOTIF_IDS.length) {
			return profile.withSpatialMotifAuto();
		}
		return profile.withSpatialMotifId(SPATIAL_MOTIF_IDS[motifIndex]);
	}

	public SectionEditProfile applyGrammarTriggerDropdownIndex(SectionEditProfile profile, int dropdownIndex) {
		if (profile == null) return SectionEditProfile.defaults(0);
		if (dropdownIndex <= GRAMMAR_TRIGGER_AUTO_INDEX) {
			return profile.withGrammarTriggerInterval(null);
		}
		int intervalIndex = dropdownIndex - 1;
		if (intervalIndex < 0 || intervalIndex >= GRAMMAR_TRIGGER_INTERVALS.length) {
			return profile.withGrammarTriggerInterval(null);
		}
		return profile.withGrammarTriggerInterval(GRAMMAR_TRIGGER_INTERVALS[intervalIndex]);
	}

	public SectionEditProfile applyGrammarIntensityDropdownIndex(SectionEditProfile profile, int dropdownIndex) {
		if (profile == null) return SectionEditProfile.defaults(0);
		if (dropdownIndex <= GRAMMAR_INTENSITY_AUTO_INDEX) {
			return profile.withGrammarIntensityCurve(null);
		}
		int curveIndex = dropdownIndex - 1;
		if (curveIndex < 0 || curveIndex >= GRAMMAR_INTENSITY_CURVES.length) {
			return profile.withGrammarIntensityCurve(null);
		}
		return profile.withGrammarIntensityCurve(GRAMMAR_INTENSITY_CURVES[curveIndex]);
	}

	public SectionEditProfile applyGrammarVariationDropdownIndex(SectionEditProfile profile, int dropdownIndex) {
		if (profile == null) return SectionEditProfile.defaults(0);
		if (dropdownIndex <= GRAMMAR_VARIATION_AUTO_INDEX) {
			return profile.withGrammarVariation(null);
		}
		int variationIndex = dropdownIndex - 1;
		if (variationIndex < 0 || variationIndex >= GRAMMAR_VARIATION_KINDS.length) {
			return profile.withGrammarVariation(null);
		}
		return profile.withGrammarVariation(GRAMMAR_VARIATION_KINDS[variationIndex]);
	}

	public SectionEditProfile applyGrammarStaggerSeconds(SectionEditProfile profile, float staggerSeconds) {
		if (profile == null) return SectionEditProfile.defaults(0);
		return profile.withGrammarStaggerStep((double) Math.max(0f, staggerSeconds));
	}

	public SectionEditProfile applyGrammarDropdowns(
		SectionEditProfile profile,
		int spatialMotifIndex,
		int triggerIntervalIndex,
		int intensityIndex,
		int variationIndex,
		float staggerSeconds
	) {
		SectionEditProfile updated = applySpatialMotifDropdownIndex(profile, spatialMotifIndex);
		updated = applyGrammarTriggerDropdownIndex(updated, triggerIntervalIndex);
		updated = applyGrammarIntensityDropdownIndex(updated, intensityIndex);
		updated = applyGrammarVariationDropdownIndex(updated, variationIndex);
		return applyGrammarStaggerSeconds(updated, staggerSeconds);
	}

	public static int indexOfSpatialMotif(SpatialMotifId motifId) {
		if (motifId == null) return SPATIAL_MOTIF_AUTO_INDEX;
		for (int i = 0; i < SPATIAL_MOTIF_IDS.length; i++) {
			if (SPATIAL_MOTIF_IDS[i] == motifId) return i + 2;
		}
		return SPATIAL_MOTIF_AUTO_INDEX;
	}

	public static int indexOfGrammarTriggerInterval(int interval) {
		for (int i = 0; i < GRAMMAR_TRIGGER_INTERVALS.length; i++) {
			if (GRAMMAR_TRIGGER_INTERVALS[i] == interval) return i + 1;
		}
		return GRAMMAR_TRIGGER_AUTO_INDEX;
	}

	public static int indexOfGrammarIntensity(String curve) {
		if (curve == null || curve.isBlank()) return GRAMMAR_INTENSITY_AUTO_INDEX;
		for (int i = 0; i < GRAMMAR_INTENSITY_CURVES.length; i++) {
			if (GRAMMAR_INTENSITY_CURVES[i].equalsIgnoreCase(curve)) return i + 1;
		}
		return GRAMMAR_INTENSITY_AUTO_INDEX;
	}

	public static int indexOfGrammarVariation(String variation) {
		if (variation == null || variation.isBlank()) return GRAMMAR_VARIATION_AUTO_INDEX;
		for (int i = 0; i < GRAMMAR_VARIATION_KINDS.length; i++) {
			if (GRAMMAR_VARIATION_KINDS[i].equalsIgnoreCase(variation)) return i + 1;
		}
		return GRAMMAR_VARIATION_AUTO_INDEX;
	}

	private static SpatialMotifId resolveDisplayedSpatialMotif(ChoreographyPlan plan, int sectionIndex) {
		SectionEditProfile edit = ChoreographyPlanEditor.editForSection(plan, sectionIndex);
		if (edit != null && !edit.spatialMotifEnabled()) return null;
		if (edit != null && edit.spatialMotifIdOverride() != null) {
			return edit.spatialMotifIdOverride();
		}
		ChoreographyPhrase grammar = ChoreographyPlanEditor.primaryGrammarPhraseInSection(plan, sectionIndex);
		if (grammar != null) return grammar.spatial().resolvedPattern();
		SpatialMotifPhrase phrase = ChoreographyPlanEditor.primarySpatialMotifInSection(plan, sectionIndex);
		if (phrase != null) return phrase.motifId();
		if (sectionIndex < 0 || sectionIndex >= plan.sections().size()) return null;
		return SpatialMotifSelection.forSection(plan.sections().get(sectionIndex).sectionType());
	}

	private static @org.jspecify.annotations.Nullable Integer resolveDisplayedTriggerInterval(
		@org.jspecify.annotations.Nullable ChoreographyPhrase grammar,
		SectionType sectionType
	) {
		if (grammar != null && grammar.trigger() instanceof TriggerSpec.EveryNFeatureHits everyN) {
			return everyN.interval();
		}
		if (grammar != null && grammar.trigger() instanceof TriggerSpec.EveryNBeats everyN) {
			return everyN.beats();
		}
		TriggerSpec trigger = ChoreographyGrammarSelection.defaultTrigger(sectionType);
		if (trigger instanceof TriggerSpec.EveryNFeatureHits everyN) {
			return everyN.interval();
		}
		if (trigger instanceof TriggerSpec.EveryNBeats everyN) {
			return everyN.beats();
		}
		return null;
	}

	public static String accentLayerHeading() {
		return BBTexts.get(
			"beatblock.section_edit.layer.accent",
			formatIntensityPercent(ChoreographyLayer.ACCENT.defaultIntensityScale())
		);
	}

	public static String phraseLayerHeading() {
		return BBTexts.get(
			"beatblock.section_edit.layer.phrase",
			formatIntensityPercent(ChoreographyLayer.PHRASE.defaultIntensityScale())
		);
	}

	public static String heroLayerHeading() {
		return BBTexts.get(
			"beatblock.section_edit.layer.hero",
			formatIntensityPercent(ChoreographyLayer.HERO.defaultIntensityScale())
		);
	}

	private static int formatIntensityPercent(float scale) {
		return Math.round(scale * 100f);
	}

	public ApplyOutcome applySectionEdit(
		int sectionIndex,
		SectionType sectionType,
		boolean locked,
		SectionEditProfile edit
	) {
		String blocked = unavailableReason();
		if (blocked != null) {
			return new ApplyOutcome(PresenterResult.failure(blocked), 0, 0, 0);
		}
		BeatBlockContext ctx = context.get();
		Timeline timeline = currentTimeline();
		ChoreographyPlan plan = loadPlan();
		AutoMapConfig config = loadConfig();
		CommandManager commands = ctx.commandManager();
		if (timeline == null || plan == null || config == null) {
			return new ApplyOutcome(PresenterResult.failure(BBTexts.get("beatblock.section_edit.no_plan")), 0, 0, 0);
		}
		if (commands == null) {
			return new ApplyOutcome(
				PresenterResult.failure(BBTexts.get("beatblock.section_edit.apply_refused")),
				0, 0, 0
			);
		}
		if (commands.isHistoryCorrupt()) {
			return new ApplyOutcome(PresenterResult.failure(historyCorruptMessage(commands)), 0, 0, 0);
		}
		if (commands.hasPendingDocumentTransaction()) {
			return new ApplyOutcome(
				PresenterResult.failure(BBTexts.get("beatblock.section_edit.apply_refused")),
				0, 0, 0
			);
		}

		ChoreographyPlan nextPlan = ChoreographyPlanEditor.updateSection(
			plan,
			sectionIndex,
			sectionType,
			resolveSectionLabel(plan.sections().get(sectionIndex), sectionType),
			locked
		);
		nextPlan = ChoreographyPlanEditor.withSectionEdit(nextPlan, edit.withSectionIndex(sectionIndex));
		nextPlan = ChoreographyPlanEditor.bakePhraseOverrides(nextPlan);

		BuildLayerManager layers = ctx.buildLayerManager();
		final ChoreographyPlan planToSave = nextPlan;
		DocumentSnapshotCommand<ChoreographyPlanCompiler.SmartAutoMapCompileResult> command;
		try {
			command = DocumentSnapshotCommand.runAndCapture(timeline, layers, () -> {
				ChoreographyPlanStore.save(timeline, planToSave, config);
				return ChoreographyPlanCompiler.compileSection(
					timeline, planToSave, sectionIndex, layers);
			});
		} catch (CommandRollbackFailedException dualFailure) {
			commands.reportRollbackFailed(dualFailure);
			return new ApplyOutcome(PresenterResult.failure(historyCorruptMessage(commands)), 0, 0, 0);
		} catch (RuntimeException failure) {
			return new ApplyOutcome(
				PresenterResult.failure(ordinaryFailureMessage("beatblock.section_edit.apply_failed", failure)),
				0, 0, 0
			);
		}

		boolean committed;
		try {
			committed = commands.execute(command);
		} catch (CommandRollbackFailedException dualFailure) {
			return new ApplyOutcome(PresenterResult.failure(historyCorruptMessage(commands)), 0, 0, 0);
		} catch (RuntimeException failure) {
			return new ApplyOutcome(
				PresenterResult.failure(ordinaryFailureMessage("beatblock.section_edit.apply_failed", failure)),
				0, 0, 0
			);
		}
		if (!committed) {
			if (!command.documentChanged()) {
				return new ApplyOutcome(
					PresenterResult.success(BBTexts.get("beatblock.section_edit.apply_no_changes")),
					0, 0, 0
				);
			}
			if (commands.isHistoryCorrupt()) {
				return new ApplyOutcome(PresenterResult.failure(historyCorruptMessage(commands)), 0, 0, 0);
			}
			return new ApplyOutcome(
				PresenterResult.failure(BBTexts.get("beatblock.section_edit.apply_refused")),
				0, 0, 0
			);
		}

		var editor = ctx.timelineEditor();
		if (editor != null) {
			editor.syncClockDuration();
		}
		ChoreographyPlanCompiler.SmartAutoMapCompileResult compiled = command.result();
		int anim = compiled != null ? compiled.animationEvents() : 0;
		int cam = compiled != null ? compiled.cameraEvents() : 0;
		int vfx = compiled != null ? compiled.vfxEvents() : 0;
		return new ApplyOutcome(
			PresenterResult.success(BBTexts.get("beatblock.section_edit.applied")),
			anim,
			cam,
			vfx
		);
	}

	private static String historyCorruptMessage(CommandManager commands) {
		String reason = commands.historyCorruptReason();
		return reason != null && !reason.isBlank()
			? BBTexts.get("beatblock.edit.history_corrupt_with_reason", reason)
			: BBTexts.get("beatblock.edit.history_corrupt");
	}

	private static String ordinaryFailureMessage(String key, RuntimeException failure) {
		String detail = failure.getMessage();
		if (detail == null || detail.isBlank()) {
			detail = failure.getClass().getSimpleName();
		}
		return BBTexts.get(key, detail);
	}

	private ChoreographyPlan loadPlan() {
		return ChoreographyPlanStore.loadPlan(currentTimeline());
	}

	private AutoMapConfig loadConfig() {
		AutoMapConfig config = ChoreographyPlanStore.loadConfig(currentTimeline());
		return config != null ? config : AutoMapConfig.createDefault();
	}

	private static String resolveSectionLabel(ChoreographyPlan.SectionPlan current, SectionType sectionType) {
		if (sectionType == current.sectionType() && !current.label().isBlank()) {
			return current.label();
		}
		return sectionType.name().toLowerCase(java.util.Locale.ROOT);
	}
}
