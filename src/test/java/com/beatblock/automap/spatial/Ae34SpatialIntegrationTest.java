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
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
