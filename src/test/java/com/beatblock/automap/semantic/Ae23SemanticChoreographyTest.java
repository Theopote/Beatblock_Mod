package com.beatblock.automap.semantic;

import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.BeatGrid;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.accent.CallResponseCandidate;
import com.beatblock.audio.analysis.accent.MusicalAccentAnalyzer;
import com.beatblock.audio.analysis.accent.MusicalAccentEvent;
import com.beatblock.audio.analysis.accent.MusicalAccentLabel;
import com.beatblock.audio.analysis.accent.PhraseDevelopment;
import com.beatblock.audio.analysis.structure.BarGridBuilder;
import com.beatblock.audio.analysis.structure.MusicStructure;
import com.beatblock.automap.AutoMapConfig;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanBuilder;
import com.beatblock.automap.choreography.ChoreographyStructureMerger;
import com.beatblock.automap.choreography.SectionPlanSource;
import com.beatblock.automap.engine.AutoMapStyle;
import com.beatblock.automap.engine.RhythmEvent;
import com.beatblock.automap.engine.RhythmType;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.automap.engine.StructuralSection;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.2.3: semantic motion, impact precision, merger identity, REST blank.
 */
@WithBeatBlockContext
class Ae23SemanticChoreographyTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void strongAccentPrefersRhythmDropOnLowBand() {
		ChoreographyPlan.MusicalStructure musical = musicalWithAccent(0.0, MusicalAccentLabel.DOWNBEAT, MusicalAccentLabel.ACCENT);
		SemanticMotionDecision decision = SemanticMotionPolicy.decide(
			0.0, "low", 0.8f, musical, true);
		assertEquals("RhythmDrop", decision.animationTypeId());
		assertFalse(decision.skipMotion());
		assertTrue(decision.anticipationSeconds() > 0.2);
	}

	@Test
	void restPhraseSkipsMotion() {
		ChoreographyPlan.MusicalStructure musical = new ChoreographyPlan.MusicalStructure(
			List.of(),
			List.of(new ChoreographyPlan.MusicalPhrasePlan(
				0, 2, 0, 0, 0.1, -1, PhraseDevelopment.REST)),
			List.of(),
			List.of(0.0, 0.5, 1.0, 1.5),
			List.of(),
			List.of()
		);
		SemanticMotionDecision decision = SemanticMotionPolicy.decide(0.5, "low", 0.4f, musical, true);
		assertTrue(decision.skipMotion());
	}

	@Test
	void onsetWithoutBeatGridIsNotMusicalBeat() {
		MusicStructure structure = new MusicStructure(
			2.0,
			List.of(),
			List.of(),
			List.of(),
			List.of(new StructuralSection(0, 2, SectionType.VERSE))
		);
		List<EnergyFrame> frames = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			frames.add(new EnergyFrame(i * 0.1, 0.4f));
		}
		AudioFeatureTimeline timeline = new AudioFeatureTimeline(
			2.0,
			List.of(new com.beatblock.audio.analysis.DetectedBeat(0.5, 0.9f)),
			frames,
			List.of(),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);
		List<MusicalAccentEvent> accents = MusicalAccentAnalyzer.analyze(structure, timeline);
		assertTrue(accents.stream().noneMatch(a -> a.has(MusicalAccentLabel.NORMAL_BEAT)));
		assertTrue(accents.stream().noneMatch(a -> a.has(MusicalAccentLabel.DOWNBEAT)));
	}

	@Test
	void mergerRemapsCallResponseAfterReindex() {
		ChoreographyPlan.MusicalStructure existing = new ChoreographyPlan.MusicalStructure(
			List.of(),
			List.of(
				new ChoreographyPlan.MusicalPhrasePlan(0, 2, 0, 0, 0.2, -1, PhraseDevelopment.STEADY),
				new ChoreographyPlan.MusicalPhrasePlan(2, 4, 1, 0, 0.8, 0, PhraseDevelopment.STEADY)
			),
			List.of(),
			List.of(),
			List.of(),
			List.of(new CallResponseCandidate(0, 1, 0.7, "test"))
		);
		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0, 4, SectionType.VERSE, "v", 1.0, SectionPlanSource.LOCKED)
		);
		ChoreographyPlan existingPlan = new ChoreographyPlan(
			sections, List.of(), List.of(), List.of(), List.of(),
			com.beatblock.automap.choreography.DensityCurve.uniform(1.0), List.of(), existing, List.of(), List.of()
		);
		ChoreographyPlan.MusicalStructure analyzedMusic = new ChoreographyPlan.MusicalStructure(
			List.of(),
			List.of(
				new ChoreographyPlan.MusicalPhrasePlan(0, 2, 0, 0, 0.2, -1, PhraseDevelopment.STEADY),
				new ChoreographyPlan.MusicalPhrasePlan(2, 4, 1, 0, 0.75, 0, PhraseDevelopment.BUILD_UP),
				new ChoreographyPlan.MusicalPhrasePlan(4, 6, 2, 0, 0.1, -1, PhraseDevelopment.STEADY)
			),
			List.of(),
			List.of(),
			List.of(),
			List.of(new CallResponseCandidate(0, 1, 0.8, "analyzed"))
		);
		ChoreographyPlan analyzed = new ChoreographyPlan(
			List.of(new ChoreographyPlan.SectionPlan(0, 6, SectionType.VERSE, "a", 1.0, SectionPlanSource.ANALYZED)),
			List.of(), List.of(), List.of(), List.of(),
			com.beatblock.automap.choreography.DensityCurve.uniform(1.0), List.of(), analyzedMusic, List.of(), List.of()
		);
		ChoreographyPlan merged = ChoreographyStructureMerger.merge(existingPlan, analyzed);
		assertFalse(merged.musicalStructure().callResponseCandidates().isEmpty());
		CallResponseCandidate c = merged.musicalStructure().callResponseCandidates().getFirst();
		assertEquals(0, c.callPhraseIndex());
		assertEquals(1, c.responsePhraseIndex());
	}

	@Test
	void planBuilderSemanticProducesRhythmDropAndSkipsRest() {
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
		List<RhythmEvent> events = List.of(
			new RhythmEvent(0.0, RhythmType.KICK, 0.9f),
			new RhythmEvent(2.5, RhythmType.KICK, 0.2f)
		);
		ChoreographyPlan plan = ChoreographyPlanBuilder.fromMusicStructure(
			structure, events, null, null, AutoMapStyle.EDM, AutoMapConfig.createDefault(), timeline, true);
		assertTrue(plan.motionPhrases().stream().anyMatch(m -> "RhythmDrop".equals(m.animationTypeId())
			|| "Pulse".equals(m.animationTypeId())));
		assertTrue(plan.musicalStructure().phrases().stream()
			.anyMatch(p -> p.development() == PhraseDevelopment.REST));
		assertTrue(
			plan.motionPhrases().stream().noneMatch(m -> m.timeSeconds() >= 2.0),
			"REST phrase (low energy BREAK) must leave accent motion blank");
	}

	@Test
	void impactWriteProducesMusicalMode() {
		Map<String, Object> params = new java.util.HashMap<>();
		ImpactAnchorTiming.writeInto(params, "RhythmDrop", 0.95, ImpactAnchorMode.MUSICAL_IMPACT, 0.50);
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT, ImpactAnchorTiming.modeOf(params));
		assertEquals(0.50, ImpactAnchorTiming.normalizedOffsetSeconds(params, 0.95), 1e-6);
	}

	@Test
	void multiBandDefaultsDiffer() {
		assertEquals("RhythmDrop", MultiBandRoleSupport.defaultAnimationForBand("low"));
		assertEquals("Pulse", MultiBandRoleSupport.defaultAnimationForBand("high"));
	}

	private static ChoreographyPlan.MusicalStructure musicalWithAccent(
		double time,
		MusicalAccentLabel... labels
	) {
		EnumSet<MusicalAccentLabel> set = EnumSet.noneOf(MusicalAccentLabel.class);
		set.addAll(List.of(labels));
		return new ChoreographyPlan.MusicalStructure(
			List.of(),
			List.of(new ChoreographyPlan.MusicalPhrasePlan(
				0, 4, 0, 0, 0.2, -1, PhraseDevelopment.CLIMAX)),
			List.of(),
			List.of(time),
			List.of(new MusicalAccentEvent(time, set, 0.9, "test", 0.9)),
			List.of()
		);
	}
}
