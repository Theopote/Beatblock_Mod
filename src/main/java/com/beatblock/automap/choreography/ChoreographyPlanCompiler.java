package com.beatblock.automap.choreography;

import com.beatblock.automap.AutoMapGenerator;
import com.beatblock.automap.choreography.grammar.ChoreographyConflictResolver;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.ChoreographyPhraseInstance;
import com.beatblock.automap.choreography.grammar.ChoreographyPhraseInstanceMaterializer;
import com.beatblock.automap.choreography.grammar.PhraseGrammarExpander;
import com.beatblock.automap.choreography.grammar.PhraseTriggerContextFactory;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.automap.camera.CameraContinuityPlanner;
import com.beatblock.automap.camera.CameraShot;
import com.beatblock.automap.camera.CameraShotCodec;
import com.beatblock.automap.camera.CameraShotTimelineWriter;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.generation.ContentReplacePolicy;
import com.beatblock.timeline.generation.GenerationSession;
import com.beatblock.timeline.generation.TimelineDraftWriter;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.playback.GlobalEventPayload;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 将 {@link ChoreographyPlan} 编译为 Timeline 草稿事件。
 * <p>
 * 动画编译顺序与语义层：
 * <ol>
 *   <li>{@link ChoreographyLayer#ACCENT} — {@link ChoreographyPlan.MotionPhrase}</li>
 *   <li>{@link ChoreographyLayer#PHRASE} — {@link SpatialMotifPhrase}（legacy）与常规 Grammar Phrase</li>
 *   <li>{@link ChoreographyLayer#HERO} — Grammar Phrase with {@link com.beatblock.automap.choreography.grammar.ChoreographyPhrase#isHero()}</li>
 * </ol>
 * Accent / Phrase / Hero 可并存，但默认强度权重不同。
 * 流水线：Trigger → {@link com.beatblock.automap.choreography.grammar.ChoreographyPhraseInstance}
 * → {@link ChoreographyBudgetEnforcer#enforceInstancesWithTrace}
 * → {@link com.beatblock.automap.choreography.grammar.ChoreographyConflictResolver#resolveWithTrace}
 * → Expand → Timeline。
 * 空间 Phrase / Hero 以 Instance 为单位裁剪，不会拆烂放射 / 镜像等完整图形。
 * Budget / conflict rejections are reported as {@link PhraseCompileTrace}.
 * <p>
 * 编译只读取 Plan（含 {@link ChoreographyPlan#stageRoles()}），不依赖 {@link com.beatblock.automap.AutoMapConfig}。
 */
public final class ChoreographyPlanCompiler {

	public enum AnimationCompileStatus {
		OK,
		SKIPPED_LOCKED,
		/** Atomic phrase write incomplete after rollback of partial members (BB-314). */
		ATOMIC_WRITE_FAILED
	}

	/** Structured animation-compile outcome (BB-307): no ThreadLocal. */
	public record AnimationCompileResult(
		int writtenEvents,
		List<PhraseCompileTrace> traces,
		AnimationCompileStatus status
	) {
		public AnimationCompileResult {
			writtenEvents = Math.max(0, writtenEvents);
			traces = traces != null ? List.copyOf(traces) : List.of();
			status = status != null ? status : AnimationCompileStatus.OK;
		}

		public static AnimationCompileResult skippedLocked() {
			return new AnimationCompileResult(0, List.of(), AnimationCompileStatus.SKIPPED_LOCKED);
		}
	}

	private ChoreographyPlanCompiler() {}

	public static int compileAnimationEvents(
		Timeline timeline,
		ChoreographyPlan plan,
		ChoreographyCompileOptions options
	) {
		if (timeline == null || plan == null || options == null) return 0;
		GenerationSession session = options.resolveSession(timeline);
		return requireWriteOk(compileAnimationEventsDetailed(
			timeline,
			plan,
			options,
			session,
			null
		)).writtenEvents();
	}

	public static int compileAnimationEvents(
		Timeline timeline,
		ChoreographyPlan plan,
		ReplaceMode mode
	) {
		return compileAnimationEvents(timeline, plan, ChoreographyCompileOptions.animationOnly(mode));
	}

	public static int compileAnimationEvents(
		Timeline timeline,
		ChoreographyPlan plan,
		ReplaceMode mode,
		double minGapSeconds
	) {
		if (timeline == null || plan == null) return 0;
		ReplaceMode replaceMode = mode != null ? mode : ReplaceMode.APPEND;
		GenerationSession session = GenerationSession.create(
			com.beatblock.timeline.generation.TimelineGeneratorIds.SMART_AUTOMAP,
			timeline
		);
		return requireWriteOk(compileAnimationEventsDetailed(
			timeline,
			plan,
			new ChoreographyCompileOptions(
				replaceMode.toPolicy(),
				ContentReplacePolicy.append(),
				ContentReplacePolicy.append(),
				minGapSeconds,
				session,
				false
			),
			session,
			null
		)).writtenEvents();
	}

	/** BB-320: int wrappers must not swallow atomic write failure as {@code 0}. */
	private static AnimationCompileResult requireWriteOk(AnimationCompileResult result) {
		if (result != null && result.status() == AnimationCompileStatus.ATOMIC_WRITE_FAILED) {
			throw new AtomicPhraseWriteException(
				"atomic phrase write failed during animation compile");
		}
		return result != null ? result : AnimationCompileResult.skippedLocked();
	}

	private static AnimationCompileResult compileAnimationEventsDetailed(
		Timeline timeline,
		ChoreographyPlan plan,
		ChoreographyCompileOptions options,
		GenerationSession session,
		@Nullable BuildLayerManager layerManager
	) {
		ContentReplacePolicy policy = options != null
			? options.animationMode()
			: ContentReplacePolicy.append();
		double minGapSeconds = options != null
			? options.minGapSeconds()
			: ChoreographyCompileOptions.DEFAULT_MIN_GAP_SECONDS;
		boolean semanticEnabled = options != null && options.semanticChoreographyEnabled();

		var trackListState = resolveTrackListState();
		if (ChoreographyCompileApplicator.isTrackLocked(
			timeline, trackListState, Timeline.TRACK_ID_ANIMATION_AUTO)) {
			return AnimationCompileResult.skippedLocked();
		}

		String generationId = session != null ? session.generationId() : "";
		List<PhraseCompileTrace> traces = new ArrayList<>();

		String fallbackTarget = AutoMapGenerator.resolveTargetObjectId();
		List<ChoreographyPlan.MotionPhrase> candidates = new ArrayList<>();
		int accentSkip = 0;
		for (ChoreographyPlan.MotionPhrase phrase : plan.motionPhrases()) {
			if (!ChoreographyPlanEditor.isMotionEnabled(plan, phrase)) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.DISABLED,
					"accent:disabled:" + accentSkip++,
					phrase.normalizedFeatureKey(),
					null,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					0,
					"motionDisabled"
				));
				continue;
			}
			double density = plan.densityCurve().sampleAt(phrase.timeSeconds());
			double densityThreshold = ChoreographyPlanEditor.resolveDensityThreshold(plan, phrase, 0.15);
			if (density < densityThreshold) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.DENSITY_FILTERED,
					"accent:density:" + accentSkip++,
					phrase.normalizedFeatureKey(),
					null,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					0,
					"density=" + density + " threshold=" + densityThreshold
				));
				continue;
			}
			candidates.add(phrase);
		}

		double gapSeconds = minGapSeconds > 0 ? minGapSeconds : ChoreographyCompileOptions.DEFAULT_MIN_GAP_SECONDS;
		List<ChoreographyPlan.MotionPhrase> resolved =
			ChoreographyMotionGapResolver.resolve(candidates, gapSeconds);
		Set<String> resolvedKeys = new HashSet<>();
		for (ChoreographyPlan.MotionPhrase phrase : resolved) {
			resolvedKeys.add(accentIdentity(phrase));
		}
		for (ChoreographyPlan.MotionPhrase phrase : candidates) {
			if (resolvedKeys.contains(accentIdentity(phrase))) continue;
			traces.add(PhraseCompileTrace.rejected(
				PhraseCompileTrace.Status.GAP_FILTERED,
				"accent:gap:" + phrase.timeSeconds(),
				phrase.normalizedFeatureKey(),
				null,
				phrase.timeSeconds(),
				phrase.sectionIndex(),
				generationId,
				0,
				"minGapSeconds=" + gapSeconds
			));
		}

		TimingSnapResolver.SnapContext snapContext = TimingSnapResolver.SnapContext.from(plan);
		List<ChoreographyPhraseInstance> instances = new ArrayList<>();
		int accentOrdinal = 0;
		for (ChoreographyPlan.MotionPhrase phrase : resolved) {
			String targetId = plan.resolveTargetObjectId(phrase.normalizedFeatureKey(), fallbackTarget);
			if (targetId == null || targetId.isBlank()) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.UNBOUND,
					"accent:unbound:" + accentOrdinal++,
					phrase.normalizedFeatureKey(),
					null,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					0,
					"emptyTargetBind"
				));
				continue;
			}
			if (isMissingStageObject(layerManager, targetId, plan)) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.UNBOUND,
					"accent:missing:" + accentOrdinal++,
					phrase.normalizedFeatureKey(),
					null,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					0,
					"missingStageObject:" + targetId
				));
				continue;
			}
			instances.add(ChoreographyPhraseInstanceMaterializer.fromAccent(
				phrase, targetId, accentOrdinal++, plan, snapContext
			));
		}
		instances.addAll(materializeSpatialMotifInstances(
			plan, snapContext, traces, generationId, semanticEnabled));
		instances.addAll(materializeGrammarInstances(
			timeline, plan, snapContext, traces, generationId, semanticEnabled));

		BudgetEnforceResult budgeted =
			ChoreographyBudgetEnforcer.enforceInstancesWithTrace(instances, plan);
		traces.addAll(stampGeneration(budgeted.traces(), generationId));
		instances = new ArrayList<>(budgeted.accepted());
		instances = new ArrayList<>(ChoreographyConflictResolver.resolveWithTrace(instances, traces));
		traces.replaceAll(t -> t.generationId().isBlank() ? t.withGenerationId(generationId) : t);

		ExpandOutcome expanded = expandInstances(
			instances, plan, session, traces, generationId, semanticEnabled);
		String generatorId = session != null ? session.generatorId() : "";
		traces.replaceAll(t -> t.generatorId().isBlank() && !generatorId.isBlank()
			? t.withGeneratorId(generatorId) : t);
		// BB-321: capture generations to replace BEFORE apply clears events.
		Set<String> generationsToReplace = captureGenerationsToReplace(timeline, policy, generatorId);
		ChoreographyCompileApplicator.applyAnimation(timeline, policy, trackListState);
		TimelineDraftWriter.InsertionResult insertion = TimelineDraftWriter.insertGeneratedEventsDetailed(
			timeline,
			Timeline.TRACK_ID_ANIMATION_AUTO,
			expanded.draft()
		);
		List<PhraseCompileTrace> committed = committedTracesFromInsertion(
			timeline, expanded.instances(), insertion, generationId, generatorId);
		// BB-314: atomic WRITE_FAILED with leftover events must not remain on the timeline.
		List<String> rollbackIds = new ArrayList<>();
		boolean atomicFailed = false;
		for (PhraseCompileTrace trace : committed) {
			if (trace.status() == PhraseCompileTrace.Status.WRITE_FAILED
				&& !trace.acceptedEventIds().isEmpty()) {
				atomicFailed = true;
				rollbackIds.addAll(trace.acceptedEventIds());
			} else if (trace.status() == PhraseCompileTrace.Status.WRITE_FAILED) {
				atomicFailed = true;
			}
		}
		if (!rollbackIds.isEmpty()) {
			TimelineDraftWriter.removeEventsByIds(
				timeline, Timeline.TRACK_ID_ANIMATION_AUTO, rollbackIds);
			List<PhraseCompileTrace> cleaned = new ArrayList<>(committed.size());
			for (PhraseCompileTrace trace : committed) {
				if (trace.status() == PhraseCompileTrace.Status.WRITE_FAILED
					&& !trace.acceptedEventIds().isEmpty()) {
					cleaned.add(new PhraseCompileTrace(
						trace.instanceId(),
						trace.sourcePhraseId(),
						trace.motifId(),
						trace.triggerTimeSeconds(),
						trace.sectionIndex(),
						trace.generationId(),
						trace.generatorId(),
						trace.candidateTargetCount(),
						0,
						PhraseCompileTrace.Status.WRITE_FAILED,
						trace.reason(),
						List.of()
					));
				} else {
					cleaned.add(trace);
				}
			}
			committed = cleaned;
			insertion = TimelineDraftWriter.InsertionResult.EMPTY;
		}
		traces.addAll(committed);

		persistDocumentTraces(timeline, policy, traces, generationsToReplace);
		AnimationCompileStatus status = atomicFailed
			? AnimationCompileStatus.ATOMIC_WRITE_FAILED
			: AnimationCompileStatus.OK;
		return new AnimationCompileResult(insertion.written(), traces, status);
	}

	/** BB-321: identity capture before content replace clears matching events. */
	private static Set<String> captureGenerationsToReplace(
		Timeline timeline,
		ContentReplacePolicy policy,
		String sessionGeneratorId
	) {
		if (policy instanceof ContentReplacePolicy.ReplaceGeneration generationPolicy) {
			String id = generationPolicy.generationId();
			return id != null && !id.isBlank() ? Set.of(id) : Set.of();
		}
		if (policy instanceof ContentReplacePolicy.ReplaceGenerator generatorPolicy) {
			return collectGenerationIdsForGenerator(
				timeline, generatorPolicy.generatorId(), generatorPolicy.includeLegacyUntagged());
		}
		if (policy instanceof ContentReplacePolicy.ReplaceAll
			|| policy instanceof ContentReplacePolicy.ReplaceGenerated) {
			return Set.of();
		}
		if (!sessionGeneratorId.isBlank()
			&& (policy instanceof ContentReplacePolicy.ReplaceGeneratorSection
			|| policy instanceof ContentReplacePolicy.ReplaceSection)) {
			// Section policies use replaceSections by index; no generation set needed.
			return Set.of();
		}
		return Set.of();
	}

	private static Set<String> collectGenerationIdsForGenerator(
		Timeline timeline,
		String generatorId,
		boolean includeLegacyUntagged
	) {
		if (timeline == null || generatorId == null || generatorId.isBlank()) {
			return Set.of();
		}
		Set<String> ids = new HashSet<>();
		String key = com.beatblock.timeline.generation.TimelineGenerationMetadataSupport.PARAM_GENERATOR_ID;
		String genKey = com.beatblock.timeline.generation.TimelineGenerationMetadataSupport.PARAM_GENERATION_ID;
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event == null) continue;
			Object generator = event.getParameters().get(key);
			String g = generator != null ? String.valueOf(generator) : "";
			boolean match = generatorId.equals(g)
				|| (includeLegacyUntagged && g.isBlank());
			if (!match) continue;
			Object gen = event.getParameters().get(genKey);
			if (gen != null && !String.valueOf(gen).isBlank()) {
				ids.add(String.valueOf(gen));
			}
		}
		for (PhraseCompileTrace existing : PhraseCompileTraceStore.load(timeline)) {
			if (existing == null || existing.generationId().isBlank()) continue;
			if (generatorId.equals(existing.generatorId())) {
				ids.add(existing.generationId());
			}
		}
		return ids;
	}

	private static String accentIdentity(ChoreographyPlan.MotionPhrase phrase) {
		return phrase.normalizedFeatureKey() + "|" + phrase.timeSeconds() + "|" + phrase.sectionIndex();
	}

	private static List<PhraseCompileTrace> stampGeneration(
		List<PhraseCompileTrace> traces,
		String generationId
	) {
		if (traces == null || traces.isEmpty()) return List.of();
		List<PhraseCompileTrace> out = new ArrayList<>(traces.size());
		for (PhraseCompileTrace trace : traces) {
			out.add(trace.generationId().isBlank() ? trace.withGenerationId(generationId) : trace);
		}
		return out;
	}

	private static void persistDocumentTraces(
		Timeline timeline,
		ContentReplacePolicy policy,
		List<PhraseCompileTrace> traces,
		Set<String> generationsToReplace
	) {
		// BB-315/321: document traces follow ContentReplacePolicy (CompileResult stays this-run only).
		if (policy instanceof ContentReplacePolicy.Append) {
			PhraseCompileTraceStore.append(timeline, traces);
			return;
		}
		if (policy instanceof ContentReplacePolicy.ReplaceGeneratorSection sectionPolicy) {
			PhraseCompileTraceStore.replaceSections(
				timeline, Set.of(sectionPolicy.sectionIndex()), traces);
			return;
		}
		if (policy instanceof ContentReplacePolicy.ReplaceSection sectionPolicy) {
			PhraseCompileTraceStore.replaceSections(
				timeline, Set.of(sectionPolicy.sectionIndex()), traces);
			return;
		}
		if (policy instanceof ContentReplacePolicy.ReplaceGeneration
			|| policy instanceof ContentReplacePolicy.ReplaceGenerator) {
			PhraseCompileTraceStore.replaceGenerations(
				timeline,
				generationsToReplace != null ? generationsToReplace : Set.of(),
				traces);
			return;
		}
		// ReplaceAll / ReplaceGenerated — full document replace.
		PhraseCompileTraceStore.save(timeline, traces);
	}

	/**
	 * Build ACCEPTED/WRITE_FAILED traces from InsertionResult only (BB-304/305).
	 * Never scan the whole AUTO track by phraseInstanceId alone.
	 */
	private static List<PhraseCompileTrace> committedTracesFromInsertion(
		Timeline timeline,
		List<ChoreographyPhraseInstance> instances,
		TimelineDraftWriter.InsertionResult insertion,
		String generationId,
		String generatorId
	) {
		if (instances == null || instances.isEmpty()) return List.of();
		Map<String, TimelineAnimationEvent> byId = new HashMap<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event == null) continue;
			String id = event.getEventId();
			if (!id.isBlank()) byId.put(id, event);
		}
		Map<String, List<String>> writtenByInstance = new LinkedHashMap<>();
		for (String eventId : insertion.eventIds()) {
			TimelineAnimationEvent event = byId.get(eventId);
			if (event == null) continue;
			Object gen = event.getParameters().get(
				com.beatblock.timeline.generation.TimelineGenerationMetadataSupport.PARAM_GENERATION_ID);
			// BB-318: require strict non-null generation match; never accept untagged events.
			if (generationId.isBlank() || gen == null || !generationId.equals(String.valueOf(gen))) {
				continue;
			}
			String instanceId = ChoreographyPhraseBatchSupport.phraseInstanceIdOf(event);
			if (instanceId.isBlank()) continue;
			writtenByInstance.computeIfAbsent(instanceId, ignored -> new ArrayList<>()).add(eventId);
		}
		List<PhraseCompileTrace> out = new ArrayList<>(instances.size());
		for (ChoreographyPhraseInstance instance : instances) {
			List<String> eventIds = writtenByInstance.getOrDefault(instance.instanceId(), List.of());
			int candidates = Math.max(0, instance.targetIds().size());
			boolean unboundTargets = instance.targetIds().isEmpty()
				|| instance.targetIds().stream().allMatch(t -> t == null || t.isBlank());
			if (unboundTargets && eventIds.isEmpty()) {
				out.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.UNBOUND,
					instance.instanceId(),
					instance.sourcePhraseId(),
					instance.sourcePhraseId(),
					instance.triggerTime(),
					instance.sectionIndex(),
					generationId,
					0,
					"noBoundTargets"
				));
				continue;
			}
			out.add(PhraseCompileTrace.committed(
				instance.instanceId(),
				instance.sourcePhraseId(),
				instance.sourcePhraseId(),
				instance.triggerTime(),
				instance.sectionIndex(),
				generationId,
				generatorId,
				candidates,
				eventIds,
				instance.isAtomicSpatial()
			));
		}
		return out;
	}

	private static List<ChoreographyPhraseInstance> materializeSpatialMotifInstances(
		ChoreographyPlan plan,
		TimingSnapResolver.SnapContext snapContext,
		List<PhraseCompileTrace> traces,
		String generationId,
		boolean semanticEnabled
	) {
		if (plan.spatialMotifPhrases().isEmpty()) return List.of();
		List<ChoreographyPhraseInstance> out = new ArrayList<>();
		int spatialOrdinal = 0;
		for (SpatialMotifPhrase phrase : plan.spatialMotifPhrases()) {
			String motif = phrase.motifId() != null ? phrase.motifId().name() : "spatial";
			if (!ChoreographyPlanEditor.isSpatialMotifEnabled(plan, phrase)) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.DISABLED,
					"spatial:disabled:" + spatialOrdinal++,
					motif,
					motif,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					phrase.participantIds().size(),
					"spatialMotifDisabled"
				));
				continue;
			}
			double density = plan.densityCurve().sampleAt(phrase.timeSeconds());
			if (density < 0.15) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.DENSITY_FILTERED,
					"spatial:density:" + spatialOrdinal++,
					motif,
					motif,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					phrase.participantIds().size(),
					"density=" + density
				));
				continue;
			}
			if (phrase.participantIds().isEmpty()) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.UNBOUND,
					"spatial:unbound:" + spatialOrdinal++,
					motif,
					motif,
					phrase.timeSeconds(),
					phrase.sectionIndex(),
					generationId,
					0,
					"emptyParticipants"
				));
				continue;
			}
			out.add(ChoreographyPhraseInstanceMaterializer.fromSpatialMotif(
				phrase, spatialOrdinal, plan, snapContext, semanticEnabled
			));
			spatialOrdinal++;
		}
		return out;
	}

	private static List<ChoreographyPhraseInstance> materializeGrammarInstances(
		Timeline timeline,
		ChoreographyPlan plan,
		TimingSnapResolver.SnapContext snapContext,
		List<PhraseCompileTrace> traces,
		String generationId,
		boolean semanticEnabled
	) {
		if (timeline == null || plan == null || plan.choreographyPhrases().isEmpty()) {
			return List.of();
		}
		var globalContext = PhraseTriggerContextFactory.fromTimeline(
			timeline,
			plan.musicalStructure().beatTimes()
		);
		List<ChoreographyPhraseInstance> out = new ArrayList<>();
		int grammarOrdinal = 0;
		for (ChoreographyPhrase phrase : plan.choreographyPhrases()) {
			String motif = phrase.spatial() != null
				? phrase.spatial().resolvedPattern().name()
				: "grammar";
			if (!ChoreographyPlanEditor.isGrammarPhraseEnabled(plan, phrase)) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.DISABLED,
					"grammar:disabled:" + grammarOrdinal++,
					motif,
					motif,
					0.0,
					phrase.sectionIndex(),
					generationId,
					phrase.targets() != null ? phrase.targets().objectIds().size() : 0,
					"grammarDisabled"
				));
				continue;
			}
			var phraseContext = resolveGrammarPhraseTriggerContext(globalContext, plan, phrase);
			List<ChoreographyPhraseInstance> materialized =
				ChoreographyPhraseInstanceMaterializer.fromGrammarPhrase(
					phrase, phraseContext, grammarOrdinal, plan, snapContext, semanticEnabled
				);
			if (materialized.isEmpty()) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.UNBOUND,
					"grammar:unbound:" + grammarOrdinal,
					motif,
					motif,
					0.0,
					phrase.sectionIndex(),
					generationId,
					phrase.targets() != null ? phrase.targets().objectIds().size() : 0,
					"noTriggersOrTargets"
				));
			}
			out.addAll(materialized);
			grammarOrdinal++;
		}
		return out;
	}

	private record ExpandOutcome(
		List<TimelineAnimationEvent> draft,
		List<ChoreographyPhraseInstance> instances
	) {}

	private static ExpandOutcome expandInstances(
		List<ChoreographyPhraseInstance> instances,
		ChoreographyPlan plan,
		GenerationSession session,
		List<PhraseCompileTrace> traces,
		String generationId,
		boolean semanticEnabled
	) {
		if (instances.isEmpty()) {
			return new ExpandOutcome(List.of(), List.of());
		}
		BlockAnimationEngine animationEngine = SpatialMotifLayoutResolver.currentAnimationEngine();
		List<TimelineAnimationEvent> draft = new ArrayList<>();
		List<ChoreographyPhraseInstance> expandable = new ArrayList<>();
		for (ChoreographyPhraseInstance instance : instances) {
			boolean unbound = instance.targetIds().isEmpty()
				|| instance.targetIds().stream().allMatch(t -> t == null || t.isBlank());
			if (unbound) {
				traces.add(PhraseCompileTrace.rejected(
					PhraseCompileTrace.Status.UNBOUND,
					instance.instanceId(),
					instance.sourcePhraseId(),
					instance.sourcePhraseId(),
					instance.triggerTime(),
					instance.sectionIndex(),
					generationId,
					0,
					"expandUnbound"
				));
				continue;
			}
				// BB-410: production uses real stage centers only — no silent synthetic layout.
				var detailed = SpatialMotifLayoutResolver.resolveDetailed(
					instance.targetIds(),
					instance.spatial().resolvedAxis(),
					animationEngine
				);
				if (detailed.hasMissing()) {
					traces.add(PhraseCompileTrace.rejected(
						PhraseCompileTrace.Status.UNBOUND,
						instance.instanceId(),
						instance.sourcePhraseId(),
						instance.sourcePhraseId(),
						instance.triggerTime(),
						instance.sectionIndex(),
						generationId,
						instance.targetIds().size(),
						"missingTargets=" + detailed.missingIds()
					));
					continue;
				}
				SpatialMotifLayout layout = detailed.layout();
				if (instance.isAtomicSpatial() && layout.centers().size() < 2) {
					traces.add(PhraseCompileTrace.rejected(
						PhraseCompileTrace.Status.UNBOUND,
						instance.instanceId(),
						instance.sourcePhraseId(),
						instance.sourcePhraseId(),
						instance.triggerTime(),
						instance.sectionIndex(),
						generationId,
						instance.targetIds().size(),
						"atomicSpatialRequiresTwoResolvedTargets"
					));
					continue;
				}
				List<PhraseGrammarExpander.ExpandedPhraseEvent> expanded =
					PhraseGrammarExpander.expand(instance, layout);
				if (expanded.isEmpty()) {
					traces.add(PhraseCompileTrace.rejected(
						PhraseCompileTrace.Status.EXPAND_EMPTY,
						instance.instanceId(),
						instance.sourcePhraseId(),
						instance.sourcePhraseId(),
						instance.triggerTime(),
						instance.sectionIndex(),
						generationId,
						instance.targetIds().size(),
						"expandProducedZeroEvents"
					));
					continue;
				}
			expandable.add(instance);
			int targetCount = Math.max(1, expanded.size());
			for (PhraseGrammarExpander.ExpandedPhraseEvent event : expanded) {
				TimelineGenerationMetadata metadata = session.forPhrase(
					instance.sectionIndex(),
					instance.phraseIndex() >= 0
						? instance.phraseIndex()
						: plan.musicalPhraseIndexAt(event.timeSeconds())
				);
				Map<String, Object> params = ChoreographyPhraseBatchSupport.tagAtomicBatch(
					event.params(),
					instance.instanceId(),
					instance.sourcePhraseId(),
					targetCount
				);
				TimelineAnimationEvent timelineEvent = applyMusicalImpactIfSupported(
					instance,
					event.timeSeconds(),
					event.durationSeconds(),
					event.primitiveId(),
					event.targetObjectId(),
					event.energy(),
					params,
					semanticEnabled
				);
				draft.add(withLayerMetadata(timelineEvent, metadata, instance.layer()));
			}
		}
		return new ExpandOutcome(draft, expandable);
	}

	/**
	 * AE.2.4: execute Impact / PulseStyle baked on the phrase instance — no re-decide.
	 * Musical Impact only when compile toggle is on and instance.impactMode is MUSICAL_IMPACT.
	 */
	private static TimelineAnimationEvent applyMusicalImpactIfSupported(
		ChoreographyPhraseInstance instance,
		double impactTimeSeconds,
		double fallbackDuration,
		String animationTypeId,
		String targetObjectId,
		float energy,
		Map<String, Object> params,
		boolean semanticEnabled
	) {
		Map<String, Object> mutable = new HashMap<>(params != null ? params : Map.of());
		String anim = animationTypeId != null ? animationTypeId : "";
			PulseMotionStyle pulseStyle = instance != null ? instance.pulseMotionStyle() : null;
			if (pulseStyle != null && ImpactAnchorTiming.isSupportedAnimationType(anim)
				&& anim.equalsIgnoreCase("Pulse")) {
				mutable.put(PulseMotionStyle.KEY, pulseStyle.name());
			}

			// BB-411: Musical Impact for ACCENT and for PHRASE/HERO when animation type supports it.
			boolean layerAllowsMusical = instance != null && (
				instance.layer() == ChoreographyLayer.ACCENT
					|| instance.layer() == ChoreographyLayer.PHRASE
					|| instance.layer() == ChoreographyLayer.HERO
			);
			boolean musical = semanticEnabled
				&& layerAllowsMusical
				&& instance != null
				&& instance.impactMode() == ImpactAnchorMode.MUSICAL_IMPACT
				&& ImpactAnchorTiming.isSupportedAnimationType(anim);
		if (!musical) {
			return new TimelineAnimationEvent(
				"", impactTimeSeconds, Math.max(0.05, fallbackDuration), anim, targetObjectId, energy, mutable);
		}

		double anticipation = instance.anticipationSeconds();
		double duration = instance.motion() != null
			? Math.max(0.05, instance.motion().durationSeconds())
			: Math.max(0.05, fallbackDuration);
		// release kept implicit in duration = anticipation + release from PlanBuilder
		if (anticipation >= duration) {
			anticipation = Math.max(0.0, duration - 0.05);
		}
		double start = Math.max(0.0, impactTimeSeconds - anticipation);
		double offset = impactTimeSeconds - start;
		if (offset >= duration) {
			offset = Math.max(0.0, duration - 0.05);
		}
		try {
			ImpactAnchorTiming.writeInto(
				mutable, anim, duration, ImpactAnchorMode.MUSICAL_IMPACT, offset);
		} catch (RuntimeException ignored) {
			mutable.put(ImpactAnchorTiming.KEY_MODE, ImpactAnchorMode.LEGACY_START.name());
			mutable.remove(ImpactAnchorTiming.KEY_OFFSET);
			start = impactTimeSeconds;
			duration = Math.max(0.05, fallbackDuration);
		}
		return new TimelineAnimationEvent(
			"", start, duration, anim, targetObjectId, energy, mutable);
	}

	/**
	 * BB-393: reject only when the stage session is clearly bound (at least one plan
	 * stage-role target exists) and this specific id is absent — never fabricate objects.
	 * Synthetic unit-test IDs with an empty/unrelated StageObjectSystem still write.
	 */
	private static boolean isMissingStageObject(
		@Nullable BuildLayerManager layerManager,
		String targetId,
		ChoreographyPlan plan
	) {
		if (layerManager == null || targetId == null || targetId.isBlank()) return false;
		var stageSystem = layerManager.getStageObjectSystem();
		if (stageSystem == null) return false;
		boolean anyRolePresent = false;
		if (plan != null) {
			for (ChoreographyPlan.StageRoleAssignment role : plan.stageRoles()) {
				if (role == null || role.targetObjectId() == null || role.targetObjectId().isBlank()) {
					continue;
				}
				if (stageSystem.get(role.targetObjectId()) != null) {
					anyRolePresent = true;
					break;
				}
			}
		}
		if (!anyRolePresent) return false;
		return stageSystem.get(targetId) == null;
	}

	private static TimelineAnimationEvent withLayerMetadata(
		TimelineAnimationEvent event,
		TimelineGenerationMetadata metadata,
		ChoreographyLayer layer
	) {
		Map<String, Object> params = layer.scaleEventParams(event.getParameters(), event.getEnergy());
		TimelineAnimationEvent scaled = new TimelineAnimationEvent(
			event.getEventId(),
			event.getTimeSeconds(),
			event.getDurationSeconds(),
			event.getAnimationTypeId(),
			event.getTargetObjectId(),
			layer.scaleEnergy(event.getEnergy()),
			params
		);
		if (metadata == null) {
			return scaled;
		}
		TimelineAnimationEvent withMeta = TimelineDraftWriter.withMetadata(scaled, metadata);
		return withMeta != null ? withMeta : scaled;
	}

	private static com.beatblock.automap.choreography.grammar.PhraseTriggerContext resolveGrammarPhraseTriggerContext(
		com.beatblock.automap.choreography.grammar.PhraseTriggerContext globalContext,
		ChoreographyPlan plan,
		com.beatblock.automap.choreography.grammar.ChoreographyPhrase phrase
	) {
		int sectionIndex = phrase.sectionIndex();
		if (sectionIndex < 0 || sectionIndex >= plan.sections().size()) {
			return globalContext;
		}
		return com.beatblock.automap.choreography.grammar.PhraseTriggerContext.forSection(
			globalContext,
			plan.sections().get(sectionIndex)
		);
	}

	public static int compileCameraEvents(Timeline timeline, ChoreographyPlan plan) {
		return compileCameraEvents(timeline, plan, ReplaceMode.REPLACE_GENERATED);
	}

	public static int compileCameraEvents(Timeline timeline, ChoreographyPlan plan, ReplaceMode mode) {
		return compileCameraEvents(timeline, plan, mode != null ? mode.toPolicy() : ContentReplacePolicy.append(), null);
	}

	public static int compileCameraEvents(
		Timeline timeline,
		ChoreographyPlan plan,
		ContentReplacePolicy policy
	) {
		return compileCameraEvents(timeline, plan, policy, null);
	}

		private static int compileCameraEvents(
			Timeline timeline,
			ChoreographyPlan plan,
			ContentReplacePolicy policy,
			@Nullable GenerationSession session
		) {
			if (timeline == null || plan == null) return 0;
			var trackListState = resolveTrackListState();
			if (ChoreographyCompileApplicator.isTrackLocked(
				timeline, trackListState, Timeline.TRACK_ID_CAMERA)) {
				return 0;
			}
			if (plan.cameraPhrases().isEmpty()) {
				ChoreographyCompileApplicator.applyCamera(timeline, policy, trackListState);
				return 0;
			}
		GenerationSession resolved = session != null
			? session
			: GenerationSession.create(
				com.beatblock.timeline.generation.TimelineGeneratorIds.SMART_AUTOMAP,
				timeline
			);
		TimingSnapResolver.SnapContext snapContext = TimingSnapResolver.SnapContext.from(plan);
		List<CameraShot> decoded = new ArrayList<>();
		List<TimelineGenerationMetadata> metadataByShot = new ArrayList<>();
		for (ChoreographyPlan.CameraPhrase phrase : plan.cameraPhrases()) {
			if (!ChoreographyPlanEditor.isCameraEnabled(plan, phrase)) continue;
			double eventTime = TimingSnapResolver.snap(
				phrase.timeSeconds(),
				phrase.timingSnap(),
				snapContext
			);
			TimelineGenerationMetadata metadata = resolved.forPhrase(
				phrase.sectionIndex(),
				plan.musicalPhraseIndexAt(eventTime)
			);
			decoded.add(CameraShotCodec.fromPhrase(phrase.withTimeSeconds(eventTime)));
			metadataByShot.add(metadata);
		}
		List<CameraShot> planned = CameraContinuityPlanner.plan(decoded);
		List<CameraShotTimelineWriter.TaggedShot> shots = new ArrayList<>(planned.size());
		for (int i = 0; i < planned.size(); i++) {
			shots.add(new CameraShotTimelineWriter.TaggedShot(planned.get(i), metadataByShot.get(i)));
		}
		ChoreographyCompileApplicator.applyCamera(timeline, policy, trackListState);
		return CameraShotTimelineWriter.writeTagged(timeline, shots);
	}

	public static int compileVfxEvents(Timeline timeline, ChoreographyPlan plan) {
		return compileVfxEvents(timeline, plan, ReplaceMode.REPLACE_GENERATED);
	}

	public static int compileVfxEvents(Timeline timeline, ChoreographyPlan plan, ReplaceMode mode) {
		return compileVfxEvents(timeline, plan, mode != null ? mode.toPolicy() : ContentReplacePolicy.append(), null);
	}

	public static int compileVfxEvents(
		Timeline timeline,
		ChoreographyPlan plan,
		ContentReplacePolicy policy
	) {
		return compileVfxEvents(timeline, plan, policy, null);
	}

		private static int compileVfxEvents(
			Timeline timeline,
			ChoreographyPlan plan,
			ContentReplacePolicy policy,
			@Nullable GenerationSession session
		) {
			if (timeline == null || plan == null) return 0;
			var trackListState = resolveTrackListState();
			if (ChoreographyCompileApplicator.isTrackLocked(
				timeline, trackListState, Timeline.TRACK_ID_GLOBAL)) {
				return 0;
			}
			if (plan.vfxPhrases().isEmpty()) {
				ChoreographyCompileApplicator.applyVfx(timeline, policy, trackListState);
				return 0;
			}
		GenerationSession resolved = session != null
			? session
			: GenerationSession.create(
				com.beatblock.timeline.generation.TimelineGeneratorIds.SMART_AUTOMAP,
				timeline
			);
		TimingSnapResolver.SnapContext snapContext = TimingSnapResolver.SnapContext.from(plan);
		record PendingVfx(double timeSeconds, GlobalEventPayload payload, TimelineGenerationMetadata metadata) {}
		List<PendingVfx> pending = new ArrayList<>();
		for (ChoreographyVfx phrase : plan.vfxPhrases()) {
			if (!ChoreographyPlanEditor.isVfxEnabled(plan, phrase)) continue;
			double eventTime = TimingSnapResolver.snap(
				phrase.timeSeconds(),
				TimingSnapDefaults.forVfx(phrase),
				snapContext
			);
			GlobalEventPayload payload = ChoreographyVfxPayloadMapper.toPayload(phrase);
			TimelineGenerationMetadata metadata = resolved.forPhrase(
				phrase.sectionIndex(),
				plan.musicalPhraseIndexAt(eventTime)
			);
			pending.add(new PendingVfx(eventTime, payload, metadata));
		}
		ChoreographyCompileApplicator.applyVfx(timeline, policy, trackListState);
		for (PendingVfx item : pending) {
			timeline.addGlobalPayloadEvent(item.timeSeconds(), item.payload(), item.metadata());
		}
		return pending.size();
	}

	/** Test-only: fail after animation compile so callers can prove outer snapshot rollback (BB-301). */
	private static final AtomicBoolean FORCE_FAIL_AFTER_ANIMATIONS_FOR_TEST = new AtomicBoolean(false);

	/** Arm one mid-{@link #compileAll} failure after animations are written. */
	public static void armCompileAllFailureAfterAnimationsForTest() {
		FORCE_FAIL_AFTER_ANIMATIONS_FOR_TEST.set(true);
	}

	/** 编译动画、镜头与 VFX 短语（Smart Auto-Map 统一入口）。 */
	public static SmartAutoMapCompileResult compileAll(
		Timeline timeline,
		ChoreographyPlan plan,
		ChoreographyCompileOptions options
	) {
		return compileAll(timeline, plan, options, null);
	}

	public static SmartAutoMapCompileResult compileAll(
		Timeline timeline,
		ChoreographyPlan plan,
		ChoreographyCompileOptions options,
		@Nullable BuildLayerManager layerManager
	) {
		ChoreographyCompileOptions compileOptions = options != null ? options : ChoreographyCompileOptions.smartAutoMap();
		GenerationSession session = compileOptions.resolveSession(timeline);
		AnimationCompileResult animationResult = compileAnimationEventsDetailed(
			timeline,
			plan,
			compileOptions,
			session,
			layerManager
		);
		// BB-307: locked track returns empty this-compile traces — never load historical store.
		List<PhraseCompileTrace> phraseTraces = animationResult.traces();
		if (FORCE_FAIL_AFTER_ANIMATIONS_FOR_TEST.compareAndSet(true, false)) {
			throw new IllegalStateException("injected compileAll failure after animations");
		}
		// BB-320: hard write failure must abort outer GenerationDocumentSnapshot txn
		// (do not soft-return so SmartAutoMapEngine can save Plan / capture After).
		if (animationResult.status() == AnimationCompileStatus.ATOMIC_WRITE_FAILED) {
			throw new AtomicPhraseWriteException(
				"atomic phrase write failed; outer snapshot must restore before-state");
		}
		int cameras = compileCameraEvents(timeline, plan, compileOptions.cameraMode(), session);
		int vfx = compileVfxEvents(timeline, plan, compileOptions.vfxMode(), session);
		int builds = BuildSequenceCompiler.compile(
			timeline, plan, layerManager, session, compileOptions.animationMode());
		return new SmartAutoMapCompileResult(
			animationResult.writtenEvents(),
			cameras,
			vfx,
			builds,
			session.generationId(),
			phraseTraces,
			animationResult.status()
		);
	}

	/**
	 * 仅重编译指定段落：清除该段 smart-automap 归属内容，并只写入该段短语。
	 * Without {@link BuildLayerManager}, BUILD is skipped — prefer
	 * {@link #compileSection(Timeline, ChoreographyPlan, int, BuildLayerManager)}.
	 */
	public static SmartAutoMapCompileResult compileSection(
		Timeline timeline,
		ChoreographyPlan plan,
		int sectionIndex
	) {
		return compileSection(timeline, plan, sectionIndex, null);
	}

	/**
	 * Section recompile including BUILD when {@code layerManager} is provided (BB-329).
	 */
	public static SmartAutoMapCompileResult compileSection(
		Timeline timeline,
		ChoreographyPlan plan,
		int sectionIndex,
		@Nullable BuildLayerManager layerManager
	) {
		if (timeline == null || plan == null || sectionIndex < 0) {
			return new SmartAutoMapCompileResult(
				0, 0, 0, 0, "", List.of(), AnimationCompileStatus.OK);
		}
		return compileAll(
			timeline,
			filterPlanToSection(plan, sectionIndex),
			ChoreographyCompileOptions.forSection(sectionIndex),
			layerManager
		);
	}

	private static ChoreographyPlan filterPlanToSection(ChoreographyPlan plan, int sectionIndex) {
		return new ChoreographyPlan(
			plan.sections(),
			plan.stageRoles(),
			ChoreographyPlanEditor.motionPhrasesInSection(plan, sectionIndex),
			ChoreographyPlanEditor.cameraPhrasesInSection(plan, sectionIndex),
			ChoreographyPlanEditor.vfxPhrasesInSection(plan, sectionIndex),
			plan.densityCurve(),
			plan.sectionEdits(),
			plan.musicalStructure(),
			ChoreographyPlanEditor.spatialMotifPhrasesInSection(plan, sectionIndex),
			ChoreographyPlanEditor.choreographyPhrasesInSection(plan, sectionIndex),
			buildSequencesInSection(plan, sectionIndex)
		);
	}

	private static List<BuildSequencePlan> buildSequencesInSection(ChoreographyPlan plan, int sectionIndex) {
		if (plan == null || plan.buildSequences().isEmpty()) {
			return List.of();
		}
		List<BuildSequencePlan> out = new ArrayList<>();
		for (BuildSequencePlan sequence : plan.buildSequences()) {
			if (sequence != null && sequence.sectionIndex() == sectionIndex) {
				out.add(sequence);
			}
		}
		return List.copyOf(out);
	}

	/** Resolve live editor track locks for generation (BB-223). */
	private static com.beatblock.timeline.rendering.@Nullable TimelineTrackListState resolveTrackListState() {
		var context = com.beatblock.BeatBlock.getContextOrNull();
		var editor = context != null ? context.timelineEditor() : null;
		return editor != null ? editor.getTrackListState() : null;
	}

	public record SmartAutoMapCompileResult(
		int animationEvents,
		int cameraEvents,
		int vfxEvents,
		int buildEvents,
		String generationId,
		List<PhraseCompileTrace> phraseTraces,
		AnimationCompileStatus animationStatus
	) {
		public SmartAutoMapCompileResult {
			generationId = generationId != null ? generationId : "";
			buildEvents = Math.max(0, buildEvents);
			phraseTraces = phraseTraces != null ? List.copyOf(phraseTraces) : List.of();
			animationStatus = animationStatus != null ? animationStatus : AnimationCompileStatus.OK;
		}

		/** 兼容旧调用：无 BUILD 计数 / 无 phrase traces。 */
		public SmartAutoMapCompileResult(
			int animationEvents,
			int cameraEvents,
			int vfxEvents,
			String generationId
		) {
			this(animationEvents, cameraEvents, vfxEvents, 0, generationId, List.of(), AnimationCompileStatus.OK);
		}

		/** 兼容旧调用：无 phrase traces / status。 */
		public SmartAutoMapCompileResult(
			int animationEvents,
			int cameraEvents,
			int vfxEvents,
			int buildEvents,
			String generationId
		) {
			this(animationEvents, cameraEvents, vfxEvents, buildEvents, generationId, List.of(), AnimationCompileStatus.OK);
		}

		/** 兼容旧调用：无 animationStatus。 */
		public SmartAutoMapCompileResult(
			int animationEvents,
			int cameraEvents,
			int vfxEvents,
			int buildEvents,
			String generationId,
			List<PhraseCompileTrace> phraseTraces
		) {
			this(animationEvents, cameraEvents, vfxEvents, buildEvents, generationId, phraseTraces, AnimationCompileStatus.OK);
		}
	}
}
