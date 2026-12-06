package com.beatblock.client;

import com.beatblock.engine.BlockControlExecutor;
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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 0.3.4 lifecycle regressions for world ownership, barrier completion, and recovery policy.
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
	void oldWorldChunkRetryCannotModifyNewWorld() {
		WorldArchiveId archiveA = WorldArchiveId.ofToken("path:saves/retry-a");
		WorldArchiveId archiveB = WorldArchiveId.ofToken("path:saves/retry-b");
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveA);
		TimelineWorldMutationJournal oldJournal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld worldA = new FakeWorld(DIMENSION);
		worldA.states.put(POS, Blocks.STONE.getDefaultState());
		// Leave unloaded so entry stays pending/deferred in journal.
		oldJournal.apply(worldA, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertTrue(oldJournal.needsRetry());

		BeatBlockClientDriver.releaseWorldSessionForTests();
		BeatBlockClientDriver.bindWorldArchiveForTests(archiveB);
		FakeWorld worldB = loadedWorld(Blocks.DIRT.getDefaultState());
		assertFalse(oldJournal.acceptsWorld(archiveB, BeatBlockClientDriver.currentWorldSessionId()));
		// Production chunk/tick path uses acceptsWorld before retryJournaledAsync — refuse here.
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
	void exportEndFailureRetainsRecoveryUnderPersistentMode() {
		BeatBlockClientDriver.bindWorldArchiveForTests(WorldArchiveId.ofToken("path:saves/export"));
		TimelineWorldMutationJournal journal = BeatBlockClientDriver.activeJournalForTests();
		FakeWorld world = loadedWorld(Blocks.STONE.getDefaultState());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		BeatBlockClientDriver.markMustRestoreForTests();
		assertTrue(journal.mustRestore());

		// Simulate Persistent-mode discard attempt while MUST_RESTORE is sticky.
		journal.setRecoveryPolicy(JournalRecoveryPolicy.FOLLOW_TIMELINE);
		assertTrue(journal.mustRestore(), "MUST_RESTORE must stay sticky");
		assertFalse(journal.isEmpty());
		TimelineWorldMutationJournal.OriginalState original = journal.originalStateFor(DIMENSION, POS);
		assertEquals(Blocks.STONE.getDefaultState(), original.state());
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
		// Session mismatch path must not look like success for callers that delete snapshots.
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
		// Tick-level poll path (no Seek latch): still advances after barrier clears.
		assertEquals(WorldRestorePhase.RESTORING, BeatBlockClientDriver.pollRestoreForTests());
		pending.complete(null);
		assertEquals(WorldRestorePhase.CONFIRMED, BeatBlockClientDriver.pollRestoreForTests());
		assertEquals(WorldRestorePhase.CONFIRMED, BeatBlockClientDriver.worldRestorePhaseForTests());
	}

	@Test
	void layerBecomesVisibleAfterDeferredChunksRestore() {
		// Unloaded → loaded: deferred write applies; then restore clears OriginalState.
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
