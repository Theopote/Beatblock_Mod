package com.beatblock.client.export;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.SeekMode;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * BB-343: package-local bridge sample chain → EXPORT_RECONSTRUCT interval.
 */
class ExportPlaybackBridgeBb343Test {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void completedExportSampleFeedsNextExportReconstructPrevious() {
		AtomicReference<Double> capturedPrev = new AtomicReference<>();
		ExportPlaybackBridge bridge = new ExportPlaybackBridge(host(capturedPrev));

		bridge.begin();
		bridge.seedExportRangeStart(0.0);
		bridge.prepareFrame(0.9667);
		assertEquals(0.0 - 1e-9, capturedPrev.get(), 1e-12);

		// No client world in unit tests → prepareFrame stays WAITING and skips note.
		// Simulate READY completion the coordinator would record after a successful frame.
		bridge.noteExportSampleCompleted(0.9667);
		assertEquals(0.9667, bridge.lastExportSampleTimeSeconds(), 1e-12);

		CompiledTimelineSnapshot program = compiledShortDrop("bridge-cross", 0.97, 0.025, 0.02);
		PlaybackEngine engine = new PlaybackEngine();
		engine.load(program);
		List<String> ids = new ArrayList<>();
		engine.seek(
			1.0,
			SeekMode.EXPORT_RECONSTRUCT,
			bridge.lastExportSampleTimeSeconds(),
			(c, e) -> ids.add(e.getEventId()),
			null);
		assertEquals(List.of("bridge-cross"), ids);
	}

	private static ExportPlaybackBridge.Host host(AtomicReference<Double> capturedPrev) {
		return new ExportPlaybackBridge.Host() {
			@Override
			public BeatBlockContext ctx() {
				return BeatBlockContext.builder().build();
			}

			@Override
			public com.beatblock.client.PresentationStateCoordinator presentation() {
				return new com.beatblock.client.PresentationStateCoordinator(
					() -> BeatBlockContext.builder().build(), () -> false);
			}

			@Override
			public double previewTimelineTimeSeconds() {
				return 0.0;
			}

			@Override
			public void seekPreviewClock(double timeSeconds) {}

			@Override
			public void stopOrdinaryPlayback() {}

			@Override
			public void resetTimelineAnimationScheduling() {}

			@Override
			public void resetTimelineAnimationSchedulingForExportFrame(double previousExportSampleTime) {
				capturedPrev.set(previousExportSampleTime);
			}

			@Override
			public void clearGlobalVfxPresentation() {}

			@Override
			public void setDriving(boolean driving) {}

			@Override
			public void setDrivingCompilePolicy(com.beatblock.timeline.playback.CompilePolicy policy) {}

			@Override
			public void setCompiledPlayback(CompiledTimelineSnapshot snapshot) {}

			@Override
			public PlaybackEngine playbackEngine() {
				return new PlaybackEngine();
			}

			@Override
			public com.beatblock.client.WorldRestorePhase restoreTimelineMutationSnapshot() {
				return com.beatblock.client.WorldRestorePhase.CONFIRMED;
			}

			@Override
			public void tickExportReconstruction(double timeSeconds, net.minecraft.world.World world) {}

			@Override
			public void syncStageEventsFormal(double timeSeconds) {}

			@Override
			public Map<String, String> lastAppliedStageLabels() {
				return Map.of();
			}

			@Override
			public void clearMutationReceipts() {}

			@Override
			public com.beatblock.client.MutationReceipt lastMutationReceiptSnapshot() {
				return com.beatblock.client.MutationReceipt.noOp();
			}

			@Override
			public Map<String, com.beatblock.timeline.playback.BuildProgressDigest> lastSubmittedBuildProgress() {
				return Map.of();
			}

			@Override
			public boolean requireStrictMutationSuccess() {
				return true;
			}

			@Override
			public void beginExportMutationSession() {}

			@Override
			public void cancelExportMutationSession() {}
		};
	}

	private static CompiledTimelineSnapshot compiledShortDrop(
		String id, double start, double duration, double offset
	) {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"tower", "Tower", List.of(new BlockPos(0, 64, 0))));
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(2.0);
		timeline.setMetadata("audioPath", "x.wav");
		Map<String, Object> params = new HashMap<>();
		params.put("actionMode", "ANIMATE");
		params.put("animationType", "RhythmDrop");
		params.put("targetObject", "tower");
		params.put("energy", 1f);
		params.put("durationSeconds", duration);
		params.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		params.put("impactVfxKind", "rhythm_impact");
		params = ImpactAnchorConfig.withMusicalImpact(params, "RhythmDrop", duration, offset);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			id, start, duration, "RhythmDrop", "tower", 1f, params));
		return TimelineCompiler.compile(timeline, engine, null);
	}
}
