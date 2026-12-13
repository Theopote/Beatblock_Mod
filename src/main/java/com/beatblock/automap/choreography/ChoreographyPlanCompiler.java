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
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.generation.ContentReplacePolicy;
import com.beatblock.timeline.generation.GenerationSession;
import com.beatblock.timeline.generation.TimelineDraftWriter;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.playback.GlobalEventPayload;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

	/** Last animation-compile phrase traces (consumed by {@link #compileAll}). */
	private static final ThreadLocal<List<PhraseCompileTrace>> LAST_PHRASE_TRACES = new ThreadLocal<>();

	private ChoreographyPlanCompiler() {}

	public static int compileAnimationEvents(
		Timeline timeline,
		ChoreographyPlan plan,
		ChoreographyCompileOptions options
	) {
		if (timeline == null || plan == null || options == null) return 0;
		GenerationSession session = options.resolveSession(timeline);
		return compileAnimationEvents(
			timeline,
			plan,
			options.animationMode(),
			options.minGapSeconds(),
			session
		);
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
		return compileAnimationEvents(
			timeline,
			plan,
			replaceMode.toPolicy(),
			minGapSeconds,
			session
		);
	}

			private static int compileAnimationEvents(
				Timeline timeline,
				ChoreographyPlan plan,
				ContentReplacePolicy policy,
				double minGapSeconds,
				GenerationSession session
			) {
				var trackListState = resolveTrackListState();
				if (ChoreographyCompileApplicator.isTrackLocked(
					timeline, trackListState, Timeline.TRACK_ID_ANIMATION_AUTO)) {
					return 0;
				}

			// Build the full draft in memory first. Only then delete/replace + insert,
			// so a mid-materialize failure leaves the previous timeline intact.
			String fallbackTarget = AutoMapGenerator.resolveTargetObjectId();
			List<ChoreographyPlan.MotionPhrase> candidates = new ArrayList<>();
			for (ChoreographyPlan.MotionPhrase phrase : plan.motionPhrases()) {
				if (!ChoreographyPlanEditor.isMotionEnabled(plan, phrase)) continue;

				double density = plan.densityCurve().sampleAt(phrase.timeSeconds());
				double densityThreshold = ChoreographyPlanEditor.resolveDensityThreshold(plan, phrase, 0.15);
				if (density < densityThreshold) continue;

				candidates.add(phrase);
			}

			List<ChoreographyPlan.MotionPhrase> resolved = ChoreographyMotionGapResolver.resolve(
				candidates,
				minGapSeconds > 0 ? minGapSeconds : ChoreographyCompileOptions.DEFAULT_MIN_GAP_SECONDS
			);
			TimingSnapResolver.SnapContext snapContext = TimingSnapResolver.SnapContext.from(plan);

			List<ChoreographyPhraseInstance> instances = new ArrayList<>();
			int accentOrdinal = 0;
			for (ChoreographyPlan.MotionPhrase phrase : resolved) {
				String targetId = plan.resolveTargetObjectId(phrase.normalizedFeatureKey(), fallbackTarget);
				instances.add(ChoreographyPhraseInstanceMaterializer.fromAccent(
					phrase, targetId, accentOrdinal++, plan, snapContext
				));
			}
			instances.addAll(materializeSpatialMotifInstances(plan, snapContext));
			instances.addAll(materializeGrammarInstances(timeline, plan, snapContext));

			List<PhraseCompileTrace> traces = new ArrayList<>();
			BudgetEnforceResult budgeted =
				ChoreographyBudgetEnforcer.enforceInstancesWithTrace(instances, plan);
			traces.addAll(budgeted.traces());
			instances = new ArrayList<>(budgeted.accepted());
			instances = new ArrayList<>(ChoreographyConflictResolver.resolveWithTrace(instances, traces));

			List<TimelineAnimationEvent> draft = expandInstances(instances, plan, session);
			ChoreographyCompileApplicator.applyAnimation(timeline, policy, trackListState);
			int written = TimelineDraftWriter.insertGeneratedEvents(
				timeline,
				Timeline.TRACK_ID_ANIMATION_AUTO,
				draft
			);
			traces.addAll(acceptedTracesFromTimeline(timeline, instances));
			PhraseCompileTraceStore.save(timeline, traces);
			LAST_PHRASE_TRACES.set(List.copyOf(traces));
			return written;
		}

	private static List<PhraseCompileTrace> acceptedTracesFromTimeline(
		Timeline timeline,
		List<ChoreographyPhraseInstance> acceptedInstances
	) {
		if (acceptedInstances == null || acceptedInstances.isEmpty()) return List.of();
		Map<String, List<String>> eventIdsByInstance = new LinkedHashMap<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			String instanceId = ChoreographyPhraseBatchSupport.phraseInstanceIdOf(event);
			if (instanceId.isBlank()) continue;
			eventIdsByInstance
				.computeIfAbsent(instanceId, ignored -> new ArrayList<>())
				.add(event.getEventId() != null ? event.getEventId() : "");
		}
		List<PhraseCompileTrace> accepted = new ArrayList<>(acceptedInstances.size());
		for (ChoreographyPhraseInstance instance : acceptedInstances) {
			List<String> eventIds = eventIdsByInstance.getOrDefault(instance.instanceId(), List.of());
			accepted.add(PhraseCompileTrace.accepted(
				instance.instanceId(),
				instance.sourcePhraseId(),
				instance.sourcePhraseId(),
				instance.triggerTime(),
				instance.targetIds().size(),
				eventIds
			));
		}
		return accepted;
	}


	private static List<ChoreographyPhraseInstance> materializeSpatialMotifInstances(
		ChoreographyPlan plan,
		TimingSnapResolver.SnapContext snapContext
	) {
		if (plan.spatialMotifPhrases().isEmpty()) return List.of();
		List<ChoreographyPhraseInstance> out = new ArrayList<>();
		int spatialOrdinal = 0;
		for (SpatialMotifPhrase phrase : plan.spatialMotifPhrases()) {
			if (!ChoreographyPlanEditor.isSpatialMotifEnabled(plan, phrase)) {
				spatialOrdinal++;
				continue;
			}
			double density = plan.densityCurve().sampleAt(phrase.timeSeconds());
			if (density < 0.15) {
				spatialOrdinal++;
				continue;
			}
			out.add(ChoreographyPhraseInstanceMaterializer.fromSpatialMotif(
				phrase, spatialOrdinal, plan, snapContext
			));
			spatialOrdinal++;
		}
		return out;
	}

	private static List<ChoreographyPhraseInstance> materializeGrammarInstances(
		Timeline timeline,
		ChoreographyPlan plan,
		TimingSnapResolver.SnapContext snapContext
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
			if (!ChoreographyPlanEditor.isGrammarPhraseEnabled(plan, phrase)) {
				grammarOrdinal++;
				continue;
			}
			var phraseContext = resolveGrammarPhraseTriggerContext(globalContext, plan, phrase);
			out.addAll(ChoreographyPhraseInstanceMaterializer.fromGrammarPhrase(
				phrase, phraseContext, grammarOrdinal, plan, snapContext
			));
			grammarOrdinal++;
		}
		return out;
	}

	private static List<TimelineAnimationEvent> expandInstances(
		List<ChoreographyPhraseInstance> instances,
		ChoreographyPlan plan,
		GenerationSession session
	) {
		if (instances.isEmpty()) return List.of();
		BlockAnimationEngine animationEngine = SpatialMotifLayoutResolver.currentAnimationEngine();
		List<TimelineAnimationEvent> draft = new ArrayList<>();
		for (ChoreographyPhraseInstance instance : instances) {
			SpatialMotifLayout layout = SpatialMotifLayoutResolver.resolve(
				instance.targetIds(),
				instance.spatial().resolvedAxis(),
				animationEngine
			);
			List<PhraseGrammarExpander.ExpandedPhraseEvent> expanded =
				PhraseGrammarExpander.expand(instance, layout);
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
				TimelineAnimationEvent timelineEvent = new TimelineAnimationEvent(
					"",
					event.timeSeconds(),
					event.durationSeconds(),
					event.primitiveId(),
					event.targetObjectId(),
					event.energy(),
					params
				);
				draft.add(withLayerMetadata(timelineEvent, metadata, instance.layer()));
			}
		}
		return draft;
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
		LAST_PHRASE_TRACES.remove();
		int animations = compileAnimationEvents(
			timeline,
			plan,
			compileOptions.animationMode(),
			compileOptions.minGapSeconds(),
			session
		);
		List<PhraseCompileTrace> phraseTraces = LAST_PHRASE_TRACES.get();
		LAST_PHRASE_TRACES.remove();
		if (phraseTraces == null) {
			phraseTraces = PhraseCompileTraceStore.load(timeline);
		}
		if (FORCE_FAIL_AFTER_ANIMATIONS_FOR_TEST.compareAndSet(true, false)) {
			throw new IllegalStateException("injected compileAll failure after animations");
		}
		int cameras = compileCameraEvents(timeline, plan, compileOptions.cameraMode(), session);
		int vfx = compileVfxEvents(timeline, plan, compileOptions.vfxMode(), session);
		int builds = BuildSequenceCompiler.compile(
			timeline, plan, layerManager, session, compileOptions.animationMode());
		return new SmartAutoMapCompileResult(
			animations, cameras, vfx, builds, session.generationId(), phraseTraces);
	}

	/**
	 * 仅重编译指定段落：清除该段 smart-automap 归属内容，并只写入该段短语。
	 */
	public static SmartAutoMapCompileResult compileSection(
		Timeline timeline,
		ChoreographyPlan plan,
		int sectionIndex
	) {
		if (timeline == null || plan == null || sectionIndex < 0) {
			return new SmartAutoMapCompileResult(0, 0, 0, 0, "", List.of());
		}
		return compileAll(
			timeline,
			filterPlanToSection(plan, sectionIndex),
			ChoreographyCompileOptions.forSection(sectionIndex)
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
		List<PhraseCompileTrace> phraseTraces
	) {
		public SmartAutoMapCompileResult {
			generationId = generationId != null ? generationId : "";
			buildEvents = Math.max(0, buildEvents);
			phraseTraces = phraseTraces != null ? List.copyOf(phraseTraces) : List.of();
		}

		/** 兼容旧调用：无 BUILD 计数 / 无 phrase traces。 */
		public SmartAutoMapCompileResult(
			int animationEvents,
			int cameraEvents,
			int vfxEvents,
			String generationId
		) {
			this(animationEvents, cameraEvents, vfxEvents, 0, generationId, List.of());
		}

		/** 兼容旧调用：无 phrase traces。 */
		public SmartAutoMapCompileResult(
			int animationEvents,
			int cameraEvents,
			int vfxEvents,
			int buildEvents,
			String generationId
		) {
			this(animationEvents, cameraEvents, vfxEvents, buildEvents, generationId, List.of());
		}
	}
}
