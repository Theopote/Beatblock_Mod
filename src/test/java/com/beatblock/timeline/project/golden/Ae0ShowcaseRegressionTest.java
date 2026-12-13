package com.beatblock.timeline.project.golden;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyLayer;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.PhraseCompileTrace;
import com.beatblock.automap.choreography.PhraseCompileTraceStore;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.0 / AE.0.1 Technical Golden structural regression (not aesthetic scoring).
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
		Set<String> manualFingerprintsBefore = manualContentFingerprints(timeline);
		int climaxSection = 3;
		long climaxBefore = countEventsInSectionWindow(timeline, plan, climaxSection);
		Set<String> climaxFingerprintsBefore = sectionContentFingerprints(timeline, plan, climaxSection);

		ChoreographyPlanCompiler.compileSection(timeline, plan, 1);

		assertEquals(manualBefore, countManual(timeline), "MANUAL events must survive section recompile");
		assertEquals(manualFingerprintsBefore, manualContentFingerprints(timeline),
			"MANUAL content fingerprints must be unchanged by section recompile");
		assertEquals(climaxBefore, countEventsInSectionWindow(timeline, plan, climaxSection),
			"Climax-section generated events must not be cleared by Development recompile");
		assertEquals(climaxFingerprintsBefore, sectionContentFingerprints(timeline, plan, climaxSection),
			"Unmodified section content fingerprints must be unchanged");
	}

	@Test
	void binaryAndResonanceHaveCapturedMaterialsAndAudioOnDisk() throws Exception {
		assertFixtureCapturedNonEmpty(Ae0ShowcaseFixtures.binary());
		assertFixtureCapturedNonEmpty(Ae0ShowcaseFixtures.resonance());
		// Also assert committed OSC once resources are regenerated.
		assertCapturedNonEmpty(tempDir, "ae0-s01-binary.osc");
		assertCapturedNonEmpty(tempDir, "ae0-s03-resonance.osc");

		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae0/s01.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae0/s02.wav")));
		assertTrue(Files.isRegularFile(Paths.get("src/test/resources/audio/ae0/s03.wav")));
	}

	@Test
	void genesisRoadsCenterIsUnique() {
		GoldenProjectContext genesis = Ae0ShowcaseFixtures.genesis();
		BuildLayer roads = genesis.layers().getAll().stream()
			.filter(layer -> layer.getId() != null && layer.getId().contains("roads"))
			.findFirst()
			.orElseThrow();
		List<BlockPos> blocks = roads.getStageObject().getBlocks();
		Set<BlockPos> unique = new HashSet<>(blocks);
		assertEquals(unique.size(), blocks.size(), "Roads must not duplicate (0,63,0)");
		assertTrue(unique.contains(new BlockPos(0, 63, 0)));
	}

	@Test
	void emittedTimelineMotifsAndPhraseTraces() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Set<String> binaryEmitted = emittedMotifMarkers(binary.timeline());
		assertTrue(binaryEmitted.contains("WAVE") || binaryEmitted.contains("CASCADE")
				|| binaryEmitted.contains("ALTERNATE"),
			"Binary must emit motif markers on timeline events, got " + binaryEmitted);
		assertTrue(binaryEmitted.contains("WAVE") || binaryEmitted.contains("CASCADE"),
			"Binary expected WAVE/CASCADE emitted, got " + binaryEmitted);

		GoldenProjectContext resonance = Ae0ShowcaseFixtures.resonance();
		registerStages(resonance.layers());
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(resonance.timeline());
		assertNotNull(plan);
		ChoreographyPlanCompiler.SmartAutoMapCompileResult result =
			ChoreographyPlanCompiler.compileAll(
				resonance.timeline(), plan, ChoreographyCompileOptions.smartAutoMap(), resonance.layers());

		Set<String> resonanceEmitted = emittedMotifMarkers(resonance.timeline());
		assertTrue(resonanceEmitted.contains("WAVE"), "Resonance must emit WAVE, got " + resonanceEmitted);
		assertTrue(resonanceEmitted.contains("SWEEP") || resonanceEmitted.contains("CASCADE")
				|| resonanceEmitted.contains("RIPPLE"),
			"Resonance must emit at least one WAVE-family spatial motif, got " + resonanceEmitted);

		List<PhraseCompileTrace> traces = result.phraseTraces();
		if (traces.isEmpty()) {
			traces = PhraseCompileTraceStore.load(resonance.timeline());
		}
		assertFalse(traces.isEmpty(), "compile must produce phrase traces");

		boolean hasAccepted = traces.stream()
			.anyMatch(t -> t.status() == PhraseCompileTrace.Status.ACCEPTED);
		assertTrue(hasAccepted, "expected at least one ACCEPTED phrase trace");

		// Plan spatial motifs that never appear in emitted markers must be explained by traces
		// (BUDGET_REJECTED / CONFLICT_REJECTED / INTENTIONAL_REST) — not silent drops.
		Set<String> plannedSpatial = plan.spatialMotifPhrases().stream()
			.map(p -> p.motifId().name())
			.collect(Collectors.toCollection(LinkedHashSet::new));
		for (String motif : plannedSpatial) {
			boolean emitted = resonanceEmitted.contains(motif);
			boolean tracedReject = traces.stream().anyMatch(t ->
				motif.equalsIgnoreCase(nullToEmpty(t.motifId()))
					&& (t.status() == PhraseCompileTrace.Status.BUDGET_REJECTED
					|| t.status() == PhraseCompileTrace.Status.CONFLICT_REJECTED
					|| t.status() == PhraseCompileTrace.Status.INTENTIONAL_REST));
			boolean tracedAccept = traces.stream().anyMatch(t ->
				motif.equalsIgnoreCase(nullToEmpty(t.motifId()))
					&& t.status() == PhraseCompileTrace.Status.ACCEPTED);
			assertTrue(emitted || tracedReject || tracedAccept,
				"motif " + motif + " missing from timeline without a phrase trace");
		}
	}

	private static void assertFixtureCapturedNonEmpty(GoldenProjectContext context) {
		boolean any = context.layers().getAll().stream()
			.anyMatch(layer -> layer.getCapturedStates() != null && !layer.getCapturedStates().isEmpty());
		assertTrue(any, "fixture must populate non-empty capturedStates");
	}

	private static void assertCapturedNonEmpty(Path tempDir, String oscFile) throws Exception {
		Path source = GoldenProjectRegressionHarness.copyResourceTo(tempDir, oscFile);
		GoldenProjectRegressionHarness.LoadedProject loaded =
			GoldenProjectRegressionHarness.loadProject(source);
		boolean any = loaded.layers().getAll().stream()
			.anyMatch(layer -> layer.getCapturedStates() != null && !layer.getCapturedStates().isEmpty());
		assertTrue(any, oscFile + " must persist non-empty capturedStates");
	}

	private static Set<String> emittedMotifMarkers(Timeline timeline) {
		Set<String> motifs = new TreeSet<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			Object raw = event.getParameters().get("spatialMotifId");
			if (raw != null) {
				String name = String.valueOf(raw).trim().toUpperCase(Locale.ROOT);
				if (!name.isEmpty() && !"NULL".equals(name)) motifs.add(name);
			}
			Object phraseId = event.getParameters().get("choreographyPhraseId");
			if (phraseId != null) {
				String name = String.valueOf(phraseId).trim().toUpperCase(Locale.ROOT);
				if (!name.isEmpty() && !"NULL".equals(name)) motifs.add(name);
			}
		}
		return motifs;
	}

	private static Set<String> manualContentFingerprints(Timeline timeline) {
		Set<String> out = new TreeSet<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event.getEventOrigin() == TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(event.getParameters().get("eventOrigin")))) {
				out.add(contentFingerprint(event));
			}
		}
		return out;
	}

	private static Set<String> sectionContentFingerprints(
		Timeline timeline, ChoreographyPlan plan, int sectionIndex
	) {
		ChoreographyPlan.SectionPlan section = plan.sections().get(sectionIndex);
		Set<String> out = new TreeSet<>();
		for (TimelineAnimationEvent event : timeline.getAutoAnimationEvents()) {
			if (event.getTimeSeconds() < section.startSeconds()
				|| event.getTimeSeconds() >= section.endSeconds()) {
				continue;
			}
			out.add(contentFingerprint(event));
		}
		return out;
	}

	private static String contentFingerprint(TimelineAnimationEvent event) {
		Map<String, Object> params = event.getParameters();
		return String.join("|",
			nullToEmpty(event.getEventId()),
			String.format(Locale.ROOT, "%.6f", event.getTimeSeconds()),
			String.format(Locale.ROOT, "%.6f", event.getDurationSeconds()),
			nullToEmpty(event.getTargetObjectId()),
			String.valueOf(event.getEventOrigin()),
			String.valueOf(params.getOrDefault("animationType", event.getAnimationTypeId())),
			String.valueOf(params.getOrDefault("spatialMotifId", "")),
			String.valueOf(params.getOrDefault("energy", "")),
			String.valueOf(params.getOrDefault("height", "")),
			String.valueOf(params.getOrDefault(ChoreographyLayer.PARAM_KEY, ""))
		);
	}

	private static String nullToEmpty(String value) {
		return value != null ? value : "";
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
