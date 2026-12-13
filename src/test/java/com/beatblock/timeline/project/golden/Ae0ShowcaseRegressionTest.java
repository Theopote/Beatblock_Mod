package com.beatblock.timeline.project.golden;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.ChoreographyLayer;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEventOrigin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.0 showcase structural regression (not aesthetic scoring).
 */
@WithBeatBlockContext
class Ae0ShowcaseRegressionTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@TempDir
	Path tempDir;

	@ParameterizedTest
	@CsvSource({
		"ae0-s01-binary.osc, ae0-s01-binary, 5",
		"ae0-s02-genesis.osc, ae0-s02-genesis, 4",
		"ae0-s03-resonance.osc, ae0-s03-resonance, 4"
	})
	void showcaseRoundTripAndSyntheticAudio(
		String file,
		String projectId,
		int sectionCount
	) throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, file);
		Path roundTrip = tempDir.resolve("roundtrip-" + file);

		GoldenProjectRegressionHarness.RoundTripResult result = GoldenProjectRegressionHarness.run(
			source,
			roundTrip,
			probeTimesFor(file)
		);
		assertEquals(result.compileFingerprint(), result.reloadedCompileFingerprint());

		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		assertEquals(projectId, String.valueOf(loaded.timeline().getMetadata("projectId")));
		String audioPath = String.valueOf(loaded.timeline().getMetadata("audioPath"));
		assertTrue(audioPath.contains("ae0"), "audio path should reference ae0 fixture: " + audioPath);
		assertTrue(audioPath.startsWith("synthetic://"),
			"audio must be labeled synthetic in persisted audioPath: " + audioPath);

		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(loaded.timeline());
		assertNotNull(plan);
		assertEquals(sectionCount, plan.sections().size());
		assertFalse(plan.musicalStructure().beatTimes().isEmpty());
		assertTrue(hasManualEvent(loaded.timeline()), "showcase must keep a MANUAL origin event");
	}

	@Test
	void s01BinaryUsesExpectedMotifsAndStableCamera() throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, "ae0-s01-binary.osc");
		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(loaded.timeline());
		assertNotNull(plan);
		assertEquals(SectionType.DROP, plan.sections().get(3).sectionType());
		assertEquals("Climax", plan.sections().get(3).label());

		Set<SpatialMotifId> patterns = motifIds(plan);
		assertTrue(patterns.contains(SpatialMotifId.WAVE));
		assertTrue(patterns.contains(SpatialMotifId.CASCADE) || patterns.contains(SpatialMotifId.ALTERNATE));
		assertFalse(plan.cameraPhrases().isEmpty());
		assertEquals(1, plan.cameraPhrases().size(), "Binary uses a single stable camera");
	}

	@Test
	void s02GenesisHasArchitecturalLayersAndBuildClips() throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, "ae0-s02-genesis.osc");
		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		assertTrue(loaded.layers().getAll().stream().anyMatch(l -> l.getId().contains("hero-structure")));
		assertTrue(loaded.layers().getAll().stream().anyMatch(l -> l.getId().contains("hero-facade")));
		assertTrue(loaded.layers().getAll().stream().anyMatch(l -> l.getId().contains("roads")));
		assertTrue(loaded.layers().getAll().size() >= 8, "hero + facade + roads + supports");

		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(loaded.timeline());
		assertNotNull(plan);
		assertEquals("Genesis", plan.sections().get(3).label());
		assertTrue(plan.cameraPhrases().size() >= 3);
	}

	@Test
	void s03ResonanceUsesWaveFamilyMotifs() throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, "ae0-s03-resonance.osc");
		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(loaded.timeline());
		assertNotNull(plan);

		Set<SpatialMotifId> patterns = new HashSet<>(motifIds(plan));
		for (var phrase : plan.spatialMotifPhrases()) {
			patterns.add(phrase.motifId());
		}
		assertTrue(patterns.contains(SpatialMotifId.WAVE));
		assertTrue(
			patterns.contains(SpatialMotifId.RIPPLE)
				|| patterns.contains(SpatialMotifId.SWEEP)
				|| patterns.contains(SpatialMotifId.CASCADE),
			"expected WAVE-family motifs, got " + patterns
		);
		assertTrue(loaded.layers().getAll().size() >= 9, "wave source + pillars + field expected");
		assertTrue(plan.spatialMotifPhrases().size() >= 4, "spatial motif phrases expected");
	}

	@Test
	void sectionRecompilePreservesManualEvents() throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, "ae0-s01-binary.osc");
		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		registerStages(loaded.layers());
		Timeline timeline = loaded.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		assertNotNull(plan);

		long manualBefore = countManual(timeline);
		assertTrue(manualBefore >= 1);
		int climaxSection = 3;
		long climaxBefore = countEventsInSectionWindow(timeline, plan, climaxSection);

		ChoreographyPlanCompiler.compileSection(timeline, plan, 1);

		assertEquals(manualBefore, countManual(timeline), "MANUAL events must survive section recompile");
		assertEquals(climaxBefore, countEventsInSectionWindow(timeline, plan, climaxSection),
			"Climax-section generated events must not be cleared by Development recompile");
	}

	private static double[] probeTimesFor(String file) {
		return switch (file) {
			case "ae0-s01-binary.osc" -> new double[] {0.0, 6.0, 16.0, 22.0, 28.0, 32.0};
			case "ae0-s02-genesis.osc" -> new double[] {0.0, 12.0, 28.0, 48.0, 64.0};
			case "ae0-s03-resonance.osc" -> new double[] {0.0, 8.0, 24.0, 36.0, 48.0};
			default -> new double[] {0.0};
		};
	}

	private static Set<SpatialMotifId> motifIds(ChoreographyPlan plan) {
		Set<SpatialMotifId> patterns = new HashSet<>();
		for (ChoreographyPhrase phrase : plan.choreographyPhrases()) {
			patterns.add(phrase.spatial().resolvedPattern());
		}
		return patterns;
	}

	private static void registerStages(BuildLayerManager layers) {
		if (layers == null || BeatBlock.getContext() == null
			|| BeatBlock.getContext().blockAnimationEngine() == null) {
			return;
		}
		var stageSystem = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		for (BuildLayer layer : layers.getAll()) {
			if (layer != null && layer.getStageObject() != null) {
				stageSystem.register(layer.getStageObject());
			}
		}
	}

	private static boolean hasManualEvent(Timeline timeline) {
		return timeline.getAutoAnimationEvents().stream().anyMatch(event ->
			event.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(event.getParameters().get("eventOrigin"))));
	}

	private static long countManual(Timeline timeline) {
		return timeline.getAutoAnimationEvents().stream()
			.filter(event -> event.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(event.getParameters().get("eventOrigin"))))
			.count();
	}

	private static long countEventsInSectionWindow(Timeline timeline, ChoreographyPlan plan, int sectionIndex) {
		ChoreographyPlan.SectionPlan section = plan.sections().get(sectionIndex);
		return timeline.getAutoAnimationEvents().stream()
			.filter(event -> event.getTimeSeconds() >= section.startSeconds()
				&& event.getTimeSeconds() < section.endSeconds())
			.filter(event -> event.getParameters().get(ChoreographyLayer.PARAM_KEY) != null)
			.count();
	}
}
