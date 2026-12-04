package com.beatblock.automap.choreography;

import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.IntensityEnvelope;
import com.beatblock.automap.choreography.grammar.MotionPresetSpec;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.automap.choreography.grammar.TimingPatternSpec;
import com.beatblock.automap.choreography.grammar.TriggerSpec;
import com.beatblock.automap.choreography.grammar.VariationSpec;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChoreographyQualityEvaluatorTest {

	@Test
	void emptyPlanProducesSafeZeroedReport() {
		var report = ChoreographyQualityEvaluator.evaluate(ChoreographyPlan.empty(), null);
		assertEquals(0, report.sectionCount());
		assertEquals(0, report.phraseCount());
		assertEquals(1.0, report.whitespaceRatio(), 1e-9);
		assertEquals(0.0, report.consecutiveMotifRepeatRate(), 1e-9);
		assertFalse(report.formatReport().isBlank());
	}

	@Test
	void evaluatesMotifVarietyHeroScarcityEnergyCorrelationAndCameraHolds() {
		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0.0, 10.0, SectionType.INTRO, "Intro"),
			new ChoreographyPlan.SectionPlan(10.0, 20.0, SectionType.VERSE, "Verse"),
			new ChoreographyPlan.SectionPlan(20.0, 30.0, SectionType.CHORUS, "Chorus"),
			new ChoreographyPlan.SectionPlan(30.0, 40.0, SectionType.DROP, "Drop")
		);

		List<ChoreographyPhrase> phrases = List.of(
			phrase(SpatialMotifId.CASCADE, 0, ChoreographyLayer.PHRASE),
			phrase(SpatialMotifId.WAVE, 1, ChoreographyLayer.PHRASE),
			phrase(SpatialMotifId.ALTERNATE, 2, ChoreographyLayer.PHRASE),
			phrase(SpatialMotifId.EXPLODE, 3, ChoreographyLayer.HERO)
		);

		ChoreographyPlan plan = new ChoreographyPlan(
			sections, List.of(), List.of(), List.of(), List.of(),
			DensityCurve.uniform(1.0), List.of(), ChoreographyPlan.MusicalStructure.empty(),
			List.of(), phrases, List.of()
		);

		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(40.0);
		// Sparse in Intro (1), moderate in Verse (3), dense in Chorus (6) & Drop (9)
		timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_AUTO, anim("i1", 2.0));
		for (int i = 0; i < 3; i++) timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_AUTO, anim("v" + i, 11.0 + i * 2.5));
		for (int i = 0; i < 6; i++) timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_AUTO, anim("c" + i, 20.5 + i * 1.4));
		for (int i = 0; i < 9; i++) timeline.addAnimationEvent(Timeline.TRACK_ID_ANIMATION_AUTO, anim("d" + i, 30.2 + i * 1.0));

		var camTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		camTrack.addClip(new Clip("cam1", 0.0, 10.0));
		camTrack.addClip(new Clip("cam2", 10.0, 20.0));
		camTrack.addClip(new Clip("cam3", 20.0, 30.0));
		camTrack.addClip(new Clip("cam4", 30.0, 40.0));

		var report = ChoreographyQualityEvaluator.evaluate(plan, timeline);
		assertEquals(4, report.distinctMotifCount());
		assertEquals(0.0, report.consecutiveMotifRepeatRate(), 1e-9);
		assertEquals(1, report.heroCount());
		assertEquals(0.25, report.heroRatio(), 1e-9);
		assertEquals(1, report.maxHeroesInSingleSection());
		assertTrue(report.energyDensityCorrelation() > 0.9, "expected strong positive correlation, got " + report.energyDensityCorrelation());
		assertEquals(4, report.cameraShotCount());
		assertEquals(10.0, report.minCameraHoldSeconds(), 1e-9);
		assertTrue(report.passes(ChoreographyQualityEvaluator.Thresholds.SHOWCASE_DEFAULT),
			"violations: " + report.violations(ChoreographyQualityEvaluator.Thresholds.SHOWCASE_DEFAULT));
		assertTrue(report.overallScore() >= 80.0, "expected high score, got " + report.overallScore());
	}

	@Test
	void flagsExcessiveRepetitionAndMicroCameraCuts() {
		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0.0, 10.0, SectionType.DROP, "Drop")
		);
		List<ChoreographyPhrase> phrases = List.of(
			phrase(SpatialMotifId.WAVE, 0, ChoreographyLayer.HERO),
			phrase(SpatialMotifId.WAVE, 0, ChoreographyLayer.HERO),
			phrase(SpatialMotifId.WAVE, 0, ChoreographyLayer.HERO)
		);
		List<ChoreographyPlan.CameraPhrase> cams = List.of(
			new ChoreographyPlan.CameraPhrase(0.0, "ORBIT", 0),
			new ChoreographyPlan.CameraPhrase(0.4, "DOLLY", 0)
		);
		ChoreographyPlan plan = new ChoreographyPlan(
			sections, List.of(), List.of(), cams, List.of(),
			DensityCurve.uniform(1.0), List.of(), ChoreographyPlan.MusicalStructure.empty(),
			List.of(), phrases, List.of()
		);

		var report = ChoreographyQualityEvaluator.evaluate(plan, null);
		assertEquals(1.0, report.consecutiveMotifRepeatRate(), 1e-9);
		assertEquals(1.0, report.heroRatio(), 1e-9);
		assertEquals(0.4, report.minCameraHoldSeconds(), 1e-9);
		assertFalse(report.passes(ChoreographyQualityEvaluator.Thresholds.SHOWCASE_DEFAULT));
		assertFalse(report.violations(ChoreographyQualityEvaluator.Thresholds.SHOWCASE_DEFAULT).isEmpty());
	}

	private static ChoreographyPhrase phrase(SpatialMotifId motif, int sectionIndex, ChoreographyLayer layer) {
		return new ChoreographyPhrase(
			new TriggerSpec.OnFeature("low"),
			TargetSet.of("stage-1"),
			SpatialPatternSpec.of(motif, MotifAxis.X),
			MotionPresetSpec.bounce(),
			new TimingPatternSpec.Simultaneous(),
			IntensityEnvelope.flat(0.8f),
			VariationSpec.none(),
			sectionIndex,
			ChoreographyTimingSnap.BEAT,
			layer
		);
	}

	private static TimelineAnimationEvent anim(String id, double time) {
		return new TimelineAnimationEvent(id, time, 0.5, "Pulse", "stage-1", 0.8f, Map.of());
	}
}
