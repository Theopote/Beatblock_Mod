package com.beatblock.client;

import com.beatblock.client.export.ExportPlaybackBridge;
import com.beatblock.client.export.FramePreparationStatus;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.network.WorldMutationTransport;
import com.beatblock.network.WorldMutationTransportRegistry;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.playback.CompiledStageEvent;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 0.4 capability / reporting / reclaim / restore-retry regressions.
 */
class Phase04NetworkBoundaryTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		WorldMutationTransportRegistry.clearRemoteTransport();
		AuthoritativeConstructionGate.onWorldSessionChanged(null);
		Timeline timeline = Timeline.createDefault();
		BlockAnimationEngine engine = new BlockAnimationEngine();
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(new TimelineEditor(timeline, null))
			.blockAnimationEngine(engine)
			.build();
		BeatBlockClientDriver.install(() -> context);
	}

	@AfterEach
	void tearDown() {
		WorldMutationTransportRegistry.clearRemoteTransport();
		BeatBlockClientDriver.resetForTests();
	}

	@Test
	void unavailableWorldCannotReportApplied() {
		AtomicReference<String> status = new AtomicReference<>();
		StageEventDispatcher dispatcher = new StageEventDispatcher(reportingHost(status), () -> false);
		TimelineAnimationEvent event = clearEvent("place-unavail");
		dispatcher.apply(event, null, false, new double[] {0.0}, 120.0);
		assertEquals("UNSUPPORTED", status.get());
		assertNotEquals("APPLIED", status.get());
	}

	@Test
	void remoteWorldCannotStartAuthoritativeConstruction() {
		WorldMutationTransportRegistry.registerRemoteTransport(WorldMutationTransport.UNAVAILABLE_TRANSPORT);
		// Registry remote present without integrated server → dedicated unsupported / unavailable.
		WorldMutationCapability capability = WorldMutationCapability.resolve(null);
		assertFalse(capability.allowsAuthoritativeWrites());
		assertTrue(capability == WorldMutationCapability.DEDICATED_UNSUPPORTED
			|| capability == WorldMutationCapability.UNAVAILABLE);

		AtomicReference<String> status = new AtomicReference<>();
		StageEventDispatcher dispatcher = new StageEventDispatcher(reportingHost(status), () -> false);
		dispatcher.apply(clearEvent("remote-clear"), null, false, new double[] {0.0}, 120.0);
		assertEquals("UNSUPPORTED", status.get());
	}

	@Test
	void remoteWorldAllowsLocalPreview() {
		AtomicReference<String> status = new AtomicReference<>();
		StageEventDispatcher dispatcher = new StageEventDispatcher(reportingHost(status), () -> false);
		dispatcher.apply(clearEvent("preview-ok"), null, true, new double[] {0.0}, 120.0);
		// No client world in unit tests → SKIPPED no-world is acceptable for preview planning;
		// must not claim APPLIED.
		assertNotEquals("APPLIED", status.get());
		assertTrue(
			"PREVIEW".equals(status.get())
				|| "SKIPPED".equals(status.get())
				|| "UNSUPPORTED".equals(status.get()));
	}

	@Test
	void unavailableBuildLayerMutationDoesNotConfirmHidden() {
		BuildLayerManager manager = new BuildLayerManager(new StageObjectSystem());
		BlockPos pos = new BlockPos(0, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "L", List.of(pos));
		BuildLayer layer = new BuildLayer(
			"layer-1", "Layer", stage, LayerVisibilityState.FREE_VISIBLE,
			Map.of(pos, Blocks.STONE.getDefaultState()), null);
		manager.registerRestored(layer);
		assertFalse(manager.hideLayer(layer, null));
		assertEquals(LayerVisibilityState.FREE_VISIBLE, layer.getState());
	}

	@Test
	void exportWithUnsupportedWorldMutationCannotCaptureFrame() {
		ExportPlaybackBridge bridge = BeatBlockClientDriver.exportBridgeForTests();
		bridge.begin();
		FramePreparationStatus status = bridge.prepareFrame(0.0);
		assertTrue(
			status == FramePreparationStatus.FAILED
				|| status == FramePreparationStatus.WAITING_FOR_WORLD,
			"unsupported / no authoritative world must not be READY for capture");
		assertNotEquals(FramePreparationStatus.READY, status);
		bridge.end(null);
	}

	@Test
	void disconnectedTransportCannotAuthorizeConstruction() {
		WorldMutationTransportRegistry.clearRemoteTransport();
		assertEquals(WorldMutationCapability.UNAVAILABLE, WorldMutationCapability.resolve(null));
		assertFalse(WorldMutationCapability.resolve(null).allowsAuthoritativeWrites());
		WorldMutationTransportRegistry.registerRemoteTransport(WorldMutationTransport.UNAVAILABLE_TRANSPORT);
		assertFalse(WorldMutationCapability.resolve(null).allowsAuthoritativeWrites());
	}

	@Test
	void pendingConstructionRetryIsBlockedDuringRestore() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/phase04-retry"));
		BeatBlockClientDriver.markRestoreFailedForTests();
		assertTrue(BeatBlockClientDriver.blocksPerformanceMutationRetryForTests());
		assertEquals(WorldRestorePhase.FAILED, BeatBlockClientDriver.worldRestorePhaseForTests());
	}

	@Test
	void completedMutationFuturesAreReclaimedDuringPlayback() {
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		CompletableFuture<MutationReceipt> done = CompletableFuture.completedFuture(
			MutationReceipt.fromCounts(2, 2, 0, 0, 0));
		CompletableFuture<MutationReceipt> pending = new CompletableFuture<>();
		barrier.trackReceipt(done);
		barrier.trackReceipt(pending);
		assertEquals(2, barrier.pendingCount());
		assertEquals(1, barrier.reclaimCompleted());
		assertEquals(1, barrier.pendingCount());
		pending.complete(MutationReceipt.fromCounts(1, 1, 0, 0, 0));
		assertEquals(0, barrier.reclaimCompleted());
		assertEquals(0, barrier.pendingCount());
	}

	private static TimelineAnimationEvent clearEvent(String id) {
		return new TimelineAnimationEvent(
			id, 0, 1, "clear", "stage-a", 1f,
			Map.of("actionMode", TimelineAnimationActionMode.CLEAR.name()));
	}

	private static StageEventDispatcher.Host reportingHost(AtomicReference<String> status) {
		return new StageEventDispatcher.Host() {
			@Override
			public BeatBlockContext ctx() {
				return BeatBlockContext.builder()
					.timeline(Timeline.createDefault())
					.blockAnimationEngine(new BlockAnimationEngine())
					.build();
			}

			@Override
			public @Nullable CompiledStageEvent resolveCompiled(TimelineAnimationEvent event) {
				return null;
			}

			@Override
			public void recordActionReport(
				TimelineAnimationEvent event,
				int mutationCount,
				String reportStatus,
				String detail
			) {
				status.set(reportStatus);
			}

			@Override
			public WorldMutationSink worldMutationSink(World world, boolean exportIsolated) {
				return WorldMutationSink.NO_OP;
			}
		};
	}
}
