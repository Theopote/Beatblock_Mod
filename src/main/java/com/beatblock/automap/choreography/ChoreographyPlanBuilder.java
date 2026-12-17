package com.beatblock.automap.choreography;

import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.AutoMapGenerator;
import com.beatblock.automap.AutoMapRule;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.choreography.grammar.ChoreographyGrammarSelection;
import com.beatblock.automap.choreography.grammar.ChoreographyHeroSelection;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.automap.engine.AnimationMapper;
import com.beatblock.automap.engine.AutoMapStyle;
import com.beatblock.automap.camera.CameraShot;
import com.beatblock.automap.camera.CameraShotCodec;
import com.beatblock.automap.cast.StageCast;
import com.beatblock.automap.engine.ParticleEvent;
import com.beatblock.automap.engine.RhythmEvent;
import com.beatblock.automap.engine.StructuralSection;
import com.beatblock.automap.semantic.RepeatMotifSupport;
import com.beatblock.automap.semantic.SemanticMotionDecision;
import com.beatblock.automap.semantic.SemanticMotionPolicy;
import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.FeatureTrack;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.impact.ImpactAnchorMode;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 从 Timeline 特征轨与可选音乐结构段落构建 {@link ChoreographyPlan}。
 */
public final class ChoreographyPlanBuilder {

	private ChoreographyPlanBuilder() {}

	public static ChoreographyPlan fromTimeline(Timeline timeline, AutoMapConfig config) {
		return fromTimeline(timeline, config, null);
	}

	public static ChoreographyPlan fromTimeline(
		Timeline timeline,
		AutoMapConfig config,
		@Nullable List<StructuralSection> sections
	) {
		if (timeline == null || config == null) return ChoreographyPlan.empty();
		List<ChoreographyPlan.SectionPlan> sectionPlans = toSectionPlans(sections);

		List<ChoreographyPlan.StageRoleAssignment> roles = new ArrayList<>();
		for (Map.Entry<String, String> entry : config.getTargetByNormalizedFeature().entrySet()) {
			roles.add(new ChoreographyPlan.StageRoleAssignment(entry.getKey(), entry.getValue()));
		}

		List<ChoreographyPlan.MotionPhrase> motions = new ArrayList<>();
		for (var candidate : AutoMapGenerator.collectCandidates(timeline.getFeatureTracks(), config.getRules())) {
			AutoMapRule rule = candidate.rule();
			motions.add(new ChoreographyPlan.MotionPhrase(
				candidate.timeSeconds(),
				candidate.trackKey(),
				candidate.normalizedFeatureKey(),
				candidate.energy(),
				rule.getAnimationTypeId(),
				rule.getDurationSeconds(),
				rule.isUseEnergyForHeight(),
				rule.getHeightMultiplier(),
				rule.getMinGapSeconds(),
				resolveSectionIndex(sectionPlans, candidate.timeSeconds()),
				rule.resolveTimingSnap()
			));
		}

		return new ChoreographyPlan(
			sectionPlans,
			roles,
			motions,
			List.of(),
			List.of(),
			buildDensityCurve(sectionPlans, ChoreographyPlan.MusicalStructure.empty()),
			List.of(),
			ChoreographyPlan.MusicalStructure.empty(),
			List.of(),
			buildChoreographyPhrases(
				sectionPlans, roles, ChoreographyPlan.MusicalStructure.empty(), false)
		);
	}

	/**
	 * 从完整 {@link MusicStructure}（Bar / Phrase / Section / Repeat）构建编舞计划。
	 */
	public static ChoreographyPlan fromMusicStructure(
		MusicStructure musicStructure,
		List<RhythmEvent> rhythmEvents,
		@Nullable List<CameraShot> cameraShots,
		@Nullable List<ParticleEvent> particleEvents,
		AutoMapStyle style,
		AutoMapConfig config
	) {
		return fromMusicStructure(
			musicStructure, rhythmEvents, cameraShots, particleEvents, style, config, null, true);
	}

	public static ChoreographyPlan fromMusicStructure(
		MusicStructure musicStructure,
		List<RhythmEvent> rhythmEvents,
		@Nullable List<CameraShot> cameraShots,
		@Nullable List<ParticleEvent> particleEvents,
		AutoMapStyle style,
		AutoMapConfig config,
		@Nullable AudioFeatureTimeline featureTimeline
	) {
		return fromMusicStructure(
			musicStructure, rhythmEvents, cameraShots, particleEvents, style, config, featureTimeline, true);
	}

