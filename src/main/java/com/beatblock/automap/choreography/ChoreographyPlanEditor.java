package com.beatblock.automap.choreography;

import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.engine.SectionType;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 对 {@link ChoreographyPlan} 进行 section-aware 查询与编辑的统一门面：
 * 委托 {@link SectionPlanMutator}、{@link PhraseOverrideEditor} 与 {@link SpatialMotifEditService}。
 */
public final class ChoreographyPlanEditor {

	public static final double MIN_SECTION_DURATION_SECONDS = 0.5;

	private ChoreographyPlanEditor() {}

	public static List<ChoreographyPlan.MotionPhrase> motionPhrasesInSection(
		ChoreographyPlan plan,
		int sectionIndex
	) {
		return filterBySection(plan.motionPhrases(), sectionIndex, ChoreographyPlan.MotionPhrase::sectionIndex);
	}

	public static List<ChoreographyPlan.CameraPhrase> cameraPhrasesInSection(
		ChoreographyPlan plan,
		int sectionIndex
	) {
		return filterBySection(plan.cameraPhrases(), sectionIndex, ChoreographyPlan.CameraPhrase::sectionIndex);
	}

	public static List<ChoreographyVfx> vfxPhrasesInSection(
		ChoreographyPlan plan,
		int sectionIndex
	) {
		return filterBySection(plan.vfxPhrases(), sectionIndex, ChoreographyVfx::sectionIndex);
	}

	public static List<SpatialMotifPhrase> spatialMotifPhrasesInSection(
		ChoreographyPlan plan,
		int sectionIndex
	) {
		return filterBySection(plan.spatialMotifPhrases(), sectionIndex, SpatialMotifPhrase::sectionIndex);
	}

	public static List<ChoreographyPhrase> choreographyPhrasesInSection(
		ChoreographyPlan plan,
		int sectionIndex
	) {
		return filterBySection(plan.choreographyPhrases(), sectionIndex, ChoreographyPhrase::sectionIndex);
	}

	public static @Nullable SectionEditProfile editForSection(ChoreographyPlan plan, int sectionIndex) {
		for (SectionEditProfile edit : plan.sectionEdits()) {
			if (edit.sectionIndex() == sectionIndex) return edit;
		}
		return null;
	}

	public static ChoreographyPlan withSectionEdit(ChoreographyPlan plan, SectionEditProfile edit) {
		if (plan == null || edit == null) return plan;
		List<SectionEditProfile> merged = new ArrayList<>(plan.sectionEdits());
		boolean replaced = false;
		for (int i = 0; i < merged.size(); i++) {
			if (merged.get(i).sectionIndex() == edit.sectionIndex()) {
				merged.set(i, edit);
				replaced = true;
				break;
			}
		}
		if (!replaced) merged.add(edit);
		return SectionPlanMutator.copyPlan(
			plan,
			plan.sections(),
			plan.stageRoles(),
			plan.motionPhrases(),
			plan.cameraPhrases(),
			plan.vfxPhrases(),
			plan.densityCurve(),
			merged,
			plan.spatialMotifPhrases(),
			plan.choreographyPhrases()
		);
	}

	public static ChoreographyPlan withSectionEditForType(
		ChoreographyPlan plan,
		SectionType sectionType,
		SectionEditProfile template
	) {
		if (plan == null || sectionType == null || template == null) return plan;
		ChoreographyPlan result = plan;
		for (int i = 0; i < plan.sections().size(); i++) {
			if (plan.sections().get(i).sectionType() == sectionType) {
				SectionEditProfile edit = new SectionEditProfile(
					i,
					template.motionEnabled(),
					template.cameraEnabled(),
					template.vfxEnabled(),
					template.motionAnimationTypeOverride(),
					template.densityThresholdOverride(),
					template.timeOffsetSeconds(),
					template.energyScale(),
					template.spatialMotifEnabled(),
					template.spatialMotifIdOverride(),
					template.grammarTriggerIntervalOverride(),
					template.grammarStaggerStepOverride(),
					template.grammarIntensityCurveOverride(),
					template.grammarVariationOverride()
				);
				result = withSectionEdit(result, edit);
			}
		}
		return result;
	}

	/** 拖动段落边界：更新相邻 section 的 start/end，并重绑短语与密度曲线。 */
	public static boolean canMoveBoundary(ChoreographyPlan plan, int boundaryIndex) {
		return SectionPlanMutator.canMoveBoundary(plan, boundaryIndex);
	}

	public static ChoreographyPlan updateSection(
		ChoreographyPlan plan,
		int sectionIndex,
		SectionType sectionType,
		String label,
		boolean locked
	) {
		return SectionPlanMutator.updateSection(plan, sectionIndex, sectionType, label, locked);
	}

	public static ChoreographyPlan moveSectionBoundary(
		ChoreographyPlan plan,
		int boundaryIndex,
		double newTimeSeconds
	) {
		return SectionPlanMutator.moveSectionBoundary(plan, boundaryIndex, newTimeSeconds);
	}

