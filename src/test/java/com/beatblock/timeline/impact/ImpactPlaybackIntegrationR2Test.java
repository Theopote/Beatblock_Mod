package com.beatblock.timeline.impact;

import com.beatblock.client.export.ExportPlaybackBridge;
import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.BlockInfluencePresets;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DocumentSnapshotCommand;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackSession;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.playback.WorldReconstructReason;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.1 R2 — production Seek / Loop / Export integration (BB-337 … BB-340).
 */
class ImpactPlaybackIntegrationR2Test {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void formalSeekAcrossImpactDoesNotSpawn() {
		// 1
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(drop("seek-across", 0.0, 1.0, 0.4));
		engine.tick(0.35, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		engine.resetPlayRound(0.5);
		engine.getAnimationPlayer().addInstance(drop("seek-across", 0.0, 1.0, 0.4));
		engine.tick(0.5, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.SEEK_POSE);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void seekToImpactPoseOnlyNoSpawn() {
		// 2
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.resetPlayRound(0.4);
		engine.getAnimationPlayer().addInstance(drop("seek-on", 0.0, 1.0, 0.4));
		engine.tick(0.4, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.SEEK_POSE);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
		assertFalse(engine.getLastInfluenceFrame().getAnimatedBlocks().isEmpty(), "pose armed");
	}

	@Test
	void seekBeforeImpactThenContinuousFiresOnce() {
		// 3
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.resetPlayRound(0.3);
		engine.getAnimationPlayer().addInstance(drop("seek-then", 0.0, 1.0, 0.4));
		engine.tick(0.3, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.SEEK_POSE);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
		int fires = 0;
		for (double t = 0.32; t <= 0.5; t += 1.0 / 60) {
			engine.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires);
	}

	@Test
	void loopRestartFiresOncePerRound() {
		// 4
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(drop("loop", 0.0, 1.0, 0.0));
		engine.tick(0.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());

		engine.resetPlayRound(0.0);
		engine.markLoopRestart();
		engine.getAnimationPlayer().addInstance(drop("loop", 0.0, 1.0, 0.0));
		engine.tick(0.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());

		engine.resetPlayRound(0.0);
		engine.markLoopRestart();
		engine.getAnimationPlayer().addInstance(drop("loop", 0.0, 1.0, 0.0));
		engine.tick(0.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.LOOP_RESTART);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void nonZeroLoopInDoesNotFirePreStartImpact() {
		// 5
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.resetPlayRound(5.0);
		engine.markLoopRestart();
		engine.getAnimationPlayer().addInstance(drop("pre", 0.0, 1.0, 0.4)); // impact at 0.4
		engine.getAnimationPlayer().addInstance(drop("at-in", 5.0, 6.0, 0.0)); // impact at loop in
		engine.tick(5.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.LOOP_RESTART);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"only impact at Loop In may fire");
	}

	@Test
	void midProjectStartDoesNotFireHistoricalImpact() {
		// 6
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.resetPlayRound(10.0);
		engine.getAnimationPlayer().addInstance(drop("hist", 0.0, 1.0, 0.4));
		engine.getAnimationPlayer().addInstance(drop("now", 10.0, 11.0, 0.0));
		engine.tick(10.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.INITIAL_PLAY);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void pauseResumeDoesNotDoubleFire() {
		// 7 — pause/resume must not resetPlayRound / markLoopRestart
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(drop("pause", 0.0, 1.0, 0.4));
		int fires = 0;
		for (double t = 0; t <= 0.45; t += 1.0 / 60) {
			engine.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires);
		// Resume from same playhead without play-round wipe
		for (double t = 0.45; t <= 0.6; t += 1.0 / 60) {
			engine.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires, "resume must not re-fire");
	}

	@Test
	void hotReloadSeekPoseDoesNotSpamHistoricalImpact() {
		// 8
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(drop("hot", 0.0, 1.0, 0.4));
		engine.tick(0.5, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		engine.resetPlayRound(0.5);
		engine.getAnimationPlayer().addInstance(drop("hot", 0.0, 1.0, 0.4));
		engine.tick(0.5, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.SEEK_POSE);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void exportNonZeroStartFirstFrameFiresBoundaryOnce() {
		// 9 — seed previous = start − ε
		BlockAnimationEngine engine = new BlockAnimationEngine();
		double start = 30.0;
		engine.clear();
		engine.beginExportFrame(start - 1e-9);
		engine.getAnimationPlayer().addInstance(drop("exp30", 30.0, 31.0, 0.0));
		engine.tick(30.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());

		// 29.5 historical must never fire under range start 30
		engine.resetPlayRound();
		engine.beginExportFrame(start - 1e-9);
		engine.getAnimationPlayer().addInstance(drop("hist29", 29.0, 30.0, 0.5)); // impact 29.5
		engine.tick(30.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void secondExportSessionIsClean() {
		// 10
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.beginExportFrame(30.0 - 1e-9);
		engine.getAnimationPlayer().addInstance(drop("s1", 30.0, 31.0, 0.0));
		engine.tick(30.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());

		// Session end wipe then new export seed
		engine.resetPlayRound();
		engine.beginExportFrame(30.0 - 1e-9);
		engine.getAnimationPlayer().addInstance(drop("s2", 30.0, 31.0, 0.0));
		engine.tick(30.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void exportBridgeSeedsRangeStartIntoBeginExportFrame() {
		AtomicReference<Double> capturedPrev = new AtomicReference<>();
		ExportPlaybackBridge bridge = new ExportPlaybackBridge(new ExportPlaybackBridge.Host() {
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
			public com.beatblock.timeline.playback.PlaybackEngine playbackEngine() {
				return new com.beatblock.timeline.playback.PlaybackEngine();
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
		});

		bridge.begin();
		bridge.seedExportRangeStart(30.0);
		// Force prepareFrameCommon path via package-visible note + public prepare that hits reset
		bridge.prepareFrame(30.0);
		assertEquals(30.0 - 1e-9, capturedPrev.get(), 1e-12);
	}

	@Test
	void previewVsExportPoseViaSharedEngine() {
		// 11
		Map<String, Object> params = musical("Pulse", 1.0, 0.3);
		BlockAnimationEngine preview = new BlockAnimationEngine();
		BlockAnimationEngine export = new BlockAnimationEngine();
		preview.getAnimationPlayer().addInstance(pulse("p1", 0.0, 1.0, params));
		for (double t = 0; t <= 0.3; t += 1.0 / 60) {
			preview.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		}
		double prev = -1e-9;
		for (double t = 0; t <= 0.3; t += 1.0 / 60) {
			export.clear();
			export.beginExportFrame(prev);
			export.getAnimationPlayer().addInstance(pulse("p1", 0.0, 1.0, params));
			export.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
			prev = t;
		}
		float scalePreview = preview.getLastInfluenceFrame().getAnimatedBlocks()
			.values().iterator().next().getScale();
		float scaleExport = export.getLastInfluenceFrame().getAnimatedBlocks()
			.values().iterator().next().getScale();
		assertEquals(scalePreview, scaleExport, 1e-4f);
	}

	@Test
	void pastEndCrossingPoseInactive() {
		// 12
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(drop("end", 0.0, 1.0, 0.99));
		engine.tick(0.97, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		engine.tick(1.01, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
		assertTrue(engine.getAnimationPlayer().getActiveInstances().isEmpty());
		assertTrue(engine.getLastInfluenceFrame().getAnimatedBlocks().isEmpty());
	}

	@Test
	void compileScheduleInfluencePathFiresOnce() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(8.0);
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"compile-1", 1.0, 1.0, "RhythmDrop", "obj", 1f, params));

		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(
			StageObjectSystem.fromBlocks("obj", "Obj", List.of(new BlockPos(0, 64, 0))));
		CompiledTimelineSnapshot snap = TimelineCompiler.compileForPlayback(
			timeline, engine, null);
		assertFalse(snap.compiledStageEvents().isEmpty());

		var compiled = snap.compiledStageEvents().getFirst();
		engine.scheduleTimelineEvent(compiled, snap.referenceBeatTimesSeconds(), snap.bpm());
		int fires = 0;
		for (double t = 0; t <= 1.6; t += 1.0 / 60) {
			engine.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires, "TimelineCompiler → schedule → Influence");
	}

	@Test
	void seekAndLoopReasonsFromPlaybackSession() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		TimelineClock clock = new TimelineClock();
		TimelineToolbarState toolbar = new TimelineToolbarState();
		PlaybackSession session = new PlaybackSession(clock, timeline, toolbar, null, null);
		session.seek(3.0);
		assertEquals(WorldReconstructReason.SEEK, session.consumePendingWorldReconstructReason());
		session.seekForLoop(2.0);
		assertEquals(WorldReconstructReason.LOOP, session.consumePendingWorldReconstructReason());
	}

	@Test
	void copyPasteUndoPreservesImpactFields() {
		// 13–14
		Timeline timeline = Timeline.createDefault();
		Map<String, Object> params = musical("Pulse", 0.8, 0.2);
		params.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"cp1", 1.0, 0.8, "Pulse", "obj", 1f, params));

		var encoded = StageEventPayloadCodec.encode(StageEventPayloadCodec.decode(params));
		assertEquals(0.2, ((Number) encoded.get(ImpactAnchorTiming.KEY_OFFSET)).doubleValue(), 1e-9);
		assertEquals(TimelineEventOrigin.MANUAL.name(), String.valueOf(encoded.get("eventOrigin")));

		CommandManager commands = new CommandManager();
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, null);
		var cmd = DocumentSnapshotCommand.runAndCapture(timeline, null, () -> {
			timeline.clearAnimationTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
			Map<String, Object> edited = musical("Pulse", 0.8, 0.35);
			edited.put("eventOrigin", TimelineEventOrigin.USER_EDITED.name());
			timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
				"cp1", 1.0, 0.8, "Pulse", "obj", 1f, edited));
			return "edit-impact";
		});
		assertTrue(cmd.documentChanged());
		assertTrue(commands.execute(cmd));
		assertEquals(0.35,
			ImpactAnchorTiming.rawOffsetSeconds(timeline.getAutoAnimationEvents().getFirst().getParameters()),
			1e-9);
		assertEquals(TimelineEventOrigin.USER_EDITED.name(),
			String.valueOf(timeline.getAutoAnimationEvents().getFirst().getParameters().get("eventOrigin")));

		commands.undo();
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, null)));
		assertEquals(0.2,
			ImpactAnchorTiming.rawOffsetSeconds(timeline.getAutoAnimationEvents().getFirst().getParameters()),
			1e-9);
		assertEquals(TimelineEventOrigin.MANUAL.name(),
			String.valueOf(timeline.getAutoAnimationEvents().getFirst().getParameters().get("eventOrigin")));
	}

	private static EngineAnimationInstance drop(String eventId, double start, double end, double offset) {
		Map<String, Object> params = musical("RhythmDrop", end - start, offset);
		return new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("RhythmDrop")),
			StageObjectSystem.fromBlocks("t1", "T", List.of(new BlockPos(0, 64, 0))),
			start, end, 1f, params, eventId);
	}

	private static EngineAnimationInstance pulse(
		String eventId, double start, double end, Map<String, Object> params
	) {
		return new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("Pulse")),
			StageObjectSystem.fromBlocks("p1", "P", List.of(new BlockPos(1, 64, 1))),
			start, end, 1f, params, eventId);
	}

	private static Map<String, Object> musical(String type, double duration, double offset) {
		Map<String, Object> map = new HashMap<>();
		map.put("actionMode", "ANIMATE");
		map.put("animationType", type);
		map.put("targetObject", "obj");
		map.put("energy", 1f);
		map.put("durationSeconds", duration);
		map.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		map.put("impactVfxKind", "rhythm_impact");
		return ImpactAnchorConfig.withMusicalImpact(map, type, duration, offset);
	}
}
