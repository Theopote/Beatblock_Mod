package com.beatblock.automap.choreography;

import com.beatblock.automap.choreography.grammar.ChoreographyGrammarSelection;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.IntensityEnvelope;
import com.beatblock.automap.choreography.grammar.MotionPresetSpec;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.automap.choreography.grammar.TimingPatternSpec;
import com.beatblock.automap.choreography.grammar.TriggerSpec;
import com.beatblock.automap.choreography.grammar.VariationSpec;
import com.beatblock.automap.engine.SectionType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Applies section-level overrides to {@link SpatialMotifPhrase} and Grammar {@link ChoreographyPhrase} lists.
 */
final class SpatialMotifEditService {

	private SpatialMotifEditService() {}

	static List<SpatialMotifPhrase> applySpatialMotifOverrides(
		ChoreographyPlan plan,
		List<SpatialMotifPhrase> phrases,
		Map<Integer, SectionEditProfile> edits
	) {
		if (edits.isEmpty()) return phrases;
		List<SpatialMotifPhrase> retained = new ArrayList<>();
		for (SpatialMotifPhrase phrase : phrases) {
			SectionEditProfile edit = edits.get(phrase.sectionIndex());
			if (edit == null) {
				retained.add(phrase);
			}
		}

		List<SpatialMotifPhrase> out = new ArrayList<>(retained);
		for (SectionEditProfile edit : edits.values()) {
			if (!edit.spatialMotifEnabled()) continue;
			SpatialMotifPhrase existing = findSpatialMotifPhrase(phrases, edit.sectionIndex());
			if (existing != null) {
				out.add(applySpatialMotifEdit(plan, existing, edit));
				continue;
			}
			SpatialMotifPhrase created = createSpatialMotifForSection(plan, edit);
			if (created != null) out.add(created);
		}
		return out;
	}

	static List<ChoreographyPhrase> applyGrammarPhraseOverrides(
		ChoreographyPlan plan,
		List<ChoreographyPhrase> phrases,
		Map<Integer, SectionEditProfile> edits
	) {
		if (edits.isEmpty()) return phrases;
		List<ChoreographyPhrase> retained = new ArrayList<>();
		for (ChoreographyPhrase phrase : phrases) {
			SectionEditProfile edit = edits.get(phrase.sectionIndex());
			if (edit == null) {
				retained.add(phrase);
				continue;
			}
			// Section edits apply to the Phrase layer; HERO survives when spatial motif is enabled.
			if (phrase.isHero() && edit.spatialMotifEnabled()) {
				retained.add(phrase);
			}
		}

		List<ChoreographyPhrase> out = new ArrayList<>(retained);
		for (SectionEditProfile edit : edits.values()) {
			if (!edit.spatialMotifEnabled()) continue;
			ChoreographyPhrase existing = findGrammarPhrase(phrases, edit.sectionIndex());
			if (existing != null) {
				out.add(applyGrammarPhraseEdit(plan, existing, edit));
				continue;
			}
			ChoreographyPhrase created = createGrammarPhraseForSection(plan, edit);
			if (created != null) out.add(created);
		}
		return out;
	}

	private static @Nullable SpatialMotifPhrase findSpatialMotifPhrase(
		List<SpatialMotifPhrase> phrases,
		int sectionIndex
	) {
		for (SpatialMotifPhrase phrase : phrases) {
			if (phrase.sectionIndex() == sectionIndex) return phrase;
		}
		return null;
	}

	private static SpatialMotifPhrase applySpatialMotifEdit(
		ChoreographyPlan plan,
		SpatialMotifPhrase phrase,
		SectionEditProfile edit
	) {
		ChoreographyPlan.SectionPlan section = sectionAt(plan, edit.sectionIndex());
		SectionType sectionType = section != null ? section.sectionType() : SectionType.VERSE;
		SpatialMotifId motifId = edit.spatialMotifIdOverride() != null
			? edit.spatialMotifIdOverride()
			: SpatialMotifSelection.forSection(sectionType);
		String primitive = edit.motionAnimationTypeOverride() != null
			? edit.motionAnimationTypeOverride()
			: phrase.primitiveId();
		float energy = Math.min(1f, phrase.energy() * edit.energyScale());
		return new SpatialMotifPhrase(
			phrase.timeSeconds() + edit.timeOffsetSeconds(),
			motifId,
			phrase.participantIds(),
			edit.spatialMotifIdOverride() != null ? phrase.axis() : SpatialMotifSelection.defaultAxis(sectionType),
			phrase.propagationDelaySeconds() > 0
				? phrase.propagationDelaySeconds()
				: SpatialMotifSelection.defaultPropagationDelay(sectionType),
			primitive,
			phrase.phaseMode(),
			energy,
			phrase.durationSeconds(),
			phrase.useEnergyForHeight(),
			phrase.heightMultiplier(),
			phrase.sectionIndex(),
			phrase.timingSnap()
		);
	}

