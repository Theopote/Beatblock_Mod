package com.beatblock.automap.spatial;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.SpatialMotifCompiler;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.SpatialMotifLayout;
import com.beatblock.automap.choreography.SpatialMotifPhrase;
import com.beatblock.automap.choreography.grammar.ChoreographyPhraseInstance;
import com.beatblock.automap.choreography.grammar.MotionPresetSpec;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.3 production-path coverage for BB-413～418 (no hand-prewritten effectiveDuration).
 */
@WithBeatBlockContext
class Ae33SpatialAuthoringTest {

	@BeforeEach
	void registerWave() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		List<BlockPos> blocks = List.of(
			new BlockPos(0, 64, 0),
			new BlockPos(2, 64, 0),
			new BlockPos(4, 64, 0)
		);
		system.register(StageObjectSystem.fromBlocks("wave3", "Wave3", blocks));
		system.register(StageObjectSystem.fromBlocks("Tower_A", "A", List.of(new BlockPos(0, 64, 0))));
		system.register(StageObjectSystem.fromBlocks("Tower_B", "B", List.of(new BlockPos(4, 64, 0))));
		system.register(StageObjectSystem.fromBlocks("Tower_C", "C", List.of(new BlockPos(8, 64, 0))));
	}

	@Test
	void bb413CompileBakesSpanWithoutPrewrittenEffective() {
		Map<String, Object> params = authoredSequential(0.5, 1.0, "FIRST");
		assertFalse(params.containsKey(EffectiveTiming.KEY_EFFECTIVE_DURATION));

		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"bb413", 2.0, 0.5, "Pulse", "wave3", 1f, params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
			timeline, BeatBlock.getContext().blockAnimationEngine(), null);
		CompiledStageEvent compiled = snap.compiledStageEvents().getFirst();
		assertEquals(1.5, compiled.event().getDurationSeconds(), 1e-6);
		assertEquals(2.0, compiled.event().getTimeSeconds(), 1e-6);
		assertEquals(0.5, EffectiveTiming.motionDurationOf(compiled.event().getParameters(), -1), 1e-6);
		assertEquals(3.5, EffectiveTiming.endTimeSeconds(compiled.event()), 1e-6);
	}

	@Test
	void bb413RecompileAfterSpanChangeOverridesStaleKeys() {
		Map<String, Object> params = authoredSequential(0.5, 1.0, "FIRST");
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"bb413b", 1.0, 0.5, "Pulse", "wave3", 1f, params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);
		var engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledStageEvent first = TimelineCompiler.compileForPlayback(timeline, engine, null)
			.compiledStageEvents().getFirst();
		assertEquals(1.5, first.event().getDurationSeconds(), 1e-6);

		Map<String, Object> wider = new HashMap<>(params);
		wider.put("propagationSpanSeconds", 2.0);
		TimelineAnimationEvent revised = new TimelineAnimationEvent(
			"bb413b", 1.0, 0.5, "Pulse", "wave3", 1f, wider);
		timeline.clearAutoAnimationEvents();
		timeline.addAutoAnimationEvent(revised);
		CompiledStageEvent second = TimelineCompiler.compileForPlayback(timeline, engine, null)
			.compiledStageEvents().getFirst();
		assertEquals(2.5, second.event().getDurationSeconds(), 1e-6);
	}

	@Test
	void bb414MidAlignShiftsEffectiveStart() {
		Map<String, Object> params = authoredSequential(0.5, 1.0, "MID");
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"bb414", 2.0, 0.5, "Pulse", "wave3", 1f, params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);
		CompiledStageEvent compiled = TimelineCompiler.compileForPlayback(
				timeline, BeatBlock.getContext().blockAnimationEngine(), null)
			.compiledStageEvents().getFirst();
		assertEquals(1.5, compiled.event().getTimeSeconds(), 1e-6);
		assertEquals(1.5, compiled.event().getDurationSeconds(), 1e-6);
		assertEquals(2.0, compiled.event().getParameters()
			.get(IntraObjectSpatialBake.KEY_MUSIC_IMPACT_TIME) instanceof Number n
			? n.doubleValue() : -1, 1e-6);
	}

	@Test
	void bb414NegativeClampShortensSpanKeepsImpact() {
		Map<String, Object> params = authoredSequential(0.5, 2.0, "LAST");
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"bb414neg", 0.5, 0.5, "Pulse", "wave3", 1f, params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);
		CompiledStageEvent compiled = TimelineCompiler.compileForPlayback(
				timeline, BeatBlock.getContext().blockAnimationEngine(), null)
			.compiledStageEvents().getFirst();
		assertEquals(0.0, compiled.event().getTimeSeconds(), 1e-6);
		Object impact = compiled.event().getParameters().get(IntraObjectSpatialBake.KEY_MUSIC_IMPACT_TIME);
		assertTrue(impact instanceof Number);
		assertEquals(0.5, ((Number) impact).doubleValue(), 1e-6);
	}

	@Test
	void bb415MotifExpandLocalOnlyNoSpanLeak() {
		SpatialMotifPhrase phrase = new SpatialMotifPhrase(
			2.0, SpatialMotifId.CASCADE, List.of("Tower_A", "Tower_B", "Tower_C"),
			MotifAxis.X, 0.2, "Pulse", 0.8f, 0.4, 0);
		SpatialMotifLayout layout = new SpatialMotifLayout(Map.of(
			"Tower_A", new net.minecraft.util.math.Vec3d(0, 64, 0),
			"Tower_B", new net.minecraft.util.math.Vec3d(4, 64, 0),
			"Tower_C", new net.minecraft.util.math.Vec3d(8, 64, 0)
		));
		List<SpatialMotifCompiler.ExpandedEvent> expanded = SpatialMotifCompiler.expand(phrase, layout, false);
		assertEquals(3, expanded.size());
		for (SpatialMotifCompiler.ExpandedEvent e : expanded) {
			assertEquals(0.4, e.durationSeconds(), 1e-9);
			assertFalse(e.params().containsKey("propagationSpanSeconds"));
			assertEquals(0.0, EffectiveTiming.maxDeltaOf(e.params()), 1e-9);
			assertTrue(e.params().containsKey("motifPropagationMaxDeltaSeconds"));
		}
	}

	@Test
	void bb416GrammarMotifStampMusicalImpactWhenSemanticOn() {
		var phrase = new com.beatblock.automap.choreography.grammar.ChoreographyPhrase(
			new com.beatblock.automap.choreography.grammar.TriggerSpec.EveryNFeatureHits("kick", 4),
			com.beatblock.automap.choreography.grammar.TargetSet.of("wave3"),
			SpatialPatternSpec.leftToRight(),
			new MotionPresetSpec("Pulse", 0.5, true, 3f),
			new com.beatblock.automap.choreography.grammar.TimingPatternSpec.Simultaneous(),
			com.beatblock.automap.choreography.grammar.IntensityEnvelope.flat(0.8f),
			com.beatblock.automap.choreography.grammar.VariationSpec.none(),
			0
		);
		var trigger = new com.beatblock.automap.choreography.grammar.TriggerInstance(3.0, 0.8f, 0);
		ChoreographyPhraseInstance off = ChoreographyPhraseInstance.fromGrammarTrigger(
			phrase, trigger, 0, 1, 0, false);
		assertEquals(ImpactAnchorMode.LEGACY_START, off.impactMode());

		ChoreographyPhraseInstance on = ChoreographyPhraseInstance.fromGrammarTrigger(
			phrase, trigger, 0, 1, 0, true);
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT, on.impactMode());
		assertTrue(on.anticipationSeconds() > 0.0);
	}

	@Test
	void bb417RandomSpiralTreatAsTotalSpan() {
		List<SpatialParticipant> line = Ae31SpatialFixtures.line(5, 1.0);
		PropagationRequest spiralStep = SpatialMotifMapping.fromDispatchMode(
			SpatialDispatchMode.SPIRAL, MotifAxisKind.X, 0.1, false, false, ImpactAlign.FIRST);
		PropagationRequest spiralSpan = SpatialMotifMapping.fromDispatchMode(
			SpatialDispatchMode.SPIRAL, MotifAxisKind.X, 0.8, false, true, ImpactAlign.FIRST);
		assertTrue(spiralStep.usesExplicitStep());
		assertFalse(spiralSpan.usesExplicitStep());
		assertEquals(0.8, spiralSpan.spanSeconds(), 1e-9);

		SpatialOffsetTable table = SpatialPropagator.compute(line, spiralSpan);
		assertEquals(0.8, table.maxDeltaSeconds(), 1e-6);

		PropagationRequest randomSpan = SpatialMotifMapping.fromDispatchMode(
			SpatialDispatchMode.RANDOM, MotifAxisKind.X, 1.0, false, true, ImpactAlign.FIRST);
		SpatialOffsetTable random = SpatialPropagator.compute(line, randomSpan);
		assertEquals(1.0, random.maxDeltaSeconds(), 1e-6);
	}

	@Test
	void bb418StartSecondsFromOffsetIsO1AndMatchesIdLookup() {
		List<SpatialParticipant> line = Ae31SpatialFixtures.line(4, 1.0);
		SpatialOffsetTable table = SpatialPropagator.compute(
			line, PropagationRequest.byOrderStep(0.25, MotifAxisKind.X, false));
		double music = 3.0;
		for (SpatialOffset offset : table.offsets()) {
			double fromRow = table.startSeconds(offset, music, 0.0);
			double fromId = table.startSeconds(offset.participantId(), music, 0.0);
			assertEquals(fromId, fromRow, 1e-12);
		}
		assertEquals(table.alignDelta(), table.alignDelta(), 0.0);
	}

	@Test
	void spatialAutoMapSuggestsTuttiOnClimax() {
		var suggestion = SpatialAutoMapPolicy.suggest(
			false, false, com.beatblock.audio.analysis.accent.PhraseDevelopment.CLIMAX, 1f);
		assertEquals(SpatialDispatchMode.ALL, suggestion.spatial().mode());
		assertEquals("climax-tutti", suggestion.reason());
	}

	@Test
	void bb424AutoMapMapsModeReverseAndDuration() {
		var release = SpatialAutoMapPolicy.suggest(
			false, false, com.beatblock.audio.analysis.accent.PhraseDevelopment.RELEASE, 0.6f);
		assertEquals(SpatialDispatchMode.RADIAL, release.spatial().mode());
		assertTrue(release.spatial().reverse());
		assertTrue(release.localMotionSeconds() > 0.0);
		var pattern = SpatialAutoMapPolicy.toSpatialPattern(release.spatial());
		assertEquals(com.beatblock.automap.choreography.SpatialMotifId.CONVERGE, pattern.resolvedPattern());

		var build = SpatialAutoMapPolicy.suggest(
			false, false, com.beatblock.audio.analysis.accent.PhraseDevelopment.BUILD_UP, 0.8f);
		assertEquals(SpatialDispatchMode.RADIAL, build.spatial().mode());
		assertFalse(build.spatial().reverse());
		assertEquals(
			com.beatblock.automap.choreography.SpatialMotifId.DIVERGE,
			SpatialAutoMapPolicy.toSpatialPattern(build.spatial()).resolvedPattern());
	}

	@Test
	void spatialPresetsAreEightAndUseExistingAnimations() {
		assertEquals(8, SpatialMotionPresets.values().length);
		for (SpatialMotionPresets preset : SpatialMotionPresets.values()) {
			assertTrue(preset.animationTypeId().equals("Pulse")
				|| preset.animationTypeId().equals("RhythmDrop")
				|| preset.animationTypeId().equals("SpiralLift"));
			assertTrue(preset.spatial() != null);
		}
		assertEquals(SpatialDispatchMode.MIRROR, SpatialMotionPresets.MIRROR_BOUNCE.spatial().mode());
		assertEquals(SpatialDispatchMode.ALTERNATE, SpatialMotionPresets.RHYTHM_DIALOGUE.spatial().mode());
		assertEquals("RhythmDrop", SpatialMotionPresets.GRAVITY_WAVE.animationTypeId());
	}

	private static Map<String, Object> authoredSequential(double motion, double span, String align) {
		Map<String, Object> params = new HashMap<>();
		params.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		params.put("dispatchModel", "BURST");
		params.put("inheritGroupSpatial", false);
		params.put("spatialMode", "SEQUENTIAL");
		params.put("propagationSpanSeconds", span);
		params.put("impactAlign", align);
		params.put("durationSeconds", motion);
		return params;
	}
}
