package com.beatblock.automap.choreography;

import com.beatblock.BeatBlock;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.generation.ContentReplacePolicy;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.golden.Ae0ShowcaseFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.0.1 Final — PhraseCompileTrace authenticity (BB-304–309).
 */
@WithBeatBlockContext
class PhraseCompileTraceIntegrityTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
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
				"id", "WAVE", "WAVE", 1.0, 0, "gen-1", 8, 8,
				PhraseCompileTrace.Status.ACCEPTED, "", List.of()));
	}

	@Test
	void everySpatialPhraseInstanceHasTrace() {
		GoldenProjectContext resonance = Ae0ShowcaseFixtures.resonance();
		registerStages(resonance.layers());
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(resonance.timeline());
		ChoreographyPlanCompiler.SmartAutoMapCompileResult result =
			ChoreographyPlanCompiler.compileAll(
				resonance.timeline(), plan, ChoreographyCompileOptions.smartAutoMap(), resonance.layers());

		List<PhraseCompileTrace> traces = result.phraseTraces();
		assertFalse(traces.isEmpty());

		for (SpatialMotifPhrase phrase : plan.spatialMotifPhrases()) {
			String motif = phrase.motifId().name();
			boolean explained = traces.stream().anyMatch(t ->
				motif.equalsIgnoreCase(String.valueOf(t.motifId()))
					&& Math.abs(t.triggerTimeSeconds() - phrase.timeSeconds()) < 0.25);
			assertTrue(explained, "spatial phrase at " + phrase.timeSeconds() + " (" + motif
				+ ") must have a per-instance trace");
		}

		for (PhraseCompileTrace trace : traces) {
			if (trace.status() == PhraseCompileTrace.Status.ACCEPTED) {
				assertFalse(trace.acceptedEventIds().isEmpty(),
					"ACCEPTED must carry real event ids: " + trace.instanceId());
				assertEquals(trace.acceptedEventIds().size(), trace.acceptedTargetCount());
				assertEquals(result.generationId(), trace.generationId(),
					"ACCEPTED generationId must match compile session");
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
		Set<String> climaxIds = new HashSet<>();
		for (PhraseCompileTrace trace : before) {
			if (trace.sectionIndex() == 3) {
				climaxIds.add(trace.instanceId() + "|" + trace.status());
			}
		}
		assertFalse(climaxIds.isEmpty(), "expected climax-section traces before section recompile");

		ChoreographyPlanCompiler.compileSection(timeline, plan, 1);

		List<PhraseCompileTrace> after = PhraseCompileTraceStore.load(timeline);
		Set<String> climaxAfter = new HashSet<>();
		for (PhraseCompileTrace trace : after) {
			if (trace.sectionIndex() == 3) {
				climaxAfter.add(trace.instanceId() + "|" + trace.status());
			}
		}
		assertEquals(climaxIds, climaxAfter, "BB-306: other section document traces must survive");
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
	void appendCompileTracesOnlyCurrentGenerationIds() {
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
		var second = ChoreographyPlanCompiler.compileAll(timeline, plan, append, binary.layers());
		String gen2 = second.generationId();
		assertNotEquals(gen1, gen2);

		for (PhraseCompileTrace trace : second.phraseTraces()) {
			if (trace.status() == PhraseCompileTrace.Status.ACCEPTED) {
				assertEquals(gen2, trace.generationId(),
					"BB-304: APPEND compile result must not claim prior generation events");
			}
		}
	}

	@Test
	void oscRoundTripPreservesDocumentTraces() throws Exception {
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
		assertEquals(before.getFirst().status(), after.getFirst().status());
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
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());
		long manualAfter = timeline.getAutoAnimationEvents().stream()
			.filter(e -> e.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(e.getParameters().get("eventOrigin"))))
			.count();
		assertEquals(manualBefore, manualAfter);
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