	private static @Nullable SpatialMotifPhrase createSpatialMotifForSection(
		ChoreographyPlan plan,
		SectionEditProfile edit
	) {
		ChoreographyPlan.SectionPlan section = sectionAt(plan, edit.sectionIndex());
		if (section == null) return null;
		List<String> participants = uniqueParticipantIds(plan.stageRoles());
		if (participants.size() < 2) return null;

		SectionType sectionType = section.sectionType();
		SpatialMotifId motifId = edit.spatialMotifIdOverride() != null
			? edit.spatialMotifIdOverride()
			: SpatialMotifSelection.forSection(sectionType);
		String primitive = edit.motionAnimationTypeOverride() != null
			? edit.motionAnimationTypeOverride()
			: SpatialMotifSelection.defaultPrimitive(sectionType);
		return new SpatialMotifPhrase(
			section.startSeconds() + 0.05 + edit.timeOffsetSeconds(),
			motifId,
			participants,
			SpatialMotifSelection.defaultAxis(sectionType),
			SpatialMotifSelection.defaultPropagationDelay(sectionType),
			primitive,
			0.75f * edit.energyScale(),
			0.5,
			edit.sectionIndex()
		);
	}

	private static @Nullable ChoreographyPhrase findGrammarPhrase(
		List<ChoreographyPhrase> phrases,
		int sectionIndex
	) {
		for (ChoreographyPhrase phrase : phrases) {
			if (phrase.sectionIndex() == sectionIndex && !phrase.isHero()) return phrase;
		}
		return null;
	}

	private static ChoreographyPhrase applyGrammarPhraseEdit(
		ChoreographyPlan plan,
		ChoreographyPhrase phrase,
		SectionEditProfile edit
	) {
		ChoreographyPlan.SectionPlan section = sectionAt(plan, edit.sectionIndex());
		SectionType sectionType = section != null ? section.sectionType() : SectionType.VERSE;

		SpatialPatternSpec defaultSpatial = ChoreographyGrammarSelection.spatialPattern(sectionType);
		SpatialMotifId motifId = edit.spatialMotifIdOverride() != null
			? edit.spatialMotifIdOverride()
			: defaultSpatial.resolvedPattern();
		MotifAxis axis = edit.spatialMotifIdOverride() != null
			? phrase.spatial().resolvedAxis()
			: defaultSpatial.resolvedAxis();
		SpatialPatternSpec spatial =
			motifId == SpatialMotifId.CASCADE && axis == MotifAxis.X
				? SpatialPatternSpec.leftToRight()
				: SpatialPatternSpec.of(motifId, axis);

		String motionId = edit.motionAnimationTypeOverride() != null
			? edit.motionAnimationTypeOverride()
			: phrase.motion().presetId();
		MotionPresetSpec motion = new MotionPresetSpec(
			motionId,
			phrase.motion().durationSeconds(),
			phrase.motion().useEnergyForHeight(),
			phrase.motion().heightMultiplier()
		);

		TriggerSpec trigger = phrase.trigger();
		Integer intervalOverride = edit.grammarTriggerIntervalOverride();
		if (intervalOverride != null) {
			trigger = applyIntervalOverride(trigger, intervalOverride);
		}

		TimingPatternSpec timing = phrase.timing();
		if (edit.grammarStaggerStepOverride() != null) {
			timing = TimingPatternSpec.stagger(edit.grammarStaggerStepOverride());
		}

		IntensityEnvelope intensity = resolveGrammarIntensity(phrase.intensity(), edit);
		VariationSpec variation = resolveGrammarVariation(phrase.variation(), edit);

		return new ChoreographyPhrase(
			trigger,
			phrase.targets(),
			spatial,
			motion,
			timing,
			intensity,
			variation,
			phrase.sectionIndex(),
			phrase.timingSnap(),
			phrase.layer()
		);
	}

