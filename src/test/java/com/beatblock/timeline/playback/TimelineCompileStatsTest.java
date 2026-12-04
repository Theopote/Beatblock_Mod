package com.beatblock.timeline.playback;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineCompileStatsTest {

	@BeforeEach
	void resetStats() {
		TimelineCompiler.compileStats().reset();
	}

	@Test
	void tracksCompileDurationsAndCacheHitRates() {
		TimelineCompileStats stats = new TimelineCompileStats();

		assertEquals(0.0, stats.snapshot().cacheHitRate(), 1e-9);
		assertEquals(0L, stats.snapshot().compileCount());

		stats.recordCompile(2_000_000L, 4L, 12);
		stats.recordCompile(4_000_000L, 5L, 15);
		stats.recordCacheMiss(4L);
		stats.recordCacheHit(4L);
		stats.recordCacheHit(4L);
		stats.recordCacheHit(5L);

		TimelineCompileStats.Snapshot snap = stats.snapshot();
		assertEquals(2L, snap.compileCount());
		assertEquals(4.0, snap.lastCompileMs(), 1e-6);
		assertEquals(3.0, snap.averageCompileMs(), 1e-6);
		assertEquals(3L, snap.cacheHits());
		assertEquals(1L, snap.cacheMisses());
		assertEquals(75.0, snap.cacheHitRate(), 1e-6);
		assertEquals(5L, snap.lastDocumentGeneration());
		assertEquals(15, snap.lastStageEventCount());
	}

	@Test
	void timelineCompilerRecordsCompileTelemetry() {
		Timeline timeline = Timeline.createDefault();
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(
			StageObjectSystem.fromBlocks("stage", "Stage", List.of(new BlockPos(0, 64, 0)))
		);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev-1", 1.0, 1.0, "Pulse", "stage", 1.0f,
			Map.of("animationType", "Pulse", "targetObject", "stage", "durationSeconds", 1.0)
		));

		TimelineCompiler.compile(timeline, engine, null);
		TimelineCompileStats.Snapshot snap = TimelineCompiler.compileStats().snapshot();

		assertEquals(1L, snap.compileCount());
		assertEquals(timeline.getDocumentGeneration(), snap.lastDocumentGeneration());
		assertEquals(1, snap.lastStageEventCount());
		assertTrue(snap.lastCompileMs() >= 0.0);
	}
}