	public static ChoreographyPlan fromMusicStructure(
		MusicStructure musicStructure,
		List<RhythmEvent> rhythmEvents,
		@Nullable List<CameraShot> cameraShots,
		@Nullable List<ParticleEvent> particleEvents,
		AutoMapStyle style,
		AutoMapConfig config,
		@Nullable AudioFeatureTimeline featureTimeline,
		boolean semanticChoreographyEnabled
	) {
		if (musicStructure == null) {
			return fromRhythmAnalysis(
				rhythmEvents, null, cameraShots, particleEvents, style, config,
				null, null, semanticChoreographyEnabled);
		}
		return fromRhythmAnalysis(
			rhythmEvents,
			musicStructure.sections(),
			cameraShots,
			particleEvents,
			style,
			config,
			musicStructure,
			featureTimeline,
			semanticChoreographyEnabled
		);
	}

	/**
	 * 从节奏分类结果（Smart Auto-Map 音频分析路径）构建编舞计划。
	 */
	public static ChoreographyPlan fromRhythmAnalysis(
		List<RhythmEvent> rhythmEvents,
		@Nullable List<StructuralSection> sections,
		@Nullable List<CameraShot> cameraShots,
		@Nullable List<ParticleEvent> particleEvents,
		AutoMapStyle style,
		AutoMapConfig config
	) {
		// Legacy / test entry: rule-owned accents. SmartAutoMapEngine passes the toggle explicitly.
		return fromRhythmAnalysis(
			rhythmEvents, sections, cameraShots, particleEvents, style, config, null, null, false);
	}