	private static @Nullable ChoreographyPhrase createGrammarPhraseForSection(
		ChoreographyPlan plan,
		SectionEditProfile edit
	) {
		ChoreographyPlan.SectionPlan section = sectionAt(plan, edit.sectionIndex());
		if (section == null) return null;
		List<String> participants = uniqueParticipantIds(plan.stageRoles());
		if (participants.size() < 2) return null;

		SectionType sectionType = section.sectionType();
		TriggerSpec trigger = ChoreographyGrammarSelection.defaultTrigger(sectionType);
		Integer intervalOverride = edit.grammarTriggerIntervalOverride();
		if (intervalOverride != null) {
			trigger = applyIntervalOverride(trigger, intervalOverride);
		}

		TimingPatternSpec timing = edit.grammarStaggerStepOverride() != null
			? TimingPatternSpec.stagger(edit.grammarStaggerStepOverride())
			: ChoreographyGrammarSelection.timing(sectionType);

		SpatialPatternSpec spatial = resolveGrammarSpatialPattern(edit, sectionType);
		String motionId = edit.motionAnimationTypeOverride() != null
			? edit.motionAnimationTypeOverride()
			: ChoreographyGrammarSelection.motion(sectionType).presetId();

		return new ChoreographyPhrase(
			trigger,
			TargetSet.of(participants.toArray(String[]::new)),
			spatial,
			MotionPresetSpec.of(motionId),
			timing,
			resolveGrammarIntensity(ChoreographyGrammarSelection.intensity(sectionType), edit),
			resolveGrammarVariation(ChoreographyGrammarSelection.variation(sectionType), edit),
			edit.sectionIndex()
		);
	}

	private static TriggerSpec applyIntervalOverride(TriggerSpec trigger, int interval) {
		int resolved = Math.max(1, interval);
		return switch (trigger) {
			case TriggerSpec.EveryNFeatureHits hits ->
				new TriggerSpec.EveryNFeatureHits(hits.featureKey(), resolved);
			case TriggerSpec.EveryNBeats beats ->
				new TriggerSpec.EveryNBeats(resolved, beats.phaseOffset());
			default -> trigger;
		};
	}

	private static SpatialPatternSpec resolveGrammarSpatialPattern(
		SectionEditProfile edit,
		SectionType sectionType
	) {
		if (edit.spatialMotifIdOverride() == null) {
			return ChoreographyGrammarSelection.spatialPattern(sectionType);
		}
		MotifAxis axis = SpatialMotifSelection.defaultAxis(sectionType);
		SpatialMotifId motifId = edit.spatialMotifIdOverride();
		return motifId == SpatialMotifId.CASCADE && axis == MotifAxis.X
			? SpatialPatternSpec.leftToRight()
			: SpatialPatternSpec.of(motifId, axis);
	}

	private static IntensityEnvelope resolveGrammarIntensity(
		IntensityEnvelope fallback,
		SectionEditProfile edit
	) {
		if (edit.grammarIntensityCurveOverride() != null) {
			String curve = edit.grammarIntensityCurveOverride();
			return switch (curve.toUpperCase(Locale.ROOT)) {
				case "CRESCENDO" -> IntensityEnvelope.crescendo(
					Math.min(1f, 0.6f * edit.energyScale()),
					Math.min(1f, 1.0f * edit.energyScale())
				);
				default -> IntensityEnvelope.flat(
					Math.min(1f, 0.75f * edit.energyScale())
				);
			};
		}
		if (Math.abs(edit.energyScale() - 1f) < 1e-6f) return fallback;
		return IntensityEnvelope.flat(Math.min(1f, fallback.startEnergy() * edit.energyScale()));
	}

	private static VariationSpec resolveGrammarVariation(
		VariationSpec fallback,
		SectionEditProfile edit
	) {
		if (edit.grammarVariationOverride() == null) return fallback;
		String variation = edit.grammarVariationOverride();
		return switch (variation.toUpperCase(Locale.ROOT)) {
			case "ALTERNATE_HEIGHT" -> VariationSpec.alternateHeight(0.3f);
			default -> VariationSpec.none();
		};
	}

	private static ChoreographyPlan.@Nullable SectionPlan sectionAt(ChoreographyPlan plan, int sectionIndex) {
		if (sectionIndex < 0 || sectionIndex >= plan.sections().size()) return null;
		return plan.sections().get(sectionIndex);
	}

	private static List<String> uniqueParticipantIds(List<ChoreographyPlan.StageRoleAssignment> roles) {
		if (roles == null || roles.isEmpty()) return List.of();
		LinkedHashSet<String> ids = new LinkedHashSet<>();
		for (ChoreographyPlan.StageRoleAssignment role : roles) {
			if (role == null || role.targetObjectId() == null || role.targetObjectId().isBlank()) continue;
			ids.add(role.targetObjectId());
		}
		return List.copyOf(ids);
	}
}
