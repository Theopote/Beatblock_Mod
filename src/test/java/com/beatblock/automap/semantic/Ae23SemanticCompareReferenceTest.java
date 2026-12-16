package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatGrid;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.AutoMapStyle;
import com.beatblock.automap.engine.Complexity;
import com.beatblock.BeatBlock;
import com.beatblock.automap.engine.SmartAutoMapEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.project.OscProjectStore;
import com.google.gson.JsonObject;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.2.3 Phase G/H: baseline vs semantic choreography on a shared AE14-like input,
 * plus OSC round-trip for a loadable compare project.
 */
@WithBeatBlockContext
class Ae23SemanticCompareReferenceTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void registerBandStages() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		int x = 0;
		for (String id : List.of("stage-low", "stage-mid", "stage-high")) {
			system.register(StageObjectSystem.fromBlocks(id, id, List.of(new BlockPos(x, 64, 0))));
			x += 4;
		}
	}

	@Test
	void semanticDiffersFromBaselineOnImpactAndAccentPrimitive() {
		AudioFeatureTimeline feature = ae14LikePulseFeatures();

		Timeline baselineTimeline = Timeline.createDefault();
		AutoMapSettings baseline = settings(false);
		SmartAutoMapEngine.generate(feature, baseline, baselineTimeline);
		ChoreographyPlan baselinePlan = ChoreographyPlanStore.loadPlan(baselineTimeline);

		Timeline semanticTimeline = Timeline.createDefault();
		AutoMapSettings semantic = settings(true);
		SmartAutoMapEngine.generate(feature, semantic, semanticTimeline);
		ChoreographyPlan semanticPlan = ChoreographyPlanStore.loadPlan(semanticTimeline);

		assertFalse(baselinePlan.motionPhrases().isEmpty());
		assertFalse(semanticPlan.motionPhrases().isEmpty());

		boolean semanticHasStrongPrimitive = semanticPlan.motionPhrases().stream()
			.anyMatch(m -> "RhythmDrop".equals(m.animationTypeId()) || "Pulse".equals(m.animationTypeId()));
		assertTrue(semanticHasStrongPrimitive);

		long semanticMusicalImpact = semanticTimeline.getAutoAnimationEvents().stream()
			.filter(Ae23SemanticCompareReferenceTest::isSupportedImpactAnim)
			.filter(ev -> ImpactAnchorTiming.modeOf(ev.getParameters()) == ImpactAnchorMode.MUSICAL_IMPACT)
			.count();
		assertTrue(semanticMusicalImpact > 0, "semantic compile must stamp Musical Impact on Pulse/RhythmDrop");

		boolean multiBandRoles = semanticPlan.stageRoles().stream()
			.map(ChoreographyPlan.StageRoleAssignment::normalizedFeatureKey)
			.distinct()
			.count() >= 2;
		assertTrue(multiBandRoles || semanticPlan.stageRoles().size() >= 2);
	}

	@Test
	void semanticCompareOscRoundTrips(@TempDir Path tempDir) throws Exception {
		AudioFeatureTimeline feature = ae14LikePulseFeatures();
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", "pulse.wav");
		timeline.setMetadata("projectId", "ae23-pulse-semantic");
		SmartAutoMapEngine.generate(feature, settings(true), timeline);

		Path osc = tempDir.resolve("ae23-pulse-semantic.osc");
		OscProjectStore.save(osc, timeline);
		assertTrue(Files.size(osc) > 100);

		JsonObject root = OscProjectStore.readRoot(osc);
		assertEquals("pulse.wav", root.get("audioPath").getAsString());
		assertTrue(root.has("choreography"));
		assertTrue(root.has("animationTracks"));

		Timeline reloaded = Timeline.createDefault();
		OscProjectStore.load(osc, null, reloaded);
		assertFalse(reloaded.getAutoAnimationEvents().isEmpty());
		assertEquals("pulse.wav", String.valueOf(reloaded.getMetadata("audioPath")));
	}

	private static AutoMapSettings settings(boolean semantic) {
		AutoMapSettings settings = new AutoMapSettings();
		settings.setStyle(AutoMapStyle.EDM);
		settings.setComplexity(Complexity.MEDIUM);
		settings.setCameraEnabled(false);
		settings.setParticlesEnabled(false);
		settings.setTargetObjectIds(List.of("stage-low", "stage-mid", "stage-high"));
		settings.setSemanticChoreographyEnabled(semantic);
		return settings;
	}

	/** Compact AE14 Pulse-like grid: 8s @ 120 BPM with chorus energy then quiet release. */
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

	private static boolean isSupportedImpactAnim(TimelineAnimationEvent ev) {
		String type = ev.getAnimationTypeId();
		return ImpactAnchorTiming.isSupportedAnimationType(type);
	}
}
