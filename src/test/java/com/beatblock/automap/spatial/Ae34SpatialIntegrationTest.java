package com.beatblock.automap.spatial;

import com.beatblock.BeatBlock;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledStageTarget;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.3.4 P1: Effective Start re-order (BB-419) and shared spatial schedule (BB-420).
 */
@WithBeatBlockContext
class Ae34SpatialIntegrationTest {

	@BeforeEach
	void registerWave() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		List<BlockPos> blocks = List.of(
			new BlockPos(0, 64, 0),
			new BlockPos(2, 64, 0),
			new BlockPos(4, 64, 0),
			new BlockPos(6, 64, 0)
		);
		system.register(StageObjectSystem.fromBlocks("wave4", "Wave4", blocks));
		system.register(StageObjectSystem.fromBlocks("solo", "Solo", List.of(new BlockPos(10, 64, 0))));
	}

	@Test
	void bb419ReordersByEffectiveStartAfterLastAlign() {
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(pulse("A", 3.0, "solo", null));
		timeline.addAutoAnimationEvent(pulse("B", 4.0, "wave4", lastSpan(2.0)));
		timeline.addAutoAnimationEvent(pulse("C", 5.0, "solo", null));

		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
			timeline, BeatBlock.getContext().blockAnimationEngine(), null);
		List<CompiledStageEvent> stages = snap.compiledStageEvents();
		assertEquals(3, stages.size());
		assertEquals("B", stages.get(0).event().getEventId());
		assertEquals("A", stages.get(1).event().getEventId());
		assertEquals("C", stages.get(2).event().getEventId());
		assertTrue(stages.get(0).event().getTimeSeconds() < stages.get(1).event().getTimeSeconds());
		assertEquals(0L, stages.get(0).stableSequence());
		assertEquals(1L, stages.get(1).stableSequence());
		assertEquals(2L, stages.get(2).stableSequence());
	}

	@Test
	void bb420RuntimeConsumesClampedScheduleNotAuthoredSpan() {
		Map<String, Object> params = lastSpan(2.0);
		TimelineAnimationEvent event = pulse("edge", 0.5, "wave4", params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);

		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(timeline, engine, null);
		CompiledStageEvent compiled = snap.compiledStageEvents().getFirst();
		assertNotNull(compiled.spatialSchedule());
		assertTrue(compiled.spatialSchedule().hasPropagation());
		double bakedMax = compiled.spatialSchedule().table().maxDeltaSeconds();
		assertTrue(bakedMax < 2.0 - 1e-6, "span should be shortened at project start");
		assertEquals(0.0, compiled.event().getTimeSeconds(), 1e-6);

		engine.clear();
		engine.scheduleTimelineEvent(
			compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		List<EngineAnimationInstance> instances = engine.getAnimationPlayer().getActiveInstances();
		assertEquals(4, instances.size());
		double minStart = instances.stream().mapToDouble(EngineAnimationInstance::getStartTimeSeconds).min().orElse(-1);
		double maxStart = instances.stream().mapToDouble(EngineAnimationInstance::getStartTimeSeconds).max().orElse(-1);
		assertEquals(0.0, minStart, 1e-6);
		assertEquals(bakedMax, maxStart - minStart, 1e-5);
	}

	@Test
	void bb425MidAlignShrinksToTwiceAvailableStart() {
		// A=0.2 authored start, span=2, MID → allowed maxDelta = 0.4
		Map<String, Object> params = midSpan(2.0);
		TimelineAnimationEvent event = pulse("mid-edge", 0.2, "wave4", params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);

		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(timeline, engine, null);
		CompiledStageEvent compiled = snap.compiledStageEvents().getFirst();
		assertNotNull(compiled.spatialSchedule());
		assertEquals(0.4, compiled.spatialSchedule().table().maxDeltaSeconds(), 1e-5);
		assertEquals(0.0, compiled.event().getTimeSeconds(), 1e-6);
		assertTrue(compiled.spatialSchedule().hasPropagation());

		engine.clear();
		engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		List<EngineAnimationInstance> instances = engine.getAnimationPlayer().getActiveInstances();
		assertEquals(4, instances.size());
		double minStart = instances.stream().mapToDouble(EngineAnimationInstance::getStartTimeSeconds).min().orElse(-1);
		double maxStart = instances.stream().mapToDouble(EngineAnimationInstance::getStartTimeSeconds).max().orElse(-1);
		assertEquals(0.0, minStart, 1e-6);
		assertEquals(0.4, maxStart - minStart, 1e-5);
	}

	@Test
	void bb425ZeroSpanStillUsesCompiledSchedule() {
		Map<String, Object> params = midSpan(2.0);
		// A=0 → MID allows 0 span; schedule must still be consumed (no runtime recompute).
		TimelineAnimationEvent event = pulse("zero-mid", 0.0, "wave4", params);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(event);

		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(timeline, engine, null);
		CompiledStageEvent compiled = snap.compiledStageEvents().getFirst();
		assertNotNull(compiled.spatialSchedule());
		assertEquals(0.0, compiled.spatialSchedule().table().maxDeltaSeconds(), 1e-9);
		assertTrue(compiled.spatialSchedule().hasPropagation(), "zero span is still a valid compiled schedule");

		engine.clear();
		int created = engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		assertEquals(4, created);
		assertEquals(4, engine.getAnimationPlayer().getActiveInstances().size());
	}

	@Test
	void bb426DisplayIntervalKeepsReorderedEventVisibleInViewport() {
		// Authored order A→B→C; B's Effective Start lands before A (LAST + span).
		List<TimelineAnimationEvent> authored = List.of(
			pulse("A", 3.0, "solo", null),
			pulse("B", 4.0, "wave4", lastSpan(2.0)),
			pulse("C", 5.0, "solo", null)
		);
		double vs = 1.5;
		double ve = 2.5;
		boolean sawB = false;
		for (TimelineAnimationEvent e : authored) {
			EffectiveTiming.DisplayInterval interval = EffectiveTiming.displayInterval(e);
			// BB-426: continue (not break) when Effective Start > ve — authored order ≠ effective order.
			if (interval.startSeconds() > ve) continue;
			if (interval.endSeconds() < vs) continue;
			if ("B".equals(e.getEventId())) {
				sawB = true;
			}
		}
		assertTrue(sawB, "B (effective ~2s) must remain visible in 1.5–2.5 viewport");
		assertEquals(2.0, EffectiveTiming.displayInterval(authored.get(1)).startSeconds(), 1e-6);
	}

	@Test
	void bb432ShortMotionKeepsEventIntervalWithoutRetentionFloor() {
		double[] motions = {0.01, 0.02, 0.049, 0.05};
		double span = 0.1;
		for (double motion : motions) {
			double interval = EffectiveTiming.eventIntervalDuration(motion, span);
			assertEquals(motion + span, interval, 1e-9,
				"event interval must be motion+span, not raised to 0.05");
			assertEquals(interval, EffectiveTiming.effectiveDuration(motion, span), 1e-9);

			Map<String, Object> params = new HashMap<>();
			EffectiveTiming.writeInto(params, motion, span, ImpactAlign.FIRST);
			assertEquals(motion, EffectiveTiming.motionDurationOf(params, -1), 1e-9);
			assertEquals(interval, EffectiveTiming.effectiveDurationOf(params, -1), 1e-9);
			assertEquals(Math.max(EffectiveTiming.MIN_EFFECTIVE_MOTION_SECONDS, interval),
				EffectiveTiming.retentionWindowDuration(interval), 1e-9);
		}
	}

	@Test
	void bb432BakeAndDisplayAgreeOnShortPulseAcrossAligns() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		CompiledStageTarget target = new CompiledStageTarget(
			"wave4", "Wave4", system.get("wave4").getBlocks(),
			system.get("wave4").getCenter(), null, 0.0);

		for (ImpactAlign align : ImpactAlign.values()) {
			for (double motion : List.of(0.01, 0.02, 0.049, 0.05)) {
				Map<String, Object> params = new HashMap<>();
				params.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
				params.put("dispatchModel", "BURST");
				params.put("inheritGroupSpatial", false);
				params.put("spatialMode", "SEQUENTIAL");
				params.put("propagationSpanSeconds", 0.1);
				params.put("impactAlign", align.name());
				params.put(EffectiveTiming.KEY_MOTION_DURATION, motion);
				params.put("durationSeconds", motion);
				TimelineAnimationEvent event = new TimelineAnimationEvent(
					"short-" + align + "-" + motion, 2.0, motion, "Pulse", "wave4", 1f, params);

				IntraObjectSpatialBake.BakeResult baked = IntraObjectSpatialBake.bake(event, target);
				assertNotNull(baked.event());
				double bakedDur = baked.event().getDurationSeconds();
				double stored = EffectiveTiming.effectiveDurationOf(baked.event().getParameters(), -1);
				assertEquals(stored, bakedDur, 1e-9);
				assertEquals(
					EffectiveTiming.eventIntervalDuration(
						EffectiveTiming.motionDurationOf(baked.event().getParameters(), motion),
						EffectiveTiming.maxDeltaOf(baked.event().getParameters())),
					bakedDur,
					1e-9
				);
				EffectiveTiming.DisplayInterval display = EffectiveTiming.displayInterval(baked.event());
				assertEquals(bakedDur, display.durationSeconds(), 1e-9);
			}
		}

		// Zero span at t=0: interval equals local motion (no 0.05 inflate).
		Map<String, Object> zeroParams = midSpan(2.0);
		zeroParams.put(EffectiveTiming.KEY_MOTION_DURATION, 0.02);
		zeroParams.put("durationSeconds", 0.02);
		TimelineAnimationEvent zeroEvent = new TimelineAnimationEvent(
			"zero-short", 0.0, 0.02, "Pulse", "wave4", 1f, zeroParams);
		IntraObjectSpatialBake.BakeResult zeroBaked = IntraObjectSpatialBake.bake(zeroEvent, target);
		assertEquals(0.0, zeroBaked.schedule().table().maxDeltaSeconds(), 1e-9);
		assertEquals(0.02, zeroBaked.event().getDurationSeconds(), 1e-9);
		assertEquals(0.02, EffectiveTiming.effectiveDurationOf(zeroBaked.event().getParameters(), -1), 1e-9);
		assertEquals(0.05, EffectiveTiming.retentionWindowDuration(0.02), 1e-9);
	}

	private static Map<String, Object> lastSpan(double span) {
		Map<String, Object> params = new HashMap<>();
		params.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		params.put("dispatchModel", "BURST");
		params.put("inheritGroupSpatial", false);
		params.put("spatialMode", "SEQUENTIAL");
		params.put("propagationSpanSeconds", span);
		params.put("impactAlign", "LAST");
		params.put("durationSeconds", 0.5);
		return params;
	}

	private static Map<String, Object> midSpan(double span) {
		Map<String, Object> params = new HashMap<>();
		params.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		params.put("dispatchModel", "BURST");
		params.put("inheritGroupSpatial", false);
		params.put("spatialMode", "SEQUENTIAL");
		params.put("propagationSpanSeconds", span);
		params.put("impactAlign", "MID");
		params.put("durationSeconds", 0.5);
		return params;
	}

	private static TimelineAnimationEvent pulse(
		String id,
		double time,
		String target,
		Map<String, Object> spatialParams
	) {
		Map<String, Object> params = spatialParams != null ? new HashMap<>(spatialParams) : new HashMap<>();
		params.putIfAbsent("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		params.putIfAbsent("durationSeconds", 0.5);
		return new TimelineAnimationEvent(id, time, 0.5, "Pulse", target, 1f, params);
	}
}