	/**
	 * Set a section start time (index 0 or via boundary move). Marks adjacent sections USER_EDITED.
	 * Used by SECTION Marker → Plan projection bridge.
	 */
	public static ChoreographyPlan setSectionStartSeconds(
		ChoreographyPlan plan,
		int sectionIndex,
		double newStartSeconds
	) {
		return SectionPlanMutator.setSectionStartSeconds(plan, sectionIndex, newStartSeconds);
	}

	/** 将段落内短语整体平移（同时更新 section 绑定）。 */
	public static ChoreographyPlan shiftSection(ChoreographyPlan plan, int sectionIndex, double deltaSeconds) {
		return SectionPlanMutator.shiftSection(plan, sectionIndex, deltaSeconds);
	}

	/** 按当前 sections 列表重绑所有短语的 sectionIndex。 */
	public static ChoreographyPlan rebindSectionIndices(ChoreographyPlan plan) {
		return SectionPlanMutator.rebindSectionIndices(plan);
	}

	/**
	 * 将 section 编辑覆盖烘焙进短语列表（动画类型、时间偏移、能量缩放），返回新计划。
	 * 启用开关与密度门槛仍由 {@link ChoreographyPlanCompiler} 在编译阶段读取 {@code sectionEdits}。
	 */
	public static ChoreographyPlan bakePhraseOverrides(ChoreographyPlan plan) {
		return PhraseOverrideEditor.bakePhraseOverrides(plan);
	}

	public static @Nullable ChoreographyPhrase primaryGrammarPhraseInSection(
		ChoreographyPlan plan,
		int sectionIndex
	) {
		List<ChoreographyPhrase> phrases = choreographyPhrasesInSection(plan, sectionIndex);
		for (ChoreographyPhrase phrase : phrases) {
			if (!phrase.isHero()) return phrase;
		}
		return phrases.isEmpty() ? null : phrases.getFirst();
	}

	public static List<ChoreographyPhrase> heroPhrasesInSection(ChoreographyPlan plan, int sectionIndex) {
		List<ChoreographyPhrase> out = new ArrayList<>();
		for (ChoreographyPhrase phrase : choreographyPhrasesInSection(plan, sectionIndex)) {
			if (phrase.isHero()) out.add(phrase);
		}
		return out;
	}

	public static List<ChoreographyPhrase> phraseLayerPhrasesInSection(ChoreographyPlan plan, int sectionIndex) {
		List<ChoreographyPhrase> out = new ArrayList<>();
		for (ChoreographyPhrase phrase : choreographyPhrasesInSection(plan, sectionIndex)) {
			if (!phrase.isHero()) out.add(phrase);
		}
		return out;
	}

	public static @Nullable SpatialMotifPhrase primarySpatialMotifInSection(ChoreographyPlan plan, int sectionIndex) {
		List<SpatialMotifPhrase> phrases = spatialMotifPhrasesInSection(plan, sectionIndex);
		return phrases.isEmpty() ? null : phrases.getFirst();
	}

	static double resolveDensityThreshold(ChoreographyPlan plan, ChoreographyPlan.MotionPhrase phrase, double fallback) {
		SectionEditProfile edit = editForSection(plan, phrase.sectionIndex());
		Double override = edit != null ? edit.densityThresholdOverride() : null;
		return override != null ? override : fallback;
	}

	static boolean isMotionEnabled(ChoreographyPlan plan, ChoreographyPlan.MotionPhrase phrase) {
		SectionEditProfile edit = editForSection(plan, phrase.sectionIndex());
		return edit == null || edit.motionEnabled();
	}

	static boolean isCameraEnabled(ChoreographyPlan plan, ChoreographyPlan.CameraPhrase phrase) {
		SectionEditProfile edit = editForSection(plan, phrase.sectionIndex());
		return edit == null || edit.cameraEnabled();
	}

	static boolean isVfxEnabled(ChoreographyPlan plan, ChoreographyVfx phrase) {
		SectionEditProfile edit = editForSection(plan, phrase.sectionIndex());
		return edit == null || edit.vfxEnabled();
	}

	static boolean isSpatialMotifEnabled(ChoreographyPlan plan, SpatialMotifPhrase phrase) {
		SectionEditProfile edit = editForSection(plan, phrase.sectionIndex());
		return edit == null || edit.motionEnabled();
	}

	static boolean isGrammarPhraseEnabled(ChoreographyPlan plan, ChoreographyPhrase phrase) {
		SectionEditProfile edit = editForSection(plan, phrase.sectionIndex());
		if (edit == null) return true;
		return edit.motionEnabled() && edit.spatialMotifEnabled();
	}

	private static <T> List<T> filterBySection(
		List<T> phrases,
		int sectionIndex,
		ToIntFunction<T> sectionIndexFn
	) {
		List<T> out = new ArrayList<>();
		for (T phrase : phrases) {
			if (sectionIndexFn.applyAsInt(phrase) == sectionIndex) out.add(phrase);
		}
		return out;
	}
}