	private static ChoreographyPlan fromRhythmAnalysis(
		List<RhythmEvent> rhythmEvents,
		@Nullable List<StructuralSection> sections,
		@Nullable List<CameraShot> cameraShots,
		@Nullable List<ParticleEvent> particleEvents,
		AutoMapStyle style,
		AutoMapConfig config,
		@Nullable MusicStructure musicStructure,
		@Nullable AudioFeatureTimeline featureTimeline,
		boolean semanticChoreographyEnabled
	) {
		if (rhythmEvents == null) rhythmEvents = List.of();
		if (config == null) config = AutoMapConfig.createDefault();

		List<ChoreographyPlan.StageRoleAssignment> roles = new ArrayList<>();
		for (Map.Entry<String, String> entry : config.getTargetByNormalizedFeature().entrySet()) {
			roles.add(new ChoreographyPlan.StageRoleAssignment(entry.getKey(), entry.getValue()));
		}

		Map<String, AutoMapRule> ruleByFeature = indexRules(config);
		List<ChoreographyPlan.SectionPlan> sectionPlans = toSectionPlans(sections);

		// Musical structure first so SemanticMotionPolicy can consult accents / development.
		ChoreographyPlan.MusicalStructure musical;
		if (musicStructure != null) {
			musical = MusicalStructureMapper.fromAnalysis(musicStructure, sectionPlans, featureTimeline);
		} else {
			musical = ChoreographyPlan.MusicalStructure.empty();
		}
		DensityCurve density = buildDensityCurve(sectionPlans, musical);

		List<ChoreographyPlan.MotionPhrase> motions = new ArrayList<>(rhythmEvents.size());
		for (RhythmEvent event : rhythmEvents) {
			String normalized = AutoMapGenerator.normalizedFeatureKey(event.getType());
			String trackKey = event.getType().name().toLowerCase();
			AutoMapRule rule = ruleByFeature.get(normalized);

			SemanticMotionDecision decision = SemanticMotionPolicy.decide(
				event.getTimeSeconds(),
				normalized,
				event.getEnergy(),
				musical,
				semanticChoreographyEnabled
			);
			decision = SemanticMotionPolicy.withRepeatVariation(
				decision,
				RepeatMotifSupport.isRepeatPhrase(musical, event.getTimeSeconds()),
				RepeatMotifSupport.shouldIntensify(musical, event.getTimeSeconds())
			);
				if (decision.skipMotion()) {
					continue; // REST leave blank (Phase C)
				}

				// AE.2.4: PlanBuilder is the single SemanticMotionPolicy decision point.
				// AutoMapRule animation type still wins when present; intensity follows decision
				// when semantic is on. Locked / USER_EDITED phrases stay merger-protected.
				boolean useHeight = rule != null ? rule.isUseEnergyForHeight() : true;
				float heightMult;
				String accentAnimation;
				double accentDuration;
				float energy;
				ImpactAnchorMode impactMode;
				double anticipation;
				double release;
				PulseMotionStyle pulseStyle;
				if (semanticChoreographyEnabled) {
					// Semantic owns animation/height/duration; rule still supplies minGap/snap.
					// USER_EDITED / Locked phrases remain merger-protected outside this path.
					heightMult = decision.heightMultiplier();
					accentAnimation = decision.animationTypeId();
					accentDuration = decision.totalDurationSeconds();
					anticipation = decision.anticipationSeconds();
					release = decision.releaseSeconds();
					impactMode = decision.impactMode() != null
						? decision.impactMode()
						: ImpactAnchorMode.MUSICAL_IMPACT;
					pulseStyle = decision.pulseMotionStyle();
					energy = clamp01(decision.energyScale());
				} else if (rule != null) {
					heightMult = rule.getHeightMultiplier();
					accentAnimation = rule.getAnimationTypeId();
					accentDuration = rule.getDurationSeconds();
					energy = event.getEnergy();
					impactMode = ImpactAnchorMode.LEGACY_START;
					anticipation = 0.0;
					release = accentDuration;
					pulseStyle = null;
				} else {
					heightMult = config.getDefaultHeightMultiplier();
					accentAnimation = ChoreographyLayer.defaultAccentPrimitiveId();
					accentDuration = Math.min(0.35, AnimationMapper.getDurationSeconds(event.getType(), style));
					energy = event.getEnergy();
					impactMode = ImpactAnchorMode.LEGACY_START;
					anticipation = 0.0;
					release = accentDuration;
					pulseStyle = null;
				}
				motions.add(new ChoreographyPlan.MotionPhrase(
					event.getTimeSeconds(),
					trackKey,
					normalized,
					energy,
					accentAnimation,
					accentDuration,
					useHeight,
					heightMult,
					rule != null ? rule.getMinGapSeconds() : 0.0,
					resolveSectionIndex(sectionPlans, event.getTimeSeconds()),
					rule != null ? rule.resolveTimingSnap() : TimingSnapDefaults.forFeatureKey(normalized),
					impactMode,
					anticipation,
					release,
					pulseStyle
				));
		}

		List<ChoreographyPlan.CameraPhrase> cameras = new ArrayList<>();
		if (cameraShots != null) {
			for (CameraShot shot : cameraShots) {
				cameras.add(CameraShotCodec.toPhrase(shot));
			}
		}

		List<ChoreographyVfx> vfx = new ArrayList<>();
		if (particleEvents != null) {
			List<String> targetIds = config.getTargetByNormalizedFeature().values().stream()
				.filter(id -> id != null && !id.isBlank())
				.toList();
			for (ParticleEvent event : particleEvents) {
				vfx.add(ChoreographyVfxFactory.fromParticleEvent(
					event,
					resolveSectionIndex(sectionPlans, event.getTimeSeconds()),
					targetIds
				));
			}
		}

		return new ChoreographyPlan(
			sectionPlans,
			roles,
			motions,
			cameras,
			vfx,
			density,
			List.of(),
			musical,
			List.of(),
			buildChoreographyPhrases(sectionPlans, roles, musical, semanticChoreographyEnabled)
		);
	}

