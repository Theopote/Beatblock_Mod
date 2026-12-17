package com.beatblock.automap.spatial;

import com.beatblock.BeatBlock;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.SeekMode;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;


/**
 * AE.3.4 Phase K: Timeline → Compiler → PlaybackEngine → BlockAnimationEngine chain.
 */
@WithBeatBlockContext
class Ae34ProductionChainTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void registerLine() {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			blocks.add(new BlockPos(i * 2, 64, 0));
		}
		system.register(StageObjectSystem.fromBlocks("line8", "Line8", blocks));
	}

	@Test
	void multiEventReorderSeekAndRuntimeSchedule() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(12.0);
		timeline.addAutoAnimationEvent(pulse("A", 3.0, "line8", null));
		timeline.addAutoAnimationEvent(pulse("B", 4.0, "line8", lastSpan(2.0)));
		timeline.addAutoAnimationEvent(pulse("C", 5.0, "line8", null));

		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(timeline, engine, null);
		List<CompiledStageEvent> stages = snap.compiledStageEvents();
		assertEquals("B", stages.get(0).event().getEventId());
		assertEquals("A", stages.get(1).event().getEventId());
		assertEquals("C", stages.get(2).event().getEventId());

		PlaybackEngine playback = new PlaybackEngine();
		playback.load(snap);
		AtomicInteger fired = new AtomicInteger();
		playback.seek(2.5, SeekMode.RECONSTRUCT_STATE, (compiled, event) -> fired.incrementAndGet(), null);
		assertTrue(fired.get() >= 1, "seek should replay due stage events");

		playback.advance(4.5, (compiled, event) -> {
			engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		}, null);
		assertTrue(playback.scheduledStageCount() >= 2);

		List<EngineAnimationInstance> instances = engine.getAnimationPlayer().getActiveInstances();
		assertFalse(instances.isEmpty());
	}

	@Test
	void t0ClampProducesSharedSchedule() {
		Map<String, Object> params = lastSpan(2.5);
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(pulse("edge", 0.4, "line8", params));
		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(timeline, engine, null);
		CompiledStageEvent compiled = snap.compiledStageEvents().getFirst();
		assertNotNull(compiled.spatialSchedule());
		assertTrue(compiled.spatialSchedule().hasPropagation());
		assertEquals(0.0, compiled.event().getTimeSeconds(), 1e-6);

		engine.clear();
		engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		List<EngineAnimationInstance> instances = engine.getAnimationPlayer().getActiveInstances();
		assertEquals(8, instances.size());
	}

	@Test
	void architecturalFieldFixtureCompilesMirror() {
		GoldenProjectContext ctx = Ae34SpatialReferenceFixtures.architecturalField();
		registerStages(ctx.layers());
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
			ctx.timeline(), BeatBlock.getContext().blockAnimationEngine(), null);
		assertFalse(snap.compiledStageEvents().isEmpty());
		boolean mirror = false;
		for (CompiledStageEvent stage : snap.compiledStageEvents()) {
			SpatialParams spatial = SpatialParams.fromMap(stage.event().getParameters());
			if (spatial.mode() == SpatialDispatchMode.MIRROR) {
				mirror = true;
				assertNotNull(stage.spatialSchedule());
			}
		}
		assertTrue(mirror);
	}

	@Test
	void perfCompileScheduleInstanceCountsScale() {
		int[] sizes = {100, 1000};
		for (int n : sizes) {
			List<BlockPos> blocks = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				blocks.add(new BlockPos(i % 50, 64, i / 50));
			}
			var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
			system.clear();
			system.register(StageObjectSystem.fromBlocks("perf" + n, "Perf" + n, blocks));

			Timeline timeline = Timeline.createDefault();
			timeline.addAutoAnimationEvent(pulse("p" + n, 1.0, "perf" + n, firstSpan(1.5)));
			long t0 = System.nanoTime();
			CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
				timeline, BeatBlock.getContext().blockAnimationEngine(), null);
			long compileNs = System.nanoTime() - t0;
			CompiledStageEvent stage = snap.compiledStageEvents().getFirst();
			assertNotNull(stage.spatialSchedule());
			assertTrue(stage.spatialSchedule().table().offsets().size() >= Math.min(n, 2));

			BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
			engine.clear();
			t0 = System.nanoTime();
			engine.scheduleTimelineEvent(stage, snap.referenceBeatTimesSeconds(), snap.bpm());
			long scheduleNs = System.nanoTime() - t0;
			int instances = engine.getAnimationPlayer().getActiveInstances().size();
			assertEquals(n, instances, "exact instance count for n=" + n);
			assertTrue(compileNs < 2_000_000_000L, "compile too slow for n=" + n + ": " + compileNs);
			assertTrue(scheduleNs < 2_000_000_000L, "schedule too slow for n=" + n + ": " + scheduleNs);

			// BB-445: layered JVM evidence — empty seek = index/traversal only (not full reconstruct).
			PlaybackEngine playback = new PlaybackEngine();
			playback.load(snap);
			t0 = System.nanoTime();
			playback.seek(0.5, SeekMode.RECONSTRUCT_STATE, (c, e) -> { }, null);
			long seekIndexNs = System.nanoTime() - t0;

			engine.clear();
			playback = new PlaybackEngine();
			playback.load(snap);
			// Event authored at t=1.0 — seek past start so reconstruct schedules instances.
			t0 = System.nanoTime();
			playback.seek(1.25, SeekMode.RECONSTRUCT_STATE, (compiled, event) -> {
				engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
			}, null);
			long seekReconstructNs = System.nanoTime() - t0;
			assertTrue(engine.getAnimationPlayer().getActiveInstances().size() >= 1,
				"reconstruct seek must schedule instances for n=" + n);

			t0 = System.nanoTime();
			engine.clear();
			long clearNs = System.nanoTime() - t0;
			assertEquals(0, engine.getAnimationPlayer().getActiveInstances().size());
			System.out.printf(
				"BB-445 JVM n=%d compileMs=%.2f scheduleMs=%.2f seekIndexMs=%.2f seekReconstructMs=%.2f clearMs=%.2f (Minecraft FPS NOT_EXECUTED)%n",
				n, compileNs / 1e6, scheduleNs / 1e6, seekIndexNs / 1e6, seekReconstructNs / 1e6, clearNs / 1e6);
			assertTrue(seekIndexNs < 2_000_000_000L, "seek index too slow for n=" + n);
			assertTrue(seekReconstructNs < 2_000_000_000L, "seek reconstruct too slow for n=" + n);
		}
	}

	@Test
	void bb427AlternateUsesFullAuthoredSpanBetweenWaves() {
		List<BlockPos> blocks = new ArrayList<>();
		for (int x = 0; x < 12; x++) {
			blocks.add(new BlockPos(x, 64, 0));
		}
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		system.register(StageObjectSystem.fromBlocks("facade12", "Facade12", blocks));

		Map<String, Object> spatial = new HashMap<>();
		spatial.put("spatialMode", "ALTERNATE");
		spatial.put("propagationSpanSeconds", 1.0);
		spatial.put("impactAlign", "FIRST");
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(pulse("alt", 2.0, "facade12", spatial));
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
			timeline, BeatBlock.getContext().blockAnimationEngine(), null);
		CompiledStageEvent stage = snap.compiledStageEvents().getFirst();
		assertNotNull(stage.spatialSchedule());
		assertEquals(1.0, stage.spatialSchedule().table().maxDeltaSeconds(), 1e-5);

		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		engine.clear();
		engine.scheduleTimelineEvent(stage, snap.referenceBeatTimesSeconds(), snap.bpm());
		assertEquals(12, engine.getAnimationPlayer().getActiveInstances().size());
	}

	@Test
	void perfTenThousandExactInstanceCount() {
		int n = 10_000;
		List<BlockPos> blocks = new ArrayList<>(n);
		for (int i = 0; i < n; i++) {
			blocks.add(new BlockPos(i % 100, 64, i / 100));
		}
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		system.register(StageObjectSystem.fromBlocks("perf10k", "Perf10k", blocks));

		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(pulse("p10k", 1.0, "perf10k", firstSpan(1.5)));
		long t0 = System.nanoTime();
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
			timeline, BeatBlock.getContext().blockAnimationEngine(), null);
		long compileNs = System.nanoTime() - t0;
		CompiledStageEvent stage = snap.compiledStageEvents().getFirst();
		BlockAnimationEngine engine = BeatBlock.getContext().blockAnimationEngine();
		engine.clear();
		t0 = System.nanoTime();
		engine.scheduleTimelineEvent(stage, snap.referenceBeatTimesSeconds(), snap.bpm());
		long scheduleNs = System.nanoTime() - t0;
		assertEquals(n, engine.getAnimationPlayer().getActiveInstances().size());

		PlaybackEngine playback = new PlaybackEngine();
		playback.load(snap);
		t0 = System.nanoTime();
		playback.seek(1.0, SeekMode.RECONSTRUCT_STATE, (c, e) -> { }, null);
		long seekIndexNs = System.nanoTime() - t0;

		engine.clear();
		playback = new PlaybackEngine();
		playback.load(snap);
		t0 = System.nanoTime();
		playback.seek(1.0, SeekMode.RECONSTRUCT_STATE, (compiled, event) -> {
			engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		}, null);
		long seekReconstructNs = System.nanoTime() - t0;
		assertEquals(n, engine.getAnimationPlayer().getActiveInstances().size());

		t0 = System.nanoTime();
		engine.clear();
		long clearNs = System.nanoTime() - t0;
		assertEquals(0, engine.getAnimationPlayer().getActiveInstances().size());
		System.out.printf(
			"BB-445 JVM n=%d compileMs=%.2f scheduleMs=%.2f seekIndexMs=%.2f seekReconstructMs=%.2f clearMs=%.2f (Minecraft FPS NOT_EXECUTED)%n",
			n, compileNs / 1e6, scheduleNs / 1e6, seekIndexNs / 1e6, seekReconstructNs / 1e6, clearNs / 1e6);
	}

	private static void registerStages(BuildLayerManager layers) {
		var system = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		system.clear();
		for (var layer : layers.getAll()) {
			if (layer.getStageObject() != null) {
				system.registerReplace(layer.getStageObject());
			}
		}
	}

	private static TimelineAnimationEvent pulse(String id, double time, String target, Map<String, Object> spatial) {
		Map<String, Object> params = new HashMap<>();
		params.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		params.put("dispatchModel", "BURST");
		params.put("durationSeconds", 0.4);
		params.put("inheritGroupSpatial", false);
		if (spatial != null) {
			params.putAll(spatial);
		}
		return new TimelineAnimationEvent(id, time, 0.4, "Pulse", target, 0.8f, params);
	}

	private static Map<String, Object> lastSpan(double span) {
		Map<String, Object> m = new HashMap<>();
		m.put("spatialMode", "SEQUENTIAL");
		m.put("propagationSpanSeconds", span);
		m.put("impactAlign", "LAST");
		return m;
	}

	private static Map<String, Object> firstSpan(double span) {
		Map<String, Object> m = new HashMap<>();
		m.put("spatialMode", "SEQUENTIAL");
		m.put("propagationSpanSeconds", span);
		m.put("impactAlign", "FIRST");
		return m;
	}
}
