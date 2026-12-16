package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatGrid;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.audio.analysis.structure.BarGridBuilder;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.choreography.ChoreographyLayer;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanBuilder;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.AutoMapStyle;
import com.beatblock.automap.engine.Complexity;
import com.beatblock.automap.engine.RhythmEvent;
import com.beatblock.automap.engine.RhythmType;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.BeatBlock;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.automap.engine.StructuralSection;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.project.OscProjectStore;
import com.beatblock.timeline.project.golden.Ae14ArtisticReferenceFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.2.4: production SmartAutoMap path — single decide, toggle, energy, PulseStyle, REST, bindings.
 */
@WithBeatBlockContext
class Ae24IntegrationValidationTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void registerSemanticStages() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		int x = 0;
		for (String id : List.of(
			"SoftCube", "PunchCube", "ElasticCube",
			"Bass_0", "Treble_0", "TuttiSlab"
		)) {
			system.register(StageObjectSystem.fromBlocks(id, id, List.of(new BlockPos(x, 64, 0))));
			x += 4;
		}
	}

	@Test
	void baselineToggleWritesNoMusicalImpact() {
		AudioFeatureTimeline feature = ae14LikePulseFeatures();
		Timeline timeline = Timeline.createDefault();
		SmartAutoMapEngine.generate(feature, settings(false, List.of("SoftCube", "PunchCube", "ElasticCube")), timeline);

		long musical = timeline.getAutoAnimationEvents().stream()
			.filter(ev -> ImpactAnchorTiming.isSupportedAnimationType(ev.getAnimationTypeId()))
			.filter(ev -> ImpactAnchorTiming.modeOf(ev.getParameters()) == ImpactAnchorMode.MUSICAL_IMPACT)
			.count();
		assertEquals(0, musical, "semantic OFF must not stamp MUSICAL_IMPACT");
	}

	@Test
	void semanticToggleOffsetsImpactAndWritesPulseStyle() {
		AudioFeatureTimeline feature = ae14LikePulseFeatures();
		Timeline timeline = Timeline.createDefault();
		SmartAutoMapEngine.generate(feature, settings(true, List.of("SoftCube", "PunchCube", "ElasticCube")), timeline);
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);

		assertTrue(plan.motionPhrases().stream().anyMatch(ChoreographyPlan.MotionPhrase::usesMusicalImpact));

		List<TimelineAnimationEvent> musical = timeline.getAutoAnimationEvents().stream()
			.filter(ev -> ImpactAnchorTiming.isSupportedAnimationType(ev.getAnimationTypeId()))
			.filter(ev -> ImpactAnchorTiming.modeOf(ev.getParameters()) == ImpactAnchorMode.MUSICAL_IMPACT)
			.toList();
		assertFalse(musical.isEmpty(), "semantic ON must stamp MUSICAL_IMPACT");

		boolean offsetOk = musical.stream().anyMatch(ev -> {
			double offset = ImpactAnchorTiming.normalizedOffsetSeconds(
				ev.getParameters(), ev.getDurationSeconds());
			return offset > 0.05;
		});
		assertTrue(offsetOk, "Musical Impact must back-date start (anticipation > 0)");

		boolean pulseStyle = timeline.getAutoAnimationEvents().stream()
			.filter(ev -> "Pulse".equalsIgnoreCase(ev.getAnimationTypeId()))
			.anyMatch(ev -> ev.getParameters() != null && ev.getParameters().containsKey(PulseMotionStyle.KEY));
		assertTrue(pulseStyle, "Pulse events must carry pulseMotionStyle when semantic ON");
	}

	@Test
	void semanticEnergyCanWeakenBelowEventEnergy() {
		ChoreographyPlan.MusicalStructure musical = new ChoreographyPlan.MusicalStructure(
			List.of(),
			List.of(new ChoreographyPlan.MusicalPhrasePlan(
				0, 4, 0, 0, 0.1, -1, PhraseDevelopment.RELEASE)),
			List.of(),
			List.of(),
			List.of(),
			List.of()
		);
		SemanticMotionDecision decision = SemanticMotionPolicy.decide(1.0, "high", 0.9f, musical, true);
		assertTrue(decision.energyScale() < 0.9f,
			"RELEASE must allow energyScale below original event energy (no Math.max)");
	}

	@Test
	void restSectionSkipsPhraseAndHeroLayers() {
		// Beats only in the loud half so the quiet phrase has low accent density → REST.
		List<Double> beats = List.of(0.0, 0.5, 1.0, 1.5);
		BeatGrid grid = BeatGrid.fromMusicalBeats(120f, 4.0, beats);
		MusicStructure structure = new MusicStructure(
			4.0,
			beats,
			BarGridBuilder.build(grid, 2.0),
			List.of(
				new MusicStructure.PhraseSpan(0.0, 2.0, 0, 0.2, -1),
				new MusicStructure.PhraseSpan(2.0, 4.0, 1, 0.1, -1)
			),
			List.of(
				new StructuralSection(0.0, 2.0, SectionType.CHORUS),
				new StructuralSection(2.0, 4.0, SectionType.BREAK)
			)
		);
		List<EnergyFrame> frames = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			frames.add(new EnergyFrame(i * 0.1, i < 20 ? 0.8f : 0.05f));
		}
		AudioFeatureTimeline timeline = new AudioFeatureTimeline(
			4.0, List.of(), frames, List.of(),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0], 120f, grid
		);
		AutoMapConfig config = AutoMapConfig.builder()
			.minGapSeconds(0.08)
			.defaultHeightMultiplier(1.5f)
			.rule(new com.beatblock.automap.AutoMapRule("low", 0.15f, "pulse", 0.35, true, 1.5f, 0.12, "Bass_0", null))
			.rule(new com.beatblock.automap.AutoMapRule("mid", 0.2f, "pulse", 0.3, true, 1.25f, 0.08, "Treble_0", null))
			.rule(new com.beatblock.automap.AutoMapRule("high", 0.15f, "pulse", 0.25, false, 1f, 0.04, "TuttiSlab", null))
			.targetForFeature("low", "Bass_0")
			.targetForFeature("mid", "Treble_0")
			.targetForFeature("high", "TuttiSlab")
			.build();
		ChoreographyPlan plan = ChoreographyPlanBuilder.fromMusicStructure(
			structure,
			List.of(new RhythmEvent(0.0, RhythmType.KICK, 0.9f)),
			null,
			null,
			AutoMapStyle.EDM,
			config,
			timeline,
			true
		);
		assertTrue(plan.musicalStructure().phrases().stream()
			.anyMatch(p -> p.development() == PhraseDevelopment.REST));

		for (var section : plan.sections()) {
			boolean overlapsRest = plan.musicalStructure().phrases().stream()
				.filter(p -> p.development() == PhraseDevelopment.REST)
				.anyMatch(p -> p.startSeconds() < section.endSeconds()
					&& section.startSeconds() < p.endSeconds());
			if (!overlapsRest) continue;
			assertTrue(
				plan.choreographyPhrases().stream().noneMatch(p ->
					p.sectionIndex() == plan.sections().indexOf(section)
						&& (p.layer() == ChoreographyLayer.PHRASE || p.layer() == ChoreographyLayer.HERO)),
				"REST-overlapping section must not get auto PHRASE/Hero");
		}
	}

	@Test
	void ae14PulseFixtureTargetsBindWithoutFabrication() {
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.pulse();
		List<String> targets = Ae23SemanticCompareResourceWriterTest.resolveAe14StageTargets(
			"pulse", ctx.layers());
		assertEquals(List.of("SoftCube", "PunchCube", "ElasticCube"), targets);

		Set<String> stageIds = stageIds(ctx.layers());
		assertTrue(stageIds.containsAll(targets));
		assertFalse(targets.contains("Ground"));
		assertFalse(targets.contains("stage-low"));
	}

	@Test
	void portableAe23PacksBindRealStageTargetsWhenPresent() throws Exception {
		Path portable = Paths.get("src/test/resources/portable/ae23/AE23-Pulse-Semantic/pulse-semantic.osc");
		if (!Files.isRegularFile(portable)) {
			return;
		}
		GoldenProjectContext ctx = Ae14ArtisticReferenceFixtures.pulse();
		Timeline timeline = Timeline.createDefault();
		OscProjectStore.load(portable, ctx.layers(), timeline);

		Set<String> stageIds = stageIds(ctx.layers());
		List<TimelineAnimationEvent> events = timeline.getAutoAnimationEvents();
		if (events.isEmpty()) return;
		long unboundFake = events.stream()
			.map(TimelineAnimationEvent::getTargetObjectId)
			.filter(id -> id != null && !id.isBlank())
			.filter(id -> id.startsWith("stage-"))
			.count();
		if (unboundFake == 0) {
			assertTrue(events.stream()
				.map(TimelineAnimationEvent::getTargetObjectId)
				.filter(id -> id != null && !id.isBlank())
				.allMatch(stageIds::contains));
		}
	}

	private static Set<String> stageIds(BuildLayerManager layers) {
		Set<String> ids = new HashSet<>();
		for (var layer : layers.getAll()) {
			if (layer != null && layer.getStageObjectId() != null) {
				ids.add(layer.getStageObjectId());
			}
		}
		return ids;
	}

	private static AutoMapSettings settings(boolean semantic, List<String> targets) {
		AutoMapSettings settings = new AutoMapSettings();
		settings.setStyle(AutoMapStyle.EDM);
		settings.setComplexity(Complexity.MEDIUM);
		settings.setCameraEnabled(false);
		settings.setParticlesEnabled(false);
		settings.setTargetObjectIds(targets);
		settings.setSemanticChoreographyEnabled(semantic);
		return settings;
	}

	private static AudioFeatureTimeline ae14LikePulseFeatures() {
		double duration = 8.0;
		List<Double> beats = new ArrayList<>();
		List<DetectedBeat> detected = new ArrayList<>();
		for (int i = 0; i <= 16; i++) {
			double t = i * 0.5;
			beats.add(t);
			detected.add(new DetectedBeat(t, i % 4 == 0 ? 0.95f : 0.6f));
		}
		List<EnergyFrame> energy = new ArrayList<>();
		List<FrequencyBands> bands = new ArrayList<>();
		for (int i = 0; i < 80; i++) {
			double t = i * 0.1;
			float e = t < 4.0 ? 0.75f : 0.08f;
			energy.add(new EnergyFrame(t, e));
			float low = t < 4.0 ? 0.8f : 0.05f;
			float mid = t < 4.0 ? 0.35f : 0.04f;
			float high = t < 4.0 ? 0.25f : 0.03f;
			bands.add(new FrequencyBands(t, low, mid, high));
		}
		return new AudioFeatureTimeline(
			duration,
			detected,
			energy,
			bands,
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			BeatGrid.fromMusicalBeats(120f, duration, beats)
		);
	}
}
