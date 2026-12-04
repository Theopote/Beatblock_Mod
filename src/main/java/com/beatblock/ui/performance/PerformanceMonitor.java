package com.beatblock.ui.performance;

import com.beatblock.BeatBlock;
import com.beatblock.client.render.AnimatedBlockRenderPlanner;
import com.beatblock.client.render.BeatBlockAnimatedBlocksRenderer;
import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.playback.TimelineCompileStats;
import com.beatblock.timeline.playback.TimelineCompiler;

import org.jspecify.annotations.Nullable;

import java.lang.management.ManagementFactory;
import java.util.ArrayDeque;
import java.util.Deque;

/** 运行时性能指标采集（FPS、内存、时间线规模等）。 */
public final class PerformanceMonitor {

	private static final int FPS_SAMPLE_COUNT = 90;
	private static final Deque<Long> frameTimestampsNs = new ArrayDeque<>();

	private PerformanceMonitor() {
	}

	public static void markFrame() {
		long now = System.nanoTime();
		frameTimestampsNs.addLast(now);
		while (frameTimestampsNs.size() > FPS_SAMPLE_COUNT) {
			frameTimestampsNs.removeFirst();
		}
	}

	public static double getFps() {
		if (frameTimestampsNs.size() < 2) {
			return 0.0;
		}
		long oldest = frameTimestampsNs.peekFirst();
		long newest = frameTimestampsNs.peekLast();
		double seconds = (newest - oldest) / 1_000_000_000.0;
		if (seconds <= 0.0) {
			return 0.0;
		}
		return (frameTimestampsNs.size() - 1) / seconds;
	}

	public static long getHeapUsedMb() {
		Runtime runtime = Runtime.getRuntime();
		long used = runtime.totalMemory() - runtime.freeMemory();
		return used / (1024 * 1024);
	}

	public static long getHeapMaxMb() {
		return Runtime.getRuntime().maxMemory() / (1024 * 1024);
	}

	public static long getProcessUptimeSeconds() {
		return ManagementFactory.getRuntimeMXBean().getUptime() / 1000L;
	}

	public static Snapshot snapshot(@Nullable BeatBlockContext context) {
		BeatBlockContext effectiveContext = context != null ? context : BeatBlock.getContext();
		Timeline timeline = effectiveContext.timeline();
		BlockAnimationEngine engine = effectiveContext.blockAnimationEngine();
		AnimationPlayer player = engine != null ? engine.getAnimationPlayer() : null;
		StageObjectSystem stageObjects = engine != null ? engine.getStageObjectSystem() : null;

		int animationEvents = timeline != null ? timeline.getBlockAnimationEvents().size() : 0;
		int autoEvents = timeline != null ? timeline.getAutoAnimationEvents().size() : 0;
		int activeInstances = player != null ? player.getActiveInstances().size() : 0;
		int animatedBlocks = player != null ? player.getCurrentFrameBlocks().size() : 0;
		int stageObjectCount = stageObjects != null ? stageObjects.getAll().size() : 0;
		double duration = timeline != null ? timeline.getDurationSeconds() : 0.0;
		AnimatedBlockRenderPlanner.RenderStats renderStats = BeatBlockAnimatedBlocksRenderer.getLastRenderStats();
		TimelineCompileStats.Snapshot compileStats = TimelineCompiler.compileStats().snapshot();

		return new Snapshot(
			getFps(),
			getHeapUsedMb(),
			getHeapMaxMb(),
			getProcessUptimeSeconds(),
			animationEvents,
			autoEvents,
			activeInstances,
			animatedBlocks,
			renderStats.renderedCount(),
			renderStats.frustumCulled(),
			renderStats.budgetTruncated(),
			renderStats.maxDrawBudget(),
			stageObjectCount,
			duration,
			compileStats.compileCount(),
			compileStats.lastCompileMs(),
			compileStats.cacheHits(),
			compileStats.cacheMisses(),
			compileStats.cacheHitRate()
		);
	}

	public record Snapshot(
		double fps,
		long heapUsedMb,
		long heapMaxMb,
		long uptimeSeconds,
		int manualAnimationEvents,
		int autoAnimationEvents,
		int activeAnimationInstances,
		int animatedBlocksThisFrame,
		int animatedBlocksRendered,
		int animatedBlocksFrustumCulled,
		int animatedBlocksTruncated,
		int animatedBlockRenderBudget,
		int stageObjectCount,
		double timelineDurationSeconds,
		long compileCount,
		double lastCompileMs,
		long previewCompileCacheHits,
		long previewCompileCacheMisses,
		double previewCompileCacheHitRate
	) {}
}
