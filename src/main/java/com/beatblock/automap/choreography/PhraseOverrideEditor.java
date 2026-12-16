package com.beatblock.automap.choreography;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bakes section-level edit overrides into Motion, Camera, VFX, Spatial Motif, and Grammar phrases.
 */
final class PhraseOverrideEditor {

	private PhraseOverrideEditor() {}

	static ChoreographyPlan bakePhraseOverrides(ChoreographyPlan plan) {
		if (plan == null || plan.sectionEdits().isEmpty()) return plan;
		Map<Integer, SectionEditProfile> edits = indexEdits(plan.sectionEdits());
		return SectionPlanMutator.copyPlan(
			plan,
			plan.sections(),
			plan.stageRoles(),
			applyMotionOverrides(plan.motionPhrases(), edits),
			applyCameraOverrides(plan.cameraPhrases(), edits),
			applyVfxOverrides(plan.vfxPhrases(), edits),
			plan.densityCurve(),
			plan.sectionEdits(),
			SpatialMotifEditService.applySpatialMotifOverrides(plan, plan.spatialMotifPhrases(), edits),
			SpatialMotifEditService.applyGrammarPhraseOverrides(plan, plan.choreographyPhrases(), edits)
		);
	}

	private static Map<Integer, SectionEditProfile> indexEdits(List<SectionEditProfile> edits) {
		Map<Integer, SectionEditProfile> byIndex = new HashMap<>();
		for (SectionEditProfile edit : edits) {
			byIndex.put(edit.sectionIndex(), edit);
		}
		return byIndex;
	}

	private static List<ChoreographyPlan.MotionPhrase> applyMotionOverrides(
		List<ChoreographyPlan.MotionPhrase> phrases,
		Map<Integer, SectionEditProfile> edits
	) {
		List<ChoreographyPlan.MotionPhrase> out = new ArrayList<>(phrases.size());
		for (ChoreographyPlan.MotionPhrase phrase : phrases) {
			SectionEditProfile edit = edits.get(phrase.sectionIndex());
			if (edit == null) {
				out.add(phrase);
				continue;
			}
			String animationType = edit.motionAnimationTypeOverride() != null
				? edit.motionAnimationTypeOverride()
				: phrase.animationTypeId();
			float energy = Math.min(1f, phrase.energy() * edit.energyScale());
			out.add(new ChoreographyPlan.MotionPhrase(
				phrase.timeSeconds() + edit.timeOffsetSeconds(),
				phrase.trackKey(),
				phrase.normalizedFeatureKey(),
				energy,
				animationType,
				phrase.durationSeconds(),
				phrase.useEnergyForHeight(),
				phrase.heightMultiplier(),
				phrase.minGapSeconds(),
				phrase.sectionIndex(),
				phrase.timingSnap(),
				phrase.impactMode(),
				phrase.anticipationSeconds(),
				phrase.releaseSeconds(),
				phrase.pulseMotionStyle()
			));
		}
		return out;
	}

	private static List<ChoreographyPlan.CameraPhrase> applyCameraOverrides(
		List<ChoreographyPlan.CameraPhrase> phrases,
		Map<Integer, SectionEditProfile> edits
	) {
		List<ChoreographyPlan.CameraPhrase> out = new ArrayList<>(phrases.size());
		for (ChoreographyPlan.CameraPhrase phrase : phrases) {
			SectionEditProfile edit = edits.get(phrase.sectionIndex());
			if (edit == null) {
				out.add(phrase);
				continue;
			}
			out.add(new ChoreographyPlan.CameraPhrase(
				phrase.timeSeconds() + edit.timeOffsetSeconds(),
				phrase.action(),
				phrase.sectionIndex(),
				phrase.subjectKind(),
				phrase.subjectRef(),
				phrase.durationSeconds(),
				phrase.framing(),
				phrase.movement(),
				phrase.easing(),
				phrase.beatAligned(),
				phrase.timingSnap(),
				phrase.transition()
			));
		}
		return out;
	}

	private static List<ChoreographyVfx> applyVfxOverrides(
		List<ChoreographyVfx> phrases,
		Map<Integer, SectionEditProfile> edits
	) {
		List<ChoreographyVfx> out = new ArrayList<>(phrases.size());
		for (ChoreographyVfx phrase : phrases) {
			SectionEditProfile edit = edits.get(phrase.sectionIndex());
			if (edit == null) {
				out.add(phrase);
				continue;
			}
			out.add(phrase.withTiming(
				phrase.timeSeconds() + edit.timeOffsetSeconds(),
				phrase.sectionIndex()
			));
		}
		return out;
	}
}