	private static List<ChoreographyPhrase> buildChoreographyPhrases(
		List<ChoreographyPlan.SectionPlan> sections,
		List<ChoreographyPlan.StageRoleAssignment> roles,
		ChoreographyPlan.MusicalStructure musical,
		boolean semanticChoreographyEnabled
	) {
		List<String> allIds = uniqueParticipantIds(roles);
		StageCast cast = StageCast.fromTargetIds(allIds);
		List<String> participants = cast.choreographyParticipantIds();
		// BB-429: allow a single large stage object for intra-object spatial phrases.
		if (participants.isEmpty() || sections.isEmpty()) return List.of();

		TargetSet phraseTargets = TargetSet.of(participants.toArray(String[]::new));
		List<String> heroIds = new ArrayList<>();
		if (cast.primaryHeroId() != null) {
			heroIds.add(cast.primaryHeroId());
		}
		for (String id : participants) {
			if (!heroIds.contains(id)) {
				heroIds.add(id);
			}
		}
		TargetSet heroTargets = TargetSet.of(heroIds.toArray(String[]::new));

		List<ChoreographyPhrase> phrases = new ArrayList<>(sections.size());
		for (int i = 0; i < sections.size(); i++) {
			ChoreographyPlan.SectionPlan section = sections.get(i);
			com.beatblock.automap.choreography.grammar.IntensityEnvelope intensity =
				ChoreographyGrammarSelection.intensity(section.sectionType());
			var motion = ChoreographyGrammarSelection.motion(section.sectionType());
			if (semanticChoreographyEnabled && musical != null) {
				// BB-398: skip PHRASE/Hero when section overlaps any REST musical phrase interval.
				if (overlapsRestPhrase(musical, section.startSeconds(), section.endSeconds())) {
					continue;
				}
				double mid = (section.startSeconds() + section.endSeconds()) * 0.5;
				var development = musical.developmentAt(mid);
				float scale = switch (development) {
					case CLIMAX -> 1.25f;
					case BUILD_UP -> 1.1f;
					case RELEASE -> 0.7f;
					default -> 1f;
				};
				if (Math.abs(scale - 1f) > 1e-3f) {
					intensity = new com.beatblock.automap.choreography.grammar.IntensityEnvelope(
						Math.min(1f, intensity.startEnergy() * scale),
						Math.min(1f, intensity.endEnergy() * scale),
						intensity.curve()
					);
				}
			}
			var timing = ChoreographyGrammarSelection.timing(section.sectionType());
			var spatial = ChoreographyGrammarSelection.spatialPattern(section.sectionType());
				if (semanticChoreographyEnabled && musical != null) {
					// AE.3.4.2 BB-437: section-range accent stats (not mid±0.4s only).
					double mid = (section.startSeconds() + section.endSeconds()) * 0.5;
					var inSection = musical.accentsInRange(section.startSeconds(), section.endSeconds());
					boolean strongAccent = false;
					boolean downbeat = false;
					for (var accent : inSection) {
						if (accent.has(com.beatblock.audio.analysis.accent.MusicalAccentLabel.DOWNBEAT)) {
							downbeat = true;
							strongAccent = true;
						}
						if (accent.has(com.beatblock.audio.analysis.accent.MusicalAccentLabel.ACCENT)) {
							strongAccent = true;
						}
					}
					var suggestion = com.beatblock.automap.spatial.SpatialAutoMapPolicy.suggest(
						strongAccent,
						downbeat,
						musical.developmentAt(mid),
						intensity.endEnergy()
					);
				if (!"rest-blank".equals(suggestion.reason())) {
					spatial = com.beatblock.automap.spatial.SpatialAutoMapPolicy
						.toSpatialPattern(suggestion.spatial());
					if (suggestion.localMotionSeconds() > 0.0) {
						motion = new com.beatblock.automap.choreography.grammar.MotionPresetSpec(
							motion.presetId(),
							suggestion.localMotionSeconds(),
							motion.useEnergyForHeight(),
							motion.heightMultiplier()
						);
					}
				}
				if ("climax-tutti".equals(suggestion.reason())
					|| "beat-local-pulse".equals(suggestion.reason())) {
					timing = new com.beatblock.automap.choreography.grammar.TimingPatternSpec.Simultaneous();
				} else if (suggestion.spatial().hasExplicitSpan()
					&& participants.size() > 1) {
					double step = suggestion.spatial().propagationSpanSeconds()
						/ Math.max(1, participants.size() - 1);
					timing = com.beatblock.automap.choreography.grammar.TimingPatternSpec.stagger(step);
				}
			}
			phrases.add(new ChoreographyPhrase(
				ChoreographyGrammarSelection.defaultTrigger(section.sectionType()),
				phraseTargets,
				spatial,
				motion,
				timing,
				intensity,
				ChoreographyGrammarSelection.variation(section.sectionType()),
				i
			));
			ChoreographyPhrase hero = ChoreographyHeroSelection.phraseForSection(
				i, section.sectionType(), heroTargets);
			if (hero != null) {
				phrases.add(hero);
			}
		}
		return phrases;
	}

