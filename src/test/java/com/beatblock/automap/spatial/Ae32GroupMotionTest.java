package com.beatblock.automap.spatial;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.DensityCurve;
import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.PhraseCompileTrace;
import com.beatblock.automap.choreography.PhraseCompileTraceStore;
import com.beatblock.automap.choreography.ReplaceMode;
import com.beatblock.automap.choreography.SpatialMotifCompiler;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.SpatialMotifLayout;
import com.beatblock.automap.choreography.SpatialMotifPhrase;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.IntensityEnvelope;
import com.beatblock.automap.choreography.grammar.MotionPresetSpec;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.automap.choreography.grammar.TimingPatternSpec;
import com.beatblock.automap.choreography.grammar.TriggerSpec;
import com.beatblock.automap.choreography.grammar.VariationSpec;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.editing.AnimationEventFormInput;
import com.beatblock.timeline.editing.AnimationEventPropertiesEditor;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.payload.StageEventPayload;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.2 production-chain coverage: effective timing, span/align, six modes,
 * strict layout, intensity, and minimal SpatialParams authoring.
 */
@WithBeatBlockContext
class Ae32GroupMotionTest {

	@BeforeEach
	void registerTowers() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		for (int i = 0; i < 4; i++) {
			String id = "Tower_" + (char) ('A' + i);
			system.register(StageObjectSystem.fromBlocks(
				id, id, List.of(new BlockPos(i * 4, 64, 0))));
		}
	}

	@Test
	void effectiveDurationBakesIntoSeekWindow() {
		Map<String, Object> params = new HashMap<>();
		EffectiveTiming.writeInto(params, 0.5, 1.0, ImpactAlign.FIRST);
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"e1", 4.0, 0.5, "Pulse", "Tower_A", 1f, params);
		TimelineAnimationEvent baked = EffectiveTiming.bakeEventDuration(event);
		assertEquals(1.5, baked.getDurationSeconds(), 1e-9);
		assertEquals(5.5, EffectiveTiming.endTimeSeconds(baked), 1e-9);
		assertEquals(0.5, EffectiveTiming.motionDurationOf(baked.getParameters(), 0.5), 1e-9);
	}

	@Test
	void impactAlignShiftsStartSeconds() {
		List<SpatialParticipant> line = Ae31SpatialFixtures.line(5, 1.0);
		PropagationRequest first = new PropagationRequest(
			PropagationMode.BY_DISTANCE, PropagationKind.LINEAR, MotifAxisKind.X,
			DistanceMetric.HORIZONTAL, 1.0, -1.0, false, ImpactAlign.FIRST, null, false);
		PropagationRequest mid = new PropagationRequest(
			PropagationMode.BY_DISTANCE, PropagationKind.LINEAR, MotifAxisKind.X,
			DistanceMetric.HORIZONTAL, 1.0, -1.0, false, ImpactAlign.MID, null, false);
		PropagationRequest last = new PropagationRequest(
			PropagationMode.BY_DISTANCE, PropagationKind.LINEAR, MotifAxisKind.X,
			DistanceMetric.HORIZONTAL, 1.0, -1.0, false, ImpactAlign.LAST, null, false);

		SpatialOffsetTable tFirst = SpatialPropagator.compute(line, first);
		SpatialOffsetTable tMid = SpatialPropagator.compute(line, mid);
		SpatialOffsetTable tLast = SpatialPropagator.compute(line, last);

		double music = 2.0;
		assertEquals(2.0, tFirst.startSeconds("L0", music, 0.0), 1e-9);
		assertEquals(1.5, tMid.startSeconds("L0", music, 0.0), 1e-9);
		assertEquals(1.0, tLast.startSeconds("L0", music, 0.0), 1e-9);
		assertEquals(2.0, tLast.startSeconds("L4", music, 0.0), 1e-9);
	}

	@Test
	void sixGroupModesComposeViaPropagator() {
		List<SpatialParticipant> line = Ae31SpatialFixtures.line(6, 1.0);

		SpatialOffsetTable tutti = SpatialPropagator.compute(line,
			new PropagationRequest(PropagationMode.BY_ORDER, PropagationKind.SIMULTANEOUS,
				MotifAxisKind.X, DistanceMetric.HORIZONTAL, 0, 0, false, ImpactAlign.FIRST, null, false));
		assertEquals(0.0, tutti.maxDeltaSeconds(), 1e-9);

		SpatialOffsetTable wave = SpatialPropagator.compute(line,
			PropagationRequest.byOrderStep(0.1, MotifAxisKind.X, false));
		assertEquals(0.5, wave.maxDeltaSeconds(), 1e-9);

		SpatialOffsetTable radial = SpatialPropagator.compute(Ae31SpatialFixtures.ring(8, 4.0),
			PropagationRequest.byDistanceSpan(
				PropagationKind.RADIAL, MotifAxisKind.RADIAL, DistanceMetric.HORIZONTAL, 0.8, false));
		assertEquals(0.0, radial.maxDeltaSeconds(), 1e-6);

		SpatialOffsetTable converge = SpatialPropagator.compute(line,
			PropagationRequest.byDistanceSpan(
				PropagationKind.RADIAL, MotifAxisKind.RADIAL, DistanceMetric.HORIZONTAL, 1.0, true));
		assertTrue(converge.maxDeltaSeconds() > 0.0);

		SpatialOffsetTable mirror = SpatialPropagator.compute(line,
			new PropagationRequest(PropagationMode.BY_ORDER, PropagationKind.MIRROR,
				MotifAxisKind.X, DistanceMetric.HORIZONTAL, 0.5, 0.1, false, ImpactAlign.FIRST, null, false));
		assertEquals(mirror.deltaOf("L0"), mirror.deltaOf("L5"), 1e-9);

		SpatialOffsetTable alternate = SpatialPropagator.compute(line,
			new PropagationRequest(PropagationMode.BY_ORDER, PropagationKind.ALTERNATE,
				MotifAxisKind.X, DistanceMetric.HORIZONTAL, 0.0, 0.2, false, ImpactAlign.FIRST, null, false));
		assertEquals(0.0, alternate.deltaOf("L0"), 1e-9);
		assertEquals(0.2, alternate.deltaOf("L1"), 1e-9);
	}

	@Test
	void convergeXorReverseFlipsDirection() {
		PropagationRequest inward = SpatialMotifMapping.fromMotif(
			SpatialMotifId.CONVERGE, MotifAxis.X, 0.1, false);
		PropagationRequest outward = SpatialMotifMapping.fromMotif(
			SpatialMotifId.CONVERGE, MotifAxis.X, 0.1, true);
		assertTrue(inward.reverse());
		assertFalse(outward.reverse());
	}

	@Test
	void equalRadiusReverseDoesNotShiftSpan() {
		List<SpatialParticipant> ring = Ae31SpatialFixtures.ring(8, 3.0);
		SpatialOffsetTable fwd = SpatialPropagator.compute(ring,
			PropagationRequest.byDistanceSpan(
				PropagationKind.RADIAL, MotifAxisKind.RADIAL, DistanceMetric.HORIZONTAL, 0.5, false));
		SpatialOffsetTable rev = SpatialPropagator.compute(ring,
			PropagationRequest.byDistanceSpan(
				PropagationKind.RADIAL, MotifAxisKind.RADIAL, DistanceMetric.HORIZONTAL, 0.5, true));
		assertEquals(0.0, fwd.maxDeltaSeconds(), 1e-6);
		assertEquals(0.0, rev.maxDeltaSeconds(), 1e-6);
	}

	@Test
	void gridColumnSyncAndIrregularDistance() {
		SpatialOffsetTable grid = SpatialPropagator.compute(
			Ae31SpatialFixtures.grid(10, 10, 1.0),
			PropagationRequest.byOrderStep(0.05, MotifAxisKind.X, false));
		assertEquals(0.0, grid.deltaOf("G0_0"), 1e-9);
		assertEquals(0.0, grid.deltaOf("G0_9"), 1e-9);
		assertEquals(0.45, grid.maxDeltaSeconds(), 1e-9);

		SpatialOffsetTable irregular = SpatialPropagator.compute(
			Ae31SpatialFixtures.irregular(),
			PropagationRequest.byDistanceSpan(
				PropagationKind.LINEAR, MotifAxisKind.X, DistanceMetric.HORIZONTAL, 0.8, false));
		assertEquals(0.5, irregular.deltaOf("I3"), 1e-9);
		assertEquals(0.8, irregular.deltaOf("I4"), 1e-9);
	}

	@Test
	void intraObjectSequentialCreatesPerBlockInstancesWithMotionEnds() {
		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		engine.clear();
		String animId = engine.getAnimationLibrary().getAll().keySet().iterator().next();
		List<BlockPos> blocks = List.of(
			new BlockPos(0, 64, 0),
			new BlockPos(2, 64, 0),
			new BlockPos(4, 64, 0),
			new BlockPos(6, 64, 0)
		);
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("wave", "Wave", blocks));

		Map<String, Object> params = new HashMap<>();
		params.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		params.put("dispatchModel", "BURST");
		params.put("inheritGroupSpatial", false);
		params.put("spatialMode", "SEQUENTIAL");
		params.put("propagationSpanSeconds", 0.9);
		params.put("impactAlign", "FIRST");
		EffectiveTiming.writeInto(params, 0.4, 0.9, ImpactAlign.FIRST);

		TimelineAnimationEvent event = new TimelineAnimationEvent(
			"wave-evt", 1.0, 1.3, animId, "wave", 1f, params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);
		CompiledTimelineSnapshot snapshot = TimelineCompiler.compileForPlayback(timeline, engine, null);
		engine.clear();
		engine.scheduleTimelineEvent(
			snapshot.compiledStageEvents().getFirst(),
			snapshot.referenceBeatTimesSeconds(),
			snapshot.bpm());

		List<EngineAnimationInstance> instances = engine.getAnimationPlayer().getActiveInstances();
		assertEquals(4, instances.size());
		double minStart = instances.stream().mapToDouble(EngineAnimationInstance::getStartTimeSeconds).min().orElse(0);
		double maxStart = instances.stream().mapToDouble(EngineAnimationInstance::getStartTimeSeconds).max().orElse(0);
		assertEquals(0.9, maxStart - minStart, 1e-6);
		for (EngineAnimationInstance inst : instances) {
			assertEquals(0.4, inst.getEndTimeSeconds() - inst.getStartTimeSeconds(), 1e-6);
		}
	}

	@Test
	void spatialIntensityScalesEnergyOnly() {
		assertEquals(1.0f, SpatialIntensity.UNIFORM.scale(1f, 0, 4, 0.0, 1.0), 1e-6f);
		assertEquals(0.65f, SpatialIntensity.LINEAR_FALLOFF.scale(1f, 3, 4, 1.0, 1.0), 1e-6f);
		assertEquals(0.75f, SpatialIntensity.ALTERNATE.scale(1f, 1, 4, 0.0, 1.0), 1e-6f);
	}

	@Test
	void missingAtomicTargetsRejectUnbound() {
		Timeline timeline = Timeline.createDefault();
		timeline.addFeatureEvent("kick", new FeatureEvent(1.0, 0.9f));
		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(new ChoreographyPlan.SectionPlan(0, 16, SectionType.DROP, "drop")),
			List.of(),
			List.of(),
			List.of(),
			List.of(),
			DensityCurve.uniform(1.0),
			List.of(),
			ChoreographyPlan.MusicalStructure.empty(),
			List.of(),
			List.of(new ChoreographyPhrase(
				new TriggerSpec.EveryNFeatureHits("kick", 4),
				TargetSet.of("Missing_A", "Missing_B"),
				SpatialPatternSpec.leftToRight(),
				MotionPresetSpec.bounce(),
				TimingPatternSpec.stagger(0.08),
				IntensityEnvelope.flat(0.8f),
				VariationSpec.none(),
				0
			))
		);
		int written = ChoreographyPlanCompiler.compileAnimationEvents(
			timeline, plan, ReplaceMode.APPEND);
		assertEquals(0, written);
		assertTrue(PhraseCompileTraceStore.load(timeline).stream()
			.anyMatch(t -> t.status() == PhraseCompileTrace.Status.UNBOUND));
	}

	@Test
	void motifExpandWritesLocalTimingOnly() {
		Map<String, Vec3d> centers = Map.of(
			"a", new Vec3d(0, 64, 0),
			"b", new Vec3d(4, 64, 0),
			"c", new Vec3d(8, 64, 0)
		);
		SpatialMotifPhrase phrase = new SpatialMotifPhrase(
			1.0, SpatialMotifId.CASCADE, List.of("a", "b", "c"), MotifAxis.X, 0.2, "pulse", 0.8f, 0.5, 0);
		List<SpatialMotifCompiler.ExpandedEvent> events =
			SpatialMotifCompiler.expand(phrase, new SpatialMotifLayout(centers));
		assertEquals(3, events.size());
		assertEquals(0.5, events.getFirst().durationSeconds(), 1e-9);
		// BB-415: cross-object Motif keeps local motion; group span is diagnostic only.
		assertEquals(0.0, EffectiveTiming.maxDeltaOf(events.getFirst().params()), 1e-9);
		assertEquals(0.5, EffectiveTiming.effectiveDurationOf(events.getFirst().params(), 0.5), 1e-9);
		assertFalse(events.getFirst().params().containsKey("propagationSpanSeconds"));
	}

	@Test
	void authoringFormPersistsSpanReverseAndAlign() {
		AnimationEventFormInput input = new AnimationEventFormInput(
			1.0, 0.5, 1f, 0.2f,
			"ANIMATE", "Pulse", "Tower_A",
			false, "SEQUENTIAL", 0.0,
			false, "NEXT_BEAT", "KEEP", "BEAT_GRID",
			1, 0.5, 0.1,
			false, false, 0.0,
			false, 20, 60, 20,
			8, 48, 0.6, 1.5,
			"", "", true,
			true, 1.2, "MID"
		);
		var result = AnimationEventPropertiesEditor.buildUpdatedSnapshot(
			input, Map.of(), id -> true, blockId -> true);
		assertInstanceOf(AnimationEventPropertiesEditor.Result.Ok.class, result);
		Map<String, Object> params = ((AnimationEventPropertiesEditor.Result.Ok) result).snapshot().parameters();
		StageEventPayload payload = StageEventPayloadCodec.decode(params);
		assertInstanceOf(StageEventPayload.Animate.class, payload);
		SpatialParams spatial = ((StageEventPayload.Animate) payload).spatial();
		assertTrue(spatial.reverse());
		assertEquals(1.2, spatial.propagationSpanSeconds(), 1e-9);
		assertEquals(ImpactAlign.MID, spatial.impactAlign());

		Map<String, Object> roundTrip = StageEventPayloadCodec.encode(payload);
		SpatialParams restored = SpatialParams.fromMap(roundTrip);
		assertTrue(restored.reverse());
		assertEquals(1.2, restored.propagationSpanSeconds(), 1e-9);
		assertEquals(ImpactAlign.MID, restored.impactAlign());
	}
}
