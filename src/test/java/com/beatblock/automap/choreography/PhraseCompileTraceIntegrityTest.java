package com.beatblock.automap.choreography;

import com.beatblock.BeatBlock;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.command.AddTimelineAnimationEventCommand;
import com.beatblock.timeline.generation.ContentReplacePolicy;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.golden.Ae0ShowcaseFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.0.1 Final / R2 — PhraseCompileTrace authenticity (BB-304–309 / BB-318).
 */
@WithBeatBlockContext
class PhraseCompileTraceIntegrityTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@AfterEach
	void clearInjection() {
		AddTimelineAnimationEventCommand.clearFailureInjectionForTest();
	}

	@TempDir
	Path tempDir;

	@Test
	void committedEmptyEventIdsIsWriteFailedNotAccepted() {
		PhraseCompileTrace trace = PhraseCompileTrace.committed(
			"id", "WAVE", "WAVE", 1.0, 0, "gen-1", 8, List.of(), true);
		assertEquals(PhraseCompileTrace.Status.WRITE_FAILED, trace.status());
		assertTrue(trace.acceptedEventIds().isEmpty());
		assertThrows(IllegalArgumentException.class, () ->
			new PhraseCompileTrace(
				"id", "WAVE", "WAVE", 1.0, 0, "gen-1", "smart-automap", 8, 8,
				PhraseCompileTrace.Status.ACCEPTED, "", List.of()));
	}

	@Test
	void everySpatialPhraseInstanceHasOneToOneTrace() {
		GoldenProjectContext resonance = Ae0ShowcaseFixtures.resonance();
		registerStages(resonance.layers());
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(resonance.timeline());
		ChoreographyPlanCompiler.SmartAutoMapCompileResult result =
			ChoreographyPlanCompiler.compileAll(
				resonance.timeline(), plan, ChoreographyCompileOptions.smartAutoMap(), resonance.layers());

		List<PhraseCompileTrace> traces = result.phraseTraces();
		assertFalse(traces.isEmpty());

		Set<String> claimed = new HashSet<>();
		int ordinal = 0;
		for (SpatialMotifPhrase phrase : plan.spatialMotifPhrases()) {
			String acceptedId = ChoreographyPhraseBatchSupport.spatialInstanceId(ordinal);
			String disabledId = "spatial:disabled:" + ordinal;
			String densityId = "spatial:density:" + ordinal;
			String unboundId = "spatial:unbound:" + ordinal;
			PhraseCompileTrace match = null;
			for (PhraseCompileTrace trace : traces) {
				String id = trace.instanceId();
				if (id.equals(acceptedId) || id.equals(disabledId)
					|| id.equals(densityId) || id.equals(unboundId)
					|| (id.equals(acceptedId) /* budget/conflict keep same id */)) {
					match = trace;
					break;
				}
			}
			// Budget/conflict may keep spatialInstanceId; also scan by motif+section if ordinal id missing.
			if (match == null) {
				String motif = phrase.motifId().name();
				for (PhraseCompileTrace trace : traces) {
					if (claimed.contains(trace.instanceId())) continue;
					if (motif.equalsIgnoreCase(String.valueOf(trace.motifId()))
						&& trace.sectionIndex() == phrase.sectionIndex()
						&& Double.compare(trace.triggerTimeSeconds(), phrase.timeSeconds()) == 0) {
						match = trace;
						break;
					}
				}
			}
			assertNotNull(match, "spatial phrase ordinal " + ordinal + " at " + phrase.timeSeconds()
				+ " must have exactly one per-instance trace");
			assertTrue(claimed.add(match.instanceId()),
				"trace instanceId must be unique across authored spatial phrases: " + match.instanceId());
			ordinal++;
		}

		Map<String, TimelineAnimationEvent> byId = indexEvents(resonance.timeline());
		Set<String> acceptedEventIds = new HashSet<>();
		for (PhraseCompileTrace trace : traces) {
			if (trace.status() != PhraseCompileTrace.Status.ACCEPTED) continue;
			assertFalse(trace.generationId().isBlank(), "ACCEPTED must have generationId");
			assertEquals(result.generationId(), trace.generationId());
			assertEquals(trace.acceptedEventIds().size(), trace.acceptedTargetCount());
			assertFalse(trace.acceptedEventIds().isEmpty());
			for (String eventId : trace.acceptedEventIds()) {
				assertTrue(acceptedEventIds.add(eventId), "event id must be unique across ACCEPTED: " + eventId);
				TimelineAnimationEvent event = byId.get(eventId);
				assertNotNull(event, "ACCEPTED event must exist: " + eventId);
				Object gen = event.getParameters().get(
					com.beatblock.timeline.generation.TimelineGenerationMetadataSupport.PARAM_GENERATION_ID);
				assertNotNull(gen, "event generationId must not be null");
				assertEquals(trace.generationId(), String.valueOf(gen));
				assertEquals(trace.instanceId(), ChoreographyPhraseBatchSupport.phraseInstanceIdOf(event));
			}
		}
	}

	@Test
	void sectionRecompilePreservesOtherSectionDocumentTraces() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());

		List<PhraseCompileTrace> before = PhraseCompileTraceStore.load(timeline);
		assertFalse(before.isEmpty());
		Map<String, PhraseCompileTrace> climaxById = new HashMap<>();
		for (PhraseCompileTrace trace : before) {
			if (trace.sectionIndex() == 3) {
				climaxById.put(trace.instanceId(), trace);
			}
		}
		assertFalse(climaxById.isEmpty(), "expected climax-section traces before section recompile");

		ChoreographyPlanCompiler.compileSection(timeline, plan, 1);

		List<PhraseCompileTrace> after = PhraseCompileTraceStore.load(timeline);
		for (Map.Entry<String, PhraseCompileTrace> entry : climaxById.entrySet()) {
			PhraseCompileTrace surviving = after.stream()
				.filter(t -> entry.getKey().equals(t.instanceId()))
				.findFirst()
				.orElse(null);
			assertNotNull(surviving, "BB-306: climax instance must survive: " + entry.getKey());
			assertEquals(entry.getValue().status(), surviving.status());
			assertEquals(entry.getValue().generationId(), surviving.generationId());
			assertEquals(entry.getValue().acceptedEventIds(), surviving.acceptedEventIds());
		}
	}

	@Test
	void lockedAnimationTrackReturnsSkippedLockedWithoutHistoricalTraces() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());
		List<PhraseCompileTrace> documentBefore = PhraseCompileTraceStore.load(timeline);
		assertFalse(documentBefore.isEmpty());

		var ctx = BeatBlock.getContextOrNull();
		assertTrue(ctx != null && ctx.timelineEditor() != null);
		TimelineEditor editor = ctx.timelineEditor();
		int animRow = TimelineInteractiveTrackSlots.logicalRowForTrackId(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO);
		assertTrue(animRow >= 0);
		editor.getTrackListState().setLocked(animRow, true);

		ChoreographyPlanCompiler.SmartAutoMapCompileResult result =
			ChoreographyPlanCompiler.compileAll(
				timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());

		assertEquals(
			ChoreographyPlanCompiler.AnimationCompileStatus.SKIPPED_LOCKED,
			result.animationStatus());
		assertTrue(result.phraseTraces().isEmpty(),
			"BB-307: locked compile must not return historical traces as this-compile result");
		assertEquals(documentBefore.size(), PhraseCompileTraceStore.load(timeline).size(),
			"document traces unchanged on lock");

		editor.getTrackListState().setLocked(animRow, false);
	}

	@Test
	void appendKeepsPriorGenerationDocumentTracesAndEvents() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);

		ChoreographyCompileOptions append = new ChoreographyCompileOptions(
			ContentReplacePolicy.append(),
			ContentReplacePolicy.append(),
			ContentReplacePolicy.append()
		);
		var first = ChoreographyPlanCompiler.compileAll(timeline, plan, append, binary.layers());
		String gen1 = first.generationId();
		Set<String> gen1EventIds = eventIdsForGeneration(timeline, gen1);
		assertFalse(gen1EventIds.isEmpty());

		var second = ChoreographyPlanCompiler.compileAll(timeline, plan, append, binary.layers());
		String gen2 = second.generationId();
		assertNotEquals(gen1, gen2);

		for (PhraseCompileTrace trace : second.phraseTraces()) {
			if (trace.status() == PhraseCompileTrace.Status.ACCEPTED) {
				assertEquals(gen2, trace.generationId(),
					"BB-304: APPEND compile result must not claim prior generation events");
			}
		}

		List<PhraseCompileTrace> document = PhraseCompileTraceStore.load(timeline);
		boolean hasGen1 = document.stream().anyMatch(t -> gen1.equals(t.generationId()));
		boolean hasGen2 = document.stream().anyMatch(t -> gen2.equals(t.generationId()));
		assertTrue(hasGen1, "BB-315: APPEND must keep prior generation document traces");
		assertTrue(hasGen2, "BB-315: APPEND must add current generation document traces");

		Set<String> gen1After = eventIdsForGeneration(timeline, gen1);
		assertEquals(gen1EventIds, gen1After, "APPEND must keep prior generation events");
		assertFalse(eventIdsForGeneration(timeline, gen2).isEmpty());
	}

	@Test
	void oscRoundTripPreservesFullDocumentTraces() throws Exception {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());
		List<PhraseCompileTrace> before = PhraseCompileTraceStore.load(timeline);
		assertFalse(before.isEmpty());

		Path osc = tempDir.resolve("trace-roundtrip.osc");
		OscProjectStore.save(osc, timeline, binary.layers());

		Timeline loaded = Timeline.createDefault();
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		OscProjectStore.applyRoot(OscProjectStore.readRoot(osc), layers, loaded);
		List<PhraseCompileTrace> after = PhraseCompileTraceStore.load(loaded);
		assertEquals(before.size(), after.size(), "OSC must round-trip phraseCompileTraces");
		for (int i = 0; i < before.size(); i++) {
			PhraseCompileTrace a = before.get(i);
			PhraseCompileTrace b = after.get(i);
			assertEquals(a.instanceId(), b.instanceId());
			assertEquals(a.status(), b.status());
			assertEquals(a.generationId(), b.generationId());
			assertEquals(a.sectionIndex(), b.sectionIndex());
			assertEquals(a.acceptedEventIds(), b.acceptedEventIds());
			assertEquals(a.candidateTargetCount(), b.candidateTargetCount());
			assertEquals(a.acceptedTargetCount(), b.acceptedTargetCount());
		}
	}

	@Test
	void manualEventsSurviveRegenerate() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		long manualBefore = timeline.getAutoAnimationEvents().stream()
			.filter(e -> e.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(e.getParameters().get("eventOrigin"))))
			.count();
		assertTrue(manualBefore >= 1);
		Set<String> manualIdsBefore = new HashSet<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(event.getParameters().get("eventOrigin")))) {
				manualIdsBefore.add(event.getEventId());
			}
		}
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());
		Set<String> manualIdsAfter = new HashSet<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(event.getParameters().get("eventOrigin")))) {
				manualIdsAfter.add(event.getEventId());
			}
		}
		assertEquals(manualIdsBefore, manualIdsAfter);
	}

	@Test
	void undoRedoRoundTripsDocumentTracesViaSnapshot() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, binary.layers());
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());
		List<PhraseCompileTrace> afterCompile = PhraseCompileTraceStore.load(timeline);
		assertFalse(afterCompile.isEmpty());
		GenerationDocumentSnapshot after = GenerationDocumentSnapshot.capture(timeline, binary.layers());

		assertTrue(before.restore(timeline, binary.layers()));
		assertTrue(PhraseCompileTraceStore.load(timeline).isEmpty()
			|| !PhraseCompileTraceStore.load(timeline).equals(afterCompile));

		assertTrue(after.restore(timeline, binary.layers()));
		List<PhraseCompileTrace> restored = PhraseCompileTraceStore.load(timeline);
		assertEquals(afterCompile.size(), restored.size());
		assertEquals(afterCompile.getFirst().instanceId(), restored.getFirst().instanceId());
		assertEquals(afterCompile.getFirst().acceptedEventIds(), restored.getFirst().acceptedEventIds());
	}

	private static Map<String, TimelineAnimationEvent> indexEvents(Timeline timeline) {
		Map<String, TimelineAnimationEvent> byId = new HashMap<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event != null && !event.getEventId().isBlank()) {
				byId.put(event.getEventId(), event);
			}
		}
		return byId;
	}

	private static Set<String> eventIdsForGeneration(Timeline timeline, String generationId) {
		Set<String> ids = new HashSet<>();
		String key = com.beatblock.timeline.generation.TimelineGenerationMetadataSupport.PARAM_GENERATION_ID;
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event == null) continue;
			Object gen = event.getParameters().get(key);
			if (gen != null && generationId.equals(String.valueOf(gen))) {
				ids.add(event.getEventId());
			}
		}
		return ids;
	}

	private static void registerStages(BuildLayerManager layers) {
		if (layers == null || BeatBlock.getContext() == null
			|| BeatBlock.getContext().blockAnimationEngine() == null) {
			return;
		}
		var stages = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		stages.clear();
		for (BuildLayer layer : layers.getAll()) {
			if (layer != null && layer.getStageObject() != null) {
				stages.register(layer.getStageObject());
			}
		}
	}
}