	private static List<String> uniqueParticipantIds(List<ChoreographyPlan.StageRoleAssignment> roles) {
		if (roles == null || roles.isEmpty()) return List.of();
		java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
		for (ChoreographyPlan.StageRoleAssignment role : roles) {
			if (role == null || role.targetObjectId() == null || role.targetObjectId().isBlank()) continue;
			ids.add(role.targetObjectId());
		}
		return List.copyOf(ids);
	}

	private static Map<String, AutoMapRule> indexRules(AutoMapConfig config) {
		Map<String, AutoMapRule> byFeature = new HashMap<>();
		for (AutoMapRule rule : config.getRules()) {
			byFeature.put(AutoMapGenerator.normalizeFeatureKey(rule.getFeatureKey()), rule);
		}
		return byFeature;
	}

	private static List<ChoreographyPlan.SectionPlan> toSectionPlans(@Nullable List<StructuralSection> sections) {
		if (sections == null || sections.isEmpty()) return List.of();
		List<ChoreographyPlan.SectionPlan> out = new ArrayList<>(sections.size());
		for (StructuralSection section : sections) {
			out.add(new ChoreographyPlan.SectionPlan(
				section.getStartSeconds(),
				section.getEndSeconds(),
				section.getType(),
				section.getLabel(),
				section.getConfidence(),
				SectionPlanSource.ANALYZED
			));
		}
		return out;
	}

	private static DensityCurve buildDensityCurve(
		List<ChoreographyPlan.SectionPlan> sections,
		ChoreographyPlan.MusicalStructure musical
	) {
		DensityCurve base = buildDensityCurve(sections);
		if (musical.phrases().isEmpty()) return base;
		List<DensityCurve.Point> points = new ArrayList<>(base.points());
		for (ChoreographyPlan.MusicalPhrasePlan phrase : musical.phrases()) {
			double mid = (phrase.startSeconds() + phrase.endSeconds()) * 0.5;
			double sectionDensity = base.sampleAt(mid);
			double noveltyBoost = (1.0 - phrase.repetitionScore()) * 0.12;
			points.add(new DensityCurve.Point(mid, Math.min(1.0, sectionDensity + noveltyBoost)));
		}
		return DensityCurve.ofPoints(points);
	}

	private static DensityCurve buildDensityCurve(List<ChoreographyPlan.SectionPlan> sections) {
		if (sections.isEmpty()) return DensityCurve.uniform(1.0);
		List<DensityCurve.Point> points = new ArrayList<>();
		for (ChoreographyPlan.SectionPlan section : sections) {
			double density = ChoreographyBudget.sectionVisualDensity(section.sectionType());
			points.add(new DensityCurve.Point(section.startSeconds(), density));
		}
		return DensityCurve.ofPoints(points);
	}

	private static int resolveSectionIndex(List<ChoreographyPlan.SectionPlan> sections, double timeSeconds) {
		for (int i = 0; i < sections.size(); i++) {
			ChoreographyPlan.SectionPlan section = sections.get(i);
			boolean withinEnd = i == sections.size() - 1
				? timeSeconds <= section.endSeconds()
				: timeSeconds < section.endSeconds();
			if (timeSeconds >= section.startSeconds() && withinEnd) {
				return i;
			}
		}
		return -1;
	}

	/** BB-398: section overlaps a REST musical-phrase time interval. */
	private static boolean overlapsRestPhrase(
		ChoreographyPlan.MusicalStructure musical,
		double sectionStart,
		double sectionEnd
	) {
		if (musical == null || musical.phrases().isEmpty()) return false;
		for (ChoreographyPlan.MusicalPhrasePlan phrase : musical.phrases()) {
			if (phrase == null || phrase.development() != PhraseDevelopment.REST) continue;
			if (phrase.startSeconds() < sectionEnd && sectionStart < phrase.endSeconds()) {
				return true;
			}
		}
		return false;
	}

	private static float clamp01(float value) {
		if (!Float.isFinite(value)) return 0.35f;
		return Math.max(0f, Math.min(1f, value));
	}
}
