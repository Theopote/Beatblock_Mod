package com.beatblock.engine;

import com.beatblock.client.ReconstructSettle;
import com.beatblock.client.StagePlaybackCoordinator;
import com.beatblock.client.WorldRestorePhase;
import com.beatblock.engine.influence.InfluenceFrame;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.CompilePolicy;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class StagePlaybackCoordinatorTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void reconstructSettlesBuildPrefixBeforeLaterClear() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		timeline.setMetadata("audioPath", "test.wav");
		BlockAnimationEngine engine = new BlockAnimationEngine();
		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			blocks.add(new BlockPos(i, 64, 0));
		}
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("stage", "Stage", blocks));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build", 0.0, 10.0, "Pulse", "stage", 1f,
			Map.of("actionMode", "BUILD", "buildMode", "wall", "targetObject", "stage", "placeBlockId", "minecraft:stone")));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"clear", 5.0, 0.1, "Pulse", "stage", 1f,
			Map.of("actionMode", "CLEAR", "targetObject", "stage")));
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		Map<BlockPos, BlockState> world = new HashMap<>();
		TestHost host = new TestHost(engine, world, blocks);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);

		coordinator.reconstructFormalAt(7.0);
		host.advanceStageMutationsTo(7.0, false);

		List<BlockPos> ordered = program.compiledStageEvents().getFirst().orderedBlocks();
		assertEquals(ordered.subList(5, 7), new ArrayList<>(world.keySet()));
		assertEquals(Blocks.STONE.getDefaultState(), world.get(ordered.get(5)));
		assertEquals(Blocks.STONE.getDefaultState(), world.get(ordered.get(6)));
	}

	@Test
	void reconstructionWaitsForRestoreCompletion() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		Map<BlockPos, BlockState> world = new HashMap<>();
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.RESTORING);
		AtomicInteger clearCalls = new AtomicInteger();
		GatedHost host = new GatedHost(engine, world, List.of(), phase, clearCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(TimelineCompiler.compile(Timeline.createDefault(), engine, null));
		coordinator.formalEngine().load(coordinator.formalProgram());

		coordinator.reconstructFormalAt(1.0);
		assertEquals(0, clearCalls.get(), "must not clear/reconstruct while restore is pending");

		phase.set(WorldRestorePhase.CONFIRMED);
		coordinator.reconstructFormalAt(1.0);
		assertTrue(clearCalls.get() >= 1, "reconstruct proceeds after restore confirmed");
	}

	@Test
	void failedRestorePreventsReconstruction() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.FAILED);
		AtomicInteger clearCalls = new AtomicInteger();
		GatedHost host = new GatedHost(engine, new HashMap<>(), List.of(), phase, clearCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.reconstructFormalAt(2.0);
		assertEquals(0, clearCalls.get());
	}

	@Test
	void latestSeekTargetWinsDuringRestore() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "Stage", List.of(new BlockPos(0, 64, 0))));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 1.0, "Pulse", "stage", 1f,
			Map.of("animationType", "Pulse", "targetObject", "stage", "durationSeconds", 1.0)));
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.RESTORING);
		AtomicInteger clearCalls = new AtomicInteger();
		SeekLatchHost host = new SeekLatchHost(timeline, engine, phase, clearCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		coordinator.setLastStageEventTime(5.0);

		coordinator.sync(2.0, false);
		coordinator.sync(8.0, false);
		assertEquals(0, clearCalls.get(), "no reconstruct while restoring");

		phase.set(WorldRestorePhase.CONFIRMED);
		coordinator.sync(8.0, false);
		assertTrue(clearCalls.get() >= 1);
		assertEquals(8.0, coordinator.lastStageEventTime(), 1e-9);
	}

	@Test
	void hotReloadFailurePreservesPreviousProgram() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		CompiledTimelineSnapshot previous = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.FAILED);
		AtomicInteger clearCalls = new AtomicInteger();
		HotReloadHost host = new HotReloadHost(timeline, engine, phase, clearCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(previous);
		coordinator.formalEngine().load(previous);

		timeline.setDurationSeconds(12.0);
		boolean ok = coordinator.hotReloadFormal(1.0);
		assertFalse(ok, "FAILED restore must keep previous program");
		assertEquals(previous, coordinator.formalProgram());
	}

	@Test
	void asyncHotReloadFailurePreservesPreviousProgram() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		CompiledTimelineSnapshot previous = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.RESTORING);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		HotReloadHost host = new HotReloadHost(timeline, engine, phase, clearCalls, resumeCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(previous);
		coordinator.formalEngine().load(previous);

		timeline.setDurationSeconds(14.0);
		assertTrue(coordinator.hotReloadFormal(2.0));
		assertEquals(previous, coordinator.formalProgram(), "formalProgram stays previous while RESTORING");

		phase.set(WorldRestorePhase.FAILED);
		coordinator.sync(2.0, false);
		assertEquals(previous, coordinator.formalProgram());
		assertEquals(0, resumeCalls.get(), "FAILED async hot-reload must not resume transport");
	}

	@Test
	void asyncHotReloadSuccessCommitsExactlyOnce() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		CompiledTimelineSnapshot previous = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.RESTORING);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		HotReloadHost host = new HotReloadHost(timeline, engine, phase, clearCalls, resumeCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(previous);
		coordinator.formalEngine().load(previous);

		timeline.setDurationSeconds(16.0);
		assertTrue(coordinator.hotReloadFormal(3.0));
		assertEquals(previous, coordinator.formalProgram());

		phase.set(WorldRestorePhase.CONFIRMED);
		coordinator.sync(3.0, false);
		CompiledTimelineSnapshot committed = coordinator.formalProgram();
        assertNotSame(committed, previous);
        Assertions.assertNotNull(committed);
        assertEquals(16.0, committed.durationSeconds(), 1e-9);
		assertEquals(1, resumeCalls.get());

		coordinator.sync(3.5, false);
		assertEquals(committed, coordinator.formalProgram());
		assertEquals(1, resumeCalls.get(), "resume must fire exactly once after commit");
	}

	@Test
	void pausedHotReloadRemainsPaused() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		editor.getPlaybackSession().play();
		editor.getPlaybackSession().pause();
		assertFalse(editor.getPlaybackSession().userWantsPlaying());
		CompiledTimelineSnapshot previous = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		TransportHotReloadHost host = new TransportHotReloadHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(previous);
		coordinator.formalEngine().load(previous);

		timeline.setDurationSeconds(11.0);
		assertTrue(coordinator.hotReloadFormal(1.5));
		assertEquals(1, resumeCalls.get());
		assertFalse(editor.getPlaybackSession().userWantsPlaying());
		assertFalse(editor.getPlaybackSession().isPlaying());
		assertEquals(
			com.beatblock.timeline.playback.PlaybackPhase.PAUSED,
			editor.getPlaybackSession().phase());
	}

	@Test
	void audioGapDoesNotSkipStageEvents() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clip = com.beatblock.timeline.TimelineOperations.addClip(audioTrack, 0.0, 1.0);
        Assertions.assertNotNull(clip);
        timeline.setMetadata("clipAudioPath_" + clip.getId(), "early.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clip.getId(), true);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "Stage", List.of(new BlockPos(0, 64, 0))));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"mid-gap", 3.0, 1.0, "Pulse", "stage", 1f,
			Map.of("animationType", "Pulse", "targetObject", "stage", "durationSeconds", 1.0)));
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		CountingHost host = new CountingHost(timeline, engine);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		coordinator.reconstructFormalAt(0.0);
		coordinator.sync(4.0, false);
		assertTrue(host.stageApplies.get() >= 1, "stage events in audio gaps must still fire");
	}

	@Test
	void repeatedSeekReusesUnchangedCompiledSnapshot() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"stage", "Stage", List.of(new BlockPos(0, 64, 0))));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ev", 1.0, 1.0, "Pulse", "stage", 1f,
			Map.of("animationType", "Pulse", "targetObject", "stage", "durationSeconds", 1.0)));
		PreviewHost host = new PreviewHost(timeline, engine);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		TimelineCompiler.compileStats().reset();
		coordinator.syncPreviewForTests(2.0);
		coordinator.syncPreviewForTests(3.0);
		coordinator.syncPreviewForTests(1.0);
		var stats = TimelineCompiler.compileStats().snapshot();
		assertEquals(1L, stats.compileCount());
		assertEquals(1L, stats.cacheMisses());
		assertEquals(2L, stats.cacheHits());
	}

	// ── Phase 1.4 Final production-path regressions (BB-142 / 147) ─────

	@Test
	void firstFormalPlayResumesAfterReconstruct() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(12.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		assertTrue(session.userWantsPlaying());
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		TransportHotReloadHost host = new TransportHotReloadHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		session.pauseRealAudioOutput();
		coordinator.reconstructFormalAt(0.0);
		assertEquals(1, resumeCalls.get(), "first formal play must resume via shared reconstruct completion");
		assertTrue(session.isPlaying());
		assertTrue(clearCalls.get() >= 1);
	}

	@Test
	void ordinarySeekResumesAfterReconstruct() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		TransportHotReloadHost host = new TransportHotReloadHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		coordinator.reconstructFormalAt(0.0);
		assertEquals(1, resumeCalls.get());
		session.seek(7.5);
		assertEquals(com.beatblock.timeline.playback.PlaybackPhase.RECONSTRUCTING, session.phase());
		assertFalse(session.isPlaying());
		coordinator.sync(7.5, false);
		assertEquals(2, resumeCalls.get(), "ordinary seek must resume after reconstruct settle");
		assertEquals(7.5, session.currentTimeSeconds(), 1e-9);
		assertTrue(session.isPlaying());
	}

	@Test
	void loopCompletesFullRestoreAndResumeCycle() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		editor.getToolbarState().setLoop(true);
		editor.getToolbarState().setLoopInSeconds(1.0);
		editor.getToolbarState().setLoopOutSeconds(4.0);
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		TransportHotReloadHost host = new TransportHotReloadHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		coordinator.reconstructFormalAt(2.0);
		assertEquals(1, resumeCalls.get());
		session.seek(1.0); // loop wrap uses same seek → reconstruct path
		assertTrue(session.hasPendingWorldReconstruct());
		assertEquals(com.beatblock.timeline.playback.PlaybackPhase.RECONSTRUCTING, session.phase());
		coordinator.sync(1.0, false);
		assertEquals(2, resumeCalls.get());
		assertEquals(1.0, session.currentTimeSeconds(), 1e-9);
		assertTrue(session.userWantsPlaying());
		assertTrue(session.isPlaying());
	}

	@Test
	void reconstructionWritesMustSettleBeforeResume() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		AtomicReference<Boolean> settled = new AtomicReference<>(false);
		SettleGatedTransportHost host = new SettleGatedTransportHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls, settled);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		session.pauseRealAudioOutput();
		coordinator.reconstructFormalAt(3.0);
		assertEquals(0, resumeCalls.get(), "must not resume while mutation writes unsettled");
		assertEquals(com.beatblock.timeline.playback.PlaybackPhase.RECONSTRUCTING, session.phase());
		settled.set(true);
		coordinator.tryCompletePendingTransportResume();
		assertEquals(1, resumeCalls.get());
		assertTrue(session.isPlaying());
		assertEquals(3.0, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void newerSeekSupersedesPendingTransportResume() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		AtomicReference<ReconstructSettle> settle = new AtomicReference<>(ReconstructSettle.WAITING);
		EnumSettleHost host = new EnumSettleHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls, settle);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		session.pauseRealAudioOutput();
		coordinator.reconstructFormalAt(5.0);
		assertEquals(0, resumeCalls.get());
		session.seek(12.0);
		coordinator.sync(12.0, false); // new reconstruct latches; stale 5s resume must die
		assertEquals(0, resumeCalls.get());
		settle.set(ReconstructSettle.READY);
		coordinator.tryCompletePendingTransportResume();
		assertEquals(1, resumeCalls.get());
		assertEquals(12.0, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void failedMutationReceiptCannotResumeTransport() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		AtomicInteger failCalls = new AtomicInteger();
		AtomicReference<ReconstructSettle> settle = new AtomicReference<>(ReconstructSettle.FAILED);
		EnumSettleHost host = new EnumSettleHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls, settle) {
			@Override
			public void onReconstructionSettleFailed() {
				failCalls.incrementAndGet();
				editor.getPlaybackSession().markRestoreFailed();
			}
		};
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		session.pauseRealAudioOutput();
		coordinator.reconstructFormalAt(2.0);
		assertEquals(0, resumeCalls.get());
		assertEquals(1, failCalls.get());
		assertEquals(com.beatblock.timeline.playback.PlaybackPhase.FAILED, session.phase());
	}

	@Test
	void deferredBuildWorkCannotConfirmReconstruction() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		AtomicReference<ReconstructSettle> settle = new AtomicReference<>(ReconstructSettle.WAITING);
		EnumSettleHost host = new EnumSettleHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls, settle);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		coordinator.reconstructFormalAt(1.0);
		coordinator.tryCompletePendingTransportResume();
		assertEquals(0, resumeCalls.get(), "deferred/waiting settle must not resume");
		settle.set(ReconstructSettle.READY);
		coordinator.tryCompletePendingTransportResume();
		assertEquals(1, resumeCalls.get());
	}

	@Test
	void targetBuildProgressMustSettleBeforeResume() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		// Simulate BB-151: post-reconstruct WAITING until engine.tick flush → READY.
		AtomicReference<ReconstructSettle> settle = new AtomicReference<>(ReconstructSettle.WAITING);
		EnumSettleHost host = new EnumSettleHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls, settle);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		session.pauseRealAudioOutput();
		coordinator.reconstructFormalAt(4.0);
		assertEquals(0, resumeCalls.get(), "must wait for target BUILD flush");
		coordinator.tryCompletePendingTransportResume();
		assertEquals(0, resumeCalls.get());
		settle.set(ReconstructSettle.READY);
		coordinator.tryCompletePendingTransportResume();
		assertEquals(1, resumeCalls.get());
		assertEquals(4.0, session.currentTimeSeconds(), 1e-9);
		assertTrue(session.isPlaying());
	}

	@Test
	void newerHotReloadInvalidatesOldResume() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(10.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var editor = new com.beatblock.timeline.TimelineEditor(timeline);
		var session = editor.getPlaybackSession();
		session.play();
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		AtomicReference<WorldRestorePhase> phase = new AtomicReference<>(WorldRestorePhase.CONFIRMED);
		AtomicInteger clearCalls = new AtomicInteger();
		AtomicInteger resumeCalls = new AtomicInteger();
		AtomicReference<ReconstructSettle> settle = new AtomicReference<>(ReconstructSettle.WAITING);
		EnumSettleHost host = new EnumSettleHost(
			timeline, engine, editor, phase, clearCalls, resumeCalls, settle);
		StagePlaybackCoordinator coordinator = new StagePlaybackCoordinator(host);
		coordinator.setFormalProgram(program);
		coordinator.formalEngine().load(program);
		session.pauseRealAudioOutput();
		coordinator.reconstructFormalAt(2.0);
		assertEquals(0, resumeCalls.get());

		phase.set(WorldRestorePhase.RESTORING);
		timeline.setDurationSeconds(12.0);
		assertTrue(coordinator.hotReloadFormal(5.0));
		settle.set(ReconstructSettle.READY);
		coordinator.tryCompletePendingTransportResume();
		assertEquals(0, resumeCalls.get(), "BB-158: hot-reload accept must clear stale resume");
	}

	private static class GatedHost extends TestHost {
		private final AtomicReference<WorldRestorePhase> phase;
		private final AtomicInteger clearCalls;

		private GatedHost(
			BlockAnimationEngine engine,
			Map<BlockPos, BlockState> world,
			List<BlockPos> blocks,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls
		) {
			super(engine, world, blocks);
			this.phase = phase;
			this.clearCalls = clearCalls;
		}

		private GatedHost(
			BeatBlockContext context,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls
		) {
			super(context, new HashMap<>(), List.of());
			this.phase = phase;
			this.clearCalls = clearCalls;
		}

		@Override
		public WorldRestorePhase restoreTimelineMutationSnapshot() {
			return phase.get();
		}

		@Override
		public void clearGlobalVfxPresentation() {
			clearCalls.incrementAndGet();
		}
	}

	private static final class SeekLatchHost extends GatedHost {
		private SeekLatchHost(
			Timeline timeline,
			BlockAnimationEngine engine,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls
		) {
			super(BeatBlockContext.builder()
				.timeline(timeline)
				.blockAnimationEngine(engine)
				.build(), phase, clearCalls);
		}

		@Override
		public com.beatblock.timeline.playback.WorldReconstructReason consumePendingWorldReconstructReason() {
			return com.beatblock.timeline.playback.WorldReconstructReason.SEEK;
		}
	}

	private static final class HotReloadHost extends GatedHost {
		private final AtomicInteger resumeCalls;

		private HotReloadHost(
			Timeline timeline,
			BlockAnimationEngine engine,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls
		) {
			this(timeline, engine, phase, clearCalls, new AtomicInteger());
		}

		private HotReloadHost(
			Timeline timeline,
			BlockAnimationEngine engine,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls,
			AtomicInteger resumeCalls
		) {
			super(BeatBlockContext.builder()
				.timeline(timeline)
				.blockAnimationEngine(engine)
				.build(), phase, clearCalls);
			this.resumeCalls = resumeCalls;
		}

			@Override
			public void completeTransportAfterReconstruct(double timeSeconds) {
				resumeCalls.incrementAndGet();
			}
		}

		private static class TransportHotReloadHost extends GatedHost {
		private final com.beatblock.timeline.TimelineEditor editor;
		private final AtomicInteger resumeCalls;

		private TransportHotReloadHost(
			Timeline timeline,
			BlockAnimationEngine engine,
			com.beatblock.timeline.TimelineEditor editor,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls,
			AtomicInteger resumeCalls
		) {
			super(BeatBlockContext.builder()
				.timeline(timeline)
				.blockAnimationEngine(engine)
				.timelineEditor(editor)
				.build(), phase, clearCalls);
			this.editor = editor;
			this.resumeCalls = resumeCalls;
		}

		@Override
		public com.beatblock.timeline.playback.WorldReconstructReason consumePendingWorldReconstructReason() {
			return editor.getPlaybackSession().consumePendingWorldReconstructReason();
		}

			@Override
			public void completeTransportAfterReconstruct(double timeSeconds) {
				resumeCalls.incrementAndGet();
				editor.getPlaybackSession().completeTransportAfterReconstruct(timeSeconds);
			}
		}

	private static class SettleGatedTransportHost extends TransportHotReloadHost {
		private final AtomicReference<Boolean> settled;

		private SettleGatedTransportHost(
			Timeline timeline,
			BlockAnimationEngine engine,
			com.beatblock.timeline.TimelineEditor editor,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls,
			AtomicInteger resumeCalls,
			AtomicReference<Boolean> settled
		) {
			super(timeline, engine, editor, phase, clearCalls, resumeCalls);
			this.settled = settled;
		}

		@Override
		public ReconstructSettle reconstructionSettle() {
			return Boolean.TRUE.equals(settled.get())
				? ReconstructSettle.READY
				: ReconstructSettle.WAITING;
		}
	}

	private static class EnumSettleHost extends TransportHotReloadHost {
		private final AtomicReference<ReconstructSettle> settle;

		private EnumSettleHost(
			Timeline timeline,
			BlockAnimationEngine engine,
			com.beatblock.timeline.TimelineEditor editor,
			AtomicReference<WorldRestorePhase> phase,
			AtomicInteger clearCalls,
			AtomicInteger resumeCalls,
			AtomicReference<ReconstructSettle> settle
		) {
			super(timeline, engine, editor, phase, clearCalls, resumeCalls);
			this.settle = settle;
		}

		@Override
		public ReconstructSettle reconstructionSettle() {
			return settle.get() != null ? settle.get() : ReconstructSettle.WAITING;
		}
	}

	private static final class CountingHost extends TestHost {
		final AtomicInteger stageApplies = new AtomicInteger();

		private CountingHost(Timeline timeline, BlockAnimationEngine engine) {
			super(BeatBlockContext.builder()
				.timeline(timeline)
				.blockAnimationEngine(engine)
				.build(), new HashMap<>(), List.of());
		}

		@Override
		public com.beatblock.timeline.playback.StageDispatchOutcome applyStageEvent(
			TimelineAnimationEvent event,
			CompiledStageEvent compiledHint,
			boolean previewOnly,
			double[] referenceBeats,
			double bpm
		) {
			stageApplies.incrementAndGet();
			return super.applyStageEvent(event, compiledHint, previewOnly, referenceBeats, bpm);
		}
	}

	private static final class PreviewHost extends TestHost {
		private PreviewHost(Timeline timeline, BlockAnimationEngine engine) {
			super(BeatBlockContext.builder()
				.timeline(timeline)
				.blockAnimationEngine(engine)
				.build(), new HashMap<>(), List.of());
		}
	}

	private static class TestHost implements StagePlaybackCoordinator.Host {
		private final BeatBlockContext context;
		private final Map<BlockPos, BlockState> world;
		private final List<BlockPos> blocks;

		private TestHost(BlockAnimationEngine engine, Map<BlockPos, BlockState> world, List<BlockPos> blocks) {
			this(BeatBlockContext.builder().blockAnimationEngine(engine).build(), world, blocks);
		}

		private TestHost(BeatBlockContext context, Map<BlockPos, BlockState> world, List<BlockPos> blocks) {
			this.context = context;
			this.world = world;
			this.blocks = blocks;
		}

		@Override
		public BeatBlockContext ctx() {
			return context;
		}

		@Override
		public boolean isExportIsolated() {
			return false;
		}

		@Override
		public CompilePolicy drivingCompilePolicy() {
			return CompilePolicy.STRICT;
		}

		@Override
		public void setDrivingCompilePolicy(CompilePolicy policy) {}

		@Override
		public WorldRestorePhase restoreTimelineMutationSnapshot() {
			return WorldRestorePhase.CONFIRMED;
		}

		@Override
		public void clearGlobalVfxPresentation() {}

		@Override
		public void syncStatefulGlobalVfx(CompiledTimelineSnapshot program, double timeSeconds) {}

		@Override
		public com.beatblock.timeline.playback.StageDispatchOutcome applyStageEvent(
			TimelineAnimationEvent event,
			CompiledStageEvent compiledHint,
			boolean previewOnly,
			double[] referenceBeats,
			double bpm
		) {
			var engine = context.blockAnimationEngine();
			if (event.getActionMode() == TimelineAnimationActionMode.BUILD) {
				if (engine != null) {
					engine.getBuildSequencer().schedule(compiledHint, referenceBeats, bpm);
				}
				return com.beatblock.timeline.playback.StageDispatchOutcome.DISPATCHED;
			}
			if (event.getActionMode() == TimelineAnimationActionMode.CLEAR) {
				for (BlockPos block : blocks) {
					world.remove(block);
				}
				return com.beatblock.timeline.playback.StageDispatchOutcome.DISPATCHED;
			}
			return com.beatblock.timeline.playback.StageDispatchOutcome.DISPATCHED;
		}

		@Override
		public void advanceStageMutationsTo(double timeSeconds, boolean previewOnly) {
            BuildSequencer sequencer = null;
            if (context.blockAnimationEngine() != null) {
                sequencer = context.blockAnimationEngine().getBuildSequencer();
            }
            if (sequencer != null) {
                sequencer.setExecutionPolicy(previewOnly
                    ? BuildExecutionPolicy.PREVIEW
                    : BuildExecutionPolicy.REALTIME);
            }
            InfluenceFrame frame = new InfluenceFrame();
            if (sequencer != null) {
                sequencer.contributeExistenceMutations(
                    frame,
                    timeSeconds,
                    pos -> world.getOrDefault(pos, Blocks.AIR.getDefaultState()),
                    pos -> true
                );
            }
            for (var mutation : frame.getWorldMutations()) {
				world.put(mutation.pos(), mutation.toState());
			}
		}

		@Override
		public void onCompiledGlobalEvent(CompiledGlobalEvent event) {}

		@Override
		public com.beatblock.timeline.playback.WorldReconstructReason consumePendingWorldReconstructReason() {
			return null;
		}

		@Override
		public void onWorldReconstructStarting(
			com.beatblock.timeline.playback.@org.jspecify.annotations.Nullable WorldReconstructReason reason,
			double targetTimeSeconds
		) {
			var engine = context.blockAnimationEngine();
			if (engine != null) {
				double roundStart = Double.isFinite(targetTimeSeconds) ? Math.max(0.0, targetTimeSeconds) : 0.0;
				engine.resetPlayRound(roundStart);
				if (reason == com.beatblock.timeline.playback.WorldReconstructReason.LOOP) {
					engine.markLoopRestart();
				}
			}
		}

		@Override
		public void resetTimelineAnimationScheduling() {}
	}
}
