package com.beatblock.client;

import com.beatblock.engine.BlockControlExecutor;
import com.beatblock.testutil.MinecraftTestBootstrap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;


class TimelineWorldMutationJournalTest {

	private static final RegistryKey<World> DIMENSION =
		RegistryKey.of(RegistryKeys.WORLD, Identifier.of("beatblock:journal-test"));
	private static final BlockPos POS = new BlockPos(3, 64, 5);

	private TimelineWorldMutationJournal journal;
	private FakeWorld world;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		journal = new TimelineWorldMutationJournal();
		world = new FakeWorld(DIMENSION);
	}

	@Test
	void capturesAuthoritativeStateInsteadOfSuppliedFromState() {
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.loaded.add(POS);

		assertEquals(1, journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState()))));
		assertEquals(Blocks.GOLD_BLOCK.getDefaultState(), world.states.get(POS));

		journal.beginRestore();
		assertEquals(1, journal.restoreLoaded(world));
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
		assertTrue(journal.isEmpty());
	}

	@Test
	void preservesFirstOriginalAcrossRepeatedMutations() {
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.loaded.add(POS);

		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		journal.apply(world, List.of(mutation(Blocks.STONE.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState())));
		assertEquals(Blocks.DIAMOND_BLOCK.getDefaultState(), world.states.get(POS));

		journal.beginRestore();
		journal.restoreLoaded(world);
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
	}

	@Test
	void queuesUnloadedMutationAndCapturesStateWhenChunkLoads() {
		world.states.put(POS, Blocks.STONE.getDefaultState());

		assertEquals(0, journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState()))));
		assertTrue(journal.needsRetry());
		assertEquals(1, journal.size());

		world.loaded.add(POS);
		assertEquals(1, journal.retry(world));
		assertEquals(Blocks.GOLD_BLOCK.getDefaultState(), world.states.get(POS));

		journal.beginRestore();
		journal.restoreLoaded(world);
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
	}

	@Test
	void retainsUnloadedRestoreUntilChunkLoads() {
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.loaded.add(POS);
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));

		world.loaded.remove(POS);
		journal.beginRestore();
		assertEquals(0, journal.restoreLoaded(world));
		assertTrue(journal.hasPendingRestores());

		world.loaded.add(POS);
		assertEquals(1, journal.retry(world));
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
		assertFalse(journal.hasPendingRestores());
	}

	@Test
	void restoreDropsPendingMutationThatNeverReachedTheWorld() {
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));

		journal.beginRestore();
		assertEquals(0, journal.restoreLoaded(world));
		assertTrue(journal.isEmpty());
		assertFalse(journal.needsRetry());
	}

	@Test
	void restoringRejectsNewPerformanceMutationsAndKeepsOriginalState() {
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.loaded.add(POS);
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertEquals(Blocks.GOLD_BLOCK.getDefaultState(), world.states.get(POS));

		journal.beginRestore();
		MutationReceipt rejected = journal.applyWithReceipt(
			world,
			List.of(mutation(Blocks.GOLD_BLOCK.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState())));
		assertEquals(MutationOutcome.CANCELLED, rejected.outcome());
		assertEquals(Blocks.GOLD_BLOCK.getDefaultState(), world.states.get(POS), "rejected write must not mutate world");

		assertEquals(1, journal.restoreLoaded(world));
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
		assertTrue(journal.isEmpty());
	}

	@Test
	void worldSessionMismatchIsRejectedByAcceptsWorldSession() {
		WorldArchiveId archive = WorldArchiveId.ofToken("path:saves/journal-test");
		journal.bindWorldSession(7L, archive);
		assertTrue(journal.isBoundTo(7L));
		assertFalse(journal.acceptsWorldSession(8L));
		assertTrue(journal.acceptsWorldSession(7L));
		journal.discardAndUnbind();
		assertTrue(journal.acceptsWorldSession(0L));
		assertFalse(journal.acceptsWorldSession(99L));
	}

	@Test
	void pendingOnlyJournalCanAcceptWritesAfterRestore() {
		assertEquals(0, journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState()))));
		assertTrue(journal.needsRetry());
		journal.beginRestore();
		assertTrue(journal.isEmpty());
		assertFalse(journal.needsRetry());
		world.loaded.add(POS);
		world.states.put(POS, Blocks.STONE.getDefaultState());
		MutationReceipt after = journal.applyWithReceipt(
			world,
			List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState())));
		assertEquals(MutationOutcome.APPLIED, after.outcome());
		assertEquals(Blocks.DIAMOND_BLOCK.getDefaultState(), world.states.get(POS));
	}

	@Test
	void preservesBlockEntityNbtByValue() {
		world.states.put(POS, Blocks.CHEST.getDefaultState());
		world.loaded.add(POS);
		NbtCompound original = new NbtCompound();
		original.putString("CustomName", "Original chest");
		world.blockEntityNbt.put(POS, original);

		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		original.putString("CustomName", "Changed later");
		journal.beginRestore();
		journal.restoreLoaded(world);

		assertEquals("Original chest", world.blockEntityNbt.get(POS).getString("CustomName").orElseThrow());
	}

	@Test
	void failedBlockEntityRestoreRemainsPending() {
		world.states.put(POS, Blocks.CHEST.getDefaultState());
		world.loaded.add(POS);
		world.blockEntityNbt.put(POS, new NbtCompound());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));

		world.failNbtRestore = true;
		journal.beginRestore();
		assertEquals(0, journal.restoreLoaded(world));
		assertTrue(journal.hasPendingRestores());

		world.failNbtRestore = false;
		assertEquals(1, journal.retry(world));
		assertTrue(journal.isEmpty());
	}

	@Test
	void retryOnlyAppliesMutationsForTheRequestedDimension() {
		FakeWorld other = new FakeWorld(
			RegistryKey.of(RegistryKeys.WORLD, Identifier.of("beatblock:other-journal-test")));
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		journal.apply(other, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState())));

		world.loaded.add(POS);
		assertEquals(1, journal.retry(world));
		assertEquals(2, journal.size());
		assertTrue(other.states.isEmpty());
		assertTrue(journal.dimensions().contains(other.dimension()));
	}

	@Test
	void exposesOriginalStateForLateChunkCaptureByValue() {
		world.states.put(POS, Blocks.CHEST.getDefaultState());
		world.loaded.add(POS);
		NbtCompound original = new NbtCompound();
		original.putString("CustomName", "Original chest");
		world.blockEntityNbt.put(POS, original);
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));

		TimelineWorldMutationJournal.OriginalState captured = journal.originalStateFor(DIMENSION, POS);
		assertNotNull(captured);
		NbtCompound capturedNbt = java.util.Objects.requireNonNull(captured.blockEntityNbt());
		capturedNbt.putString("CustomName", "Changed copy");
		assertEquals("Original chest", java.util.Objects.requireNonNull(
			java.util.Objects.requireNonNull(journal.originalStateFor(DIMENSION, POS)).blockEntityNbt())
			.getString("CustomName").orElseThrow());
	}

	@Test
	void restorePositionsCancelsPendingIntentThatNeverReachedWorld() {
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));

		assertEquals(0, journal.restorePositions(world, List.of(POS)));
		assertTrue(journal.isEmpty());
		assertFalse(journal.needsRetry());
	}

	@Test
	void restorePositionsLeavesUnrelatedMutationsTracked() {
		BlockPos other = POS.add(1, 0, 0);
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.states.put(other, Blocks.DIRT.getDefaultState());
		world.loaded.add(POS);
		world.loaded.add(other);
		journal.apply(world, List.of(
			mutation(POS, Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState()),
			mutation(other, Blocks.AIR.getDefaultState(), Blocks.DIAMOND_BLOCK.getDefaultState())
		));

		assertEquals(1, journal.restorePositions(world, List.of(POS)));
		assertEquals(Blocks.STONE.getDefaultState(), world.states.get(POS));
		assertEquals(Blocks.DIAMOND_BLOCK.getDefaultState(), world.states.get(other));
		assertEquals(1, journal.size());
		assertTrue(journal.tracksPosition(DIMENSION, other));
		assertFalse(journal.tracksPosition(DIMENSION, POS));
	}

	@Test
	void unloadedChunkProducesDeferredReceipt() {
		world.states.put(POS, Blocks.STONE.getDefaultState());
		MutationReceipt receipt = journal.applyWithReceipt(
			world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertEquals(MutationOutcome.DEFERRED, receipt.outcome());
		assertEquals(1, receipt.requested());
		assertEquals(0, receipt.applied());
		assertEquals(1, receipt.deferred());
		assertEquals(0, receipt.failed());
	}

	@Test
	void alreadySatisfiedMutationDoesNotCountAsFailure() {
		world.states.put(POS, Blocks.GOLD_BLOCK.getDefaultState());
		world.loaded.add(POS);
		MutationReceipt receipt = journal.applyWithReceipt(
			world, List.of(mutation(Blocks.STONE.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertEquals(MutationOutcome.APPLIED, receipt.outcome());
		assertEquals(1, receipt.alreadySatisfied());
		assertEquals(0, receipt.applied());
		assertEquals(0, receipt.failed());
		assertTrue(receipt.isStrictSuccess());
	}

	@Test
	void rejectedBlockWriteProducesFailedReceipt() {
		world.states.put(POS, Blocks.STONE.getDefaultState());
		world.loaded.add(POS);
		world.failWrite = true;
		MutationReceipt receipt = journal.applyWithReceipt(
			world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));
		assertEquals(MutationOutcome.FAILED, receipt.outcome());
		assertEquals(1, receipt.failed());
		assertEquals(0, receipt.applied());
	}

	@Test
	void failedPositionNbtRestoreRemainsVisibleToCompletionBarrier() {
		world.states.put(POS, Blocks.CHEST.getDefaultState());
		world.loaded.add(POS);
		world.blockEntityNbt.put(POS, new NbtCompound());
		journal.apply(world, List.of(mutation(Blocks.AIR.getDefaultState(), Blocks.GOLD_BLOCK.getDefaultState())));

		world.failNbtRestore = true;
		assertEquals(0, journal.restorePositions(world, List.of(POS)));
		assertTrue(journal.hasLoadedRestores(world));

		world.failNbtRestore = false;
		assertEquals(1, journal.retry(world));
		assertFalse(journal.hasLoadedRestores(world));
		assertTrue(journal.isEmpty());
	}

	private static BlockControlExecutor.BlockMutation mutation(BlockState from, BlockState to) {
		return mutation(POS, from, to);
	}

	private static BlockControlExecutor.BlockMutation mutation(BlockPos pos, BlockState from, BlockState to) {
		return new BlockControlExecutor.BlockMutation(pos, from, to);
	}

	private static final class FakeWorld implements TimelineWorldMutationJournal.WorldAccess {
		private final RegistryKey<World> dimension;
		private final Map<BlockPos, BlockState> states = new HashMap<>();
		private final Map<BlockPos, NbtCompound> blockEntityNbt = new HashMap<>();
		private final Set<BlockPos> loaded = new HashSet<>();
		private boolean failNbtRestore;
		private boolean failWrite;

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
			if (failWrite) return false;
			states.put(pos.toImmutable(), state);
			if (!state.isAir()) {
				blockEntityNbt.remove(pos);
			}
			return true;
		}

		@Override
		public boolean restoreBlockEntityNbt(BlockPos pos, NbtCompound nbt) {
			if (failNbtRestore) return false;
			blockEntityNbt.put(pos.toImmutable(), nbt.copy());
			return true;
		}
	}
}
