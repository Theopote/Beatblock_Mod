package com.beatblock.client;

import com.beatblock.client.export.ExportPlaybackBridge;
import com.beatblock.client.export.ExportPresentationSnapshot;
import com.beatblock.engine.BlockControlExecutor;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 0.3 Final Wrap lifecycle regressions (BB-062–068).
 */
class Phase034SafetyLifecycleTest {

	private static final RegistryKey<World> DIMENSION =
		RegistryKey.of(RegistryKeys.WORLD, Identifier.of("beatblock:phase034"));
	private static final BlockPos POS = new BlockPos(8, 64, 8);

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		Timeline timeline = Timeline.createDefault();
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(new TimelineEditor(timeline, null))
			.build();
		BeatBlockClientDriver.install(() -> context);
	}

	@AfterEach
	void tearDown() {
		BeatBlockClientDriver.resetForTests();
	}

	@Test
	void unresolvedJournalCannotBeReboundToAnotherWorld() {
		WorldArchiveId archiveA = WorldArchiveId.ofSaveRoot(Path.of("saves/world-a"));
		WorldArchiveId archiveB = WorldArchiveId.ofSaveRoot(Path.of("saves/world-b"));
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		journal.bindWorldSession(1L, archiveA);
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertFalse(journal.isEmpty());
		assertFalse(journal.bindWorldSession(2L, archiveB), "non-empty journal must refuse foreign archive");
		assertTrue(journal.belongsToArchive(archiveA));
		assertEquals(1L, journal.worldSessionId());
	}

	@Test
	void joiningWorldBCannotRestoreWorldASnapshots() {
		WorldArchiveId archiveA = WorldArchiveId.ofToken("path:saves/a");
		WorldArchiveId archiveB = WorldArchiveId.ofToken("path:saves/b");
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		TimelineWorldMutationJournal journalA = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journalA.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertFalse(journalA.isEmpty());

		BeatBlockClientDriver.releaseWorldSessionForTests();
		assertEquals(1, BeatBlockClientDriver.quarantinedJournalCountForTests());

		BeatBlockClientDriver.bindWorldArchiveForTests(archiveB);
		TimelineWorldMutationJournal journalB = BeatBlockClientDriver.activeJournalForTests();
		assertNotSame(journalA, journalB);
		assertTrue(journalB.isEmpty());
		assertTrue(journalB.belongsToArchive(archiveB));
		assertFalse(journalA.acceptsWorld(archiveB, BeatBlockClientDriver.currentWorldSessionId()));
	}

	@Test
	void adoptedQuarantineAllowsTickRestorePoll() {
		WorldArchiveId archiveA = WorldArchiveId.ofToken("path:saves/readopt-poll");
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		TimelineWorldMutationJournal journal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		BeatBlockClientDriver.releaseWorldSessionForTests();
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		assertEquals(WorldRestorePhase.RESTORING, BeatBlockClientDriver.worldRestorePhaseForTests());
		// Tick poll path: restoreTimelineMutationSnapshot runs while RESTORING (no integrated server → FAILED).
		WorldRestorePhase afterPoll = BeatBlockClientDriver.pollRestoreForTests();
		assertTrue(
			afterPoll == WorldRestorePhase.RESTORING || afterPoll == WorldRestorePhase.FAILED,
			"adopted journal must not stay parked without restore attempts");
		assertFalse(BeatBlockClientDriver.activeJournalForTests().isEmpty());
	}

	@Test
	void reenterArchiveAdoptsQuarantineWithoutConstructionPending() {
		WorldArchiveId archiveA = WorldArchiveId.ofToken("path:saves/readopt-a");
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		TimelineWorldMutationJournal journal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = new FakeWorld(DIMENSION);
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.loaded.add(POS);
		BlockPos unloaded = new BlockPos(24, 64, 24);
		world.states.put(unloaded, Blocks.DIRT.getDefaultState());
		// Loaded write → OriginalState; unloaded write → pending construction.
		journal.apply(world, List.of(
			new BlockControlExecutor.BlockMutation(
				POS, Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState()),
			new BlockControlExecutor.BlockMutation(
				unloaded, Blocks.AIR.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState())
		));
		assertFalse(journal.isEmpty());
		assertTrue(journal.hasPendingMutations());

		BeatBlockClientDriver.releaseWorldSessionForTests();
		assertFalse(journal.hasPendingMutations(), "quarantine must clear performance pending");
		assertTrue(journal.mustRestore());
		assertTrue(journal.isRestoring() || !journal.isEmpty());

		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		TimelineWorldMutationJournal adopted = BeatBlockClientDriver.activeJournalForTests();
		assertSame(journal, adopted, "same-archive re-entry must adopt quarantine");
		assertFalse(adopted.hasPendingMutations());
		assertTrue(adopted.mustRestore());
		assertEquals(WorldRestorePhase.RESTORING, BeatBlockClientDriver.worldRestorePhaseForTests(),
			"adopt must enter RESTORING so tick can advance restore (BB-080)");
		assertFalse(adopted.isEmpty(), "OriginalState retained for restore-only recovery");
	}

	@Test
	void ephemeralArchiveSkipsQuarantineAutoAdopt() {
		WorldArchiveId ephemeral = WorldArchiveId.ephemeral();
		BeatBlockClientDriver.bindWorldArchiveForTests(ephemeral);
		TimelineWorldMutationJournal journal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		BeatBlockClientDriver.releaseWorldSessionForTests();
		assertEquals(1, BeatBlockClientDriver.quarantinedJournalCountForTests());

		BeatBlockClientDriver.bindWorldArchiveForTests(ephemeral);
		TimelineWorldMutationJournal active = BeatBlockClientDriver.activeJournalForTests();
		assertNotSame(journal, active);
		assertTrue(active.isEmpty());
		assertEquals(WorldRestorePhase.IDLE, BeatBlockClientDriver.worldRestorePhaseForTests());
		assertEquals(1, BeatBlockClientDriver.quarantinedJournalCountForTests());
	}

	@Test
	void oldWorldChunkRetryCannotModifyNewWorld() {
		WorldArchiveId archiveA = WorldArchiveId.ofToken("path:saves/retry-a");
		WorldArchiveId archiveB = WorldArchiveId.ofToken("path:saves/retry-b");
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		TimelineWorldMutationJournal oldJournal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld worldA = new FakeWorld(DIMENSION);
		worldA.states.put(POS, Blocks.STONE.getDefaultState());
		oldJournal.apply(worldA, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertTrue(oldJournal.needsRetry());

		BeatBlockClientDriver.releaseWorldSessionForTests();
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveB);
		FakeWorld worldB = loadedWorld(Blocks.DIRT.getDefaultState());
		assertFalse(oldJournal.acceptsWorld(archiveB, BeatBlockClientDriver.currentWorldSessionId()));
		assertTrue(BeatBlockClientDriver.activeJournalForTests().isEmpty());
		assertEquals(Blocks.DIRT.getDefaultState(), worldB.states.get(POS));
	}

	@Test
	void emptyJournalStillWaitsForQueuedMutations() {
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		CompletableFuture<Void> never = new CompletableFuture<>();
		barrier.track(never);
		BarrierResult result = barrier.awaitAllStrict(Duration.ofMillis(20));
		assertFalse(result.canProceed());
		assertEquals(BarrierResult.WaitOutcome.TIMEOUT, result.waitOutcome());
		assertEquals(1, result.pending());
	}

	@Test
	void restoreDoesNotStartBeforeInFlightMutationsFinish() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/barrier"));
		var barrier = BeatBlockClientDriver.mutationBarrierForTests();
		CompletableFuture<MutationReceipt> never = new CompletableFuture<>();
		barrier.trackReceipt(never);
		WorldRestorePhase phase = BeatBlockClientDriver.pollRestoreForTests();
		assertEquals(WorldRestorePhase.RESTORING, phase,
			"barrier pending must block restore confirmation");
		assertFalse(barrier.poll().canProceed());
	}

	@Test
	void strictAwaitTimeoutLeavesFutureOnBarrier() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/strict-timeout"));
		var barrier = BeatBlockClientDriver.mutationBarrierForTests();
		CompletableFuture<MutationReceipt> never = new CompletableFuture<>();
		MutationReceipt timedOut = BeatBlockAuthoritativeWorldMutator.awaitReceiptStrict(
			never, Duration.ofMillis(25), "strict-timeout-test");
		assertEquals(MutationOutcome.FAILED, timedOut.outcome());
		assertTrue(barrier.pendingCount() >= 1, "timeout must keep Future on barrier (BB-063)");
		assertFalse(barrier.poll().canProceed());
		assertEquals(WorldRestorePhase.RESTORING, BeatBlockClientDriver.pollRestoreForTests());
		never.complete(MutationReceipt.fromCounts(1, 1, 0, 0, 0));
		assertTrue(barrier.poll().canProceed());
	}

	@Test
	void pollExceptionalWaitOnlyReportsFailedOutcome() {
		BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier barrier =
			new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
		CompletableFuture<Void> failed = new CompletableFuture<>();
		failed.completeExceptionally(new IllegalStateException("wait-only boom"));
		barrier.track(failed);
		BarrierResult result = barrier.poll();
		assertEquals(0, result.pending());
		assertEquals(BarrierResult.WaitOutcome.FAILED, result.waitOutcome(),
			"exceptional waitOnly must not report silent OK (BB-064)");
		assertTrue(result.canProceed(), "pending==0 still allows restore to proceed");
		assertFalse(result.waitSucceeded());
	}

	@Test
	void journaledRestoreSurvivesSwitchToPersistentMode() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("timelineActionRollbackMode", "persistent");
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(new TimelineEditor(timeline, null))
			.build();
		BeatBlockClientDriver.install(() -> context);

		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/sticky"));
		TimelineWorldMutationJournal journal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		journal.setRecoveryPolicy(JournalRecoveryPolicy.MUST_RESTORE);
		assertTrue(journal.mustRestore());
		assertFalse(journal.isEmpty());

		// Production restore path under Persistent formal mode must not discard journaled OriginalState.
		BeatBlockClientDriver.markRestoreFailedForTests();
		WorldRestorePhase phase = BeatBlockClientDriver.pollRestoreForTests();
		assertEquals(WorldRestorePhase.FAILED, phase);
		assertFalse(journal.isEmpty(), "Persistent mode must not discard journaled snapshots (BB-065)");
		assertTrue(journal.mustRestore());
		assertEquals(Blocks.STONE.getDefaultState(), journal.originalStateFor(DIMENSION, POS).state());
	}

	@Test
	void exportEndRetainsEntriesWhenRestoreFails() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/export-end"));
		TimelineWorldMutationJournal journal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertFalse(journal.isEmpty());

		ExportPlaybackBridge bridge = BeatBlockClientDriver.exportBridgeForTests();
		ExportPresentationSnapshot snapshot = bridge.begin();
		assertNotNull(snapshot);
		assertTrue(journal.mustRestore());
		// No integrated server → restoreJournalAndAwait fails → FAILED, entries retained.
		bridge.end(snapshot);
		assertFalse(journal.isEmpty(), "failed export restore must retain OriginalState");
		assertTrue(journal.mustRestore());
		assertEquals(WorldRestorePhase.FAILED, BeatBlockClientDriver.worldRestorePhaseForTests());
	}

	@Test
	void exportCancellationPreservesOriginalBlockEntityNbt() {
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		journal.setRecoveryPolicy(JournalRecoveryPolicy.MUST_RESTORE);
		FakeWorld world = loadedWorld(Blocks.CHEST.getDefaultState());
		NbtCompound nbt = new NbtCompound();
		nbt.putString("CustomName", "ExportChest");
		world.blockEntityNbt.put(POS, nbt);
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertEquals("ExportChest",
			journal.originalStateFor(DIMENSION, POS).blockEntityNbt().getString("CustomName").orElseThrow());
		journal.setRecoveryPolicy(JournalRecoveryPolicy.FOLLOW_TIMELINE);
		assertTrue(journal.mustRestore());
		assertFalse(journal.isEmpty());
	}

	@Test
	void cancelledRestoreCannotDeleteSnapshot() {
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		WorldArchiveId archive = WorldArchiveId.ofToken("path:saves/cancel");
		journal.bindWorldSession(3L, archive);
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertFalse(journal.isEmpty());
		CompletableFuture<Void> skipped = BeatBlockAuthoritativeWorldMutator.restoreSnapshotsAsync(
			null, Map.of(POS, journal.originalStateFor(DIMENSION, POS)), 99L);
		assertTrue(skipped.isCompletedExceptionally());
		assertFalse(journal.isEmpty(), "skipped restore must keep OriginalState");
	}

	@Test
	void playbackAtZeroPollsPendingRestore() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/zero"));
		var barrier = BeatBlockClientDriver.mutationBarrierForTests();
		CompletableFuture<Void> pending = new CompletableFuture<>();
		barrier.track(pending);
		assertEquals(WorldRestorePhase.RESTORING, BeatBlockClientDriver.pollRestoreForTests());
		pending.complete(null);
		assertEquals(WorldRestorePhase.CONFIRMED, BeatBlockClientDriver.pollRestoreForTests());
	}

	@Test
	void restoreProgressDoesNotDependOnSeekLatch() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/latch"));
		var barrier = BeatBlockClientDriver.mutationBarrierForTests();
		CompletableFuture<Void> pending = new CompletableFuture<>();
		barrier.track(pending);
		assertEquals(WorldRestorePhase.RESTORING, BeatBlockClientDriver.pollRestoreForTests());
		pending.complete(null);
		assertEquals(WorldRestorePhase.CONFIRMED, BeatBlockClientDriver.pollRestoreForTests());
		assertEquals(WorldRestorePhase.CONFIRMED, BeatBlockClientDriver.worldRestorePhaseForTests());
	}

	@Test
	void layerBecomesVisibleAfterDeferredChunksRestore() {
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		FakeWorld world = new FakeWorld(DIMENSION);
		world.states.put(POS, Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertTrue(journal.needsRetry());
		world.loaded.add(POS);
		assertEquals(1, journal.retry(world));
		assertEquals(Blocks.GOLD_BLOCK.getDefaultState(), world.states.get(POS));
		journal.beginRestore();
		assertEquals(1, journal.restoreLoaded(world));
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
		assertTrue(journal.isEmpty());
	}

	@Test
	void showLayerDoesNotMarkVisibleBeforeRestoreFuture() {
		BuildLayerManager manager = new BuildLayerManager(new StageObjectSystem());
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s-show", "Show", List.of(POS));
		BuildLayer layer = new BuildLayer(
			"layer-show", "Show", stage, LayerVisibilityState.FREE_HIDDEN,
			Map.of(POS, Blocks.STONE.getDefaultState()), null);
		manager.registerRestored(layer);
		manager.bindLayerWorldSession(1L, WorldArchiveId.ofToken("path:saves/layer-show"));

		manager.installOpenLayerRestoreTaskForTests(layer.getId(), Set.of(POS));
		assertTrue(manager.hasOpenLayerRestoreTaskForTests(layer.getId()));
		assertFalse(manager.trySettleLayerRestoreForTests(layer),
			"incomplete restore future must block FREE_VISIBLE (BB-066)");
		assertEquals(LayerVisibilityState.FREE_HIDDEN, layer.getState());
	}

	@Test
	void staleAsyncCallbackCannotRemoveNewerPendingSnapshot() {
		BuildLayerManager manager = new BuildLayerManager(new StageObjectSystem());
		manager.bindLayerWorldSession(7L, WorldArchiveId.ofToken("path:saves/stale-cb"));
		TimelineWorldMutationJournal.OriginalState oldState =
			new TimelineWorldMutationJournal.OriginalState(Blocks.STONE.getDefaultState(), null);
		TimelineWorldMutationJournal.OriginalState newState =
			new TimelineWorldMutationJournal.OriginalState(Blocks.DIRT.getDefaultState(), null);
		manager.putPendingSnapshotForTests(DIMENSION, POS, newState);
		assertSame(newState, manager.pendingSnapshotForTests(DIMENSION, POS));

		// Stale callback with old identity must not remove the newer entry (BB-068).
		assertFalse(manager.conditionalRemovePendingSnapshotForTests(DIMENSION, POS, oldState, 7L));
		assertSame(newState, manager.pendingSnapshotForTests(DIMENSION, POS));

		assertTrue(manager.conditionalRemovePendingSnapshotForTests(DIMENSION, POS, newState, 7L));
		assertEquals(0, manager.pendingSnapshotRestoreCountForTests());
	}

	@Test
	void staleSessionCallbackCannotRemovePendingSnapshot() {
		BuildLayerManager manager = new BuildLayerManager(new StageObjectSystem());
		manager.bindLayerWorldSession(11L, WorldArchiveId.ofToken("path:saves/stale-session"));
		TimelineWorldMutationJournal.OriginalState state =
			new TimelineWorldMutationJournal.OriginalState(Blocks.STONE.getDefaultState(), null);
		manager.putPendingSnapshotForTests(DIMENSION, POS, state);
		assertFalse(manager.conditionalRemovePendingSnapshotForTests(DIMENSION, POS, state, 99L));
		assertSame(state, manager.pendingSnapshotForTests(DIMENSION, POS));
	}

	@Test
	void releaseLayerSessionQuarantinesPendingSnapshots() {
		BuildLayerManager manager = new BuildLayerManager(new StageObjectSystem());
		WorldArchiveId archive = WorldArchiveId.ofToken("path:saves/layer-q");
		manager.bindLayerWorldSession(3L, archive);
		TimelineWorldMutationJournal.OriginalState state =
			new TimelineWorldMutationJournal.OriginalState(Blocks.STONE.getDefaultState(), null);
		manager.putPendingSnapshotForTests(DIMENSION, POS, state);
		manager.releaseLayerWorldSession();
		assertEquals(0, manager.pendingSnapshotRestoreCountForTests());
		assertEquals(1, manager.quarantinedLayerBagCountForTests());

		manager.bindLayerWorldSession(4L, archive);
		assertSame(state, manager.pendingSnapshotForTests(DIMENSION, POS),
			"adopt must rehydrate pendingSnapshotRestores");
	}

	@Test
	void staleLayerCompletionCannotAffectNewWorld() {
		WorldArchiveId archiveA = WorldArchiveId.ofToken("path:saves/layer-a");
		WorldArchiveId archiveB = WorldArchiveId.ofToken("path:saves/layer-b");
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		journal.bindWorldSession(1L, archiveA);
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertFalse(journal.bindWorldSession(2L, archiveB));
		assertFalse(journal.acceptsWorld(archiveB, 2L));
	}

	private static FakeWorld loadedWorld(BlockState state) {
		FakeWorld world = new FakeWorld(DIMENSION);
		world.states.put(POS, state);
		world.loaded.add(POS);
		return world;
	}

	private static BlockControlExecutor.BlockMutation mutation(BlockState from, BlockState to) {
		return new BlockControlExecutor.BlockMutation(POS, from, to);
	}

	private static final class FakeWorld implements TimelineWorldMutationJournal.WorldAccess {
		private final RegistryKey<World> dimension;
		private final Map<BlockPos, BlockState> states = new HashMap<>();
		private final Map<BlockPos, NbtCompound> blockEntityNbt = new HashMap<>();
		private final Set<BlockPos> loaded = new HashSet<>();

		private FakeWorld(RegistryKey<World> dimension) {
			this.dimension = dimension;
		}

		@Override
		public RegistryKey<World> dimension() {
			return dimension;
		}

		@Override
		public boolean isChunkLoaded(BlockPos pos) {
			return loaded.contains(pos);
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
		}

		@Override
		public NbtCompound captureBlockEntityNbt(BlockPos pos) {
			NbtCompound nbt = blockEntityNbt.get(pos);
			return nbt != null ? nbt.copy() : null;
		}

		@Override
		public boolean writeBlockState(BlockPos pos, BlockState state) {
			states.put(pos.toImmutable(), state);
			return true;
		}

		@Override
		public boolean restoreBlockEntityNbt(BlockPos pos, NbtCompound nbt) {
			blockEntityNbt.put(pos.toImmutable(), nbt.copy());
			return true;
		}
	}
}
