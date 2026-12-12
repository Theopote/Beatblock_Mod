package com.beatblock.engine;

import com.beatblock.selection.BlockStateLookup;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledStageTarget;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Executes PLACE/CLEAR timeline control actions against world blocks.
 * ANIMATE remains handled by the animation engine path.
 */
public final class BlockControlExecutor {

	private static final Logger LOGGER = LoggerFactory.getLogger(BlockControlExecutor.class);

	private final StageObjectSystem stageObjectSystem;

	public BlockControlExecutor(StageObjectSystem stageObjectSystem) {
		this.stageObjectSystem = stageObjectSystem;
	}

	public record BlockMutation(BlockPos pos, BlockState fromState, BlockState toState) {
		public BlockMutation {
			pos = pos.toImmutable();
		}

		@Override
		public BlockPos pos() {
			return pos.toImmutable();
		}
	}

	public enum ControlSkipReason {
		NONE,
		INVALID_INPUT,
		ANIMATE_MODE,
		MISSING_TARGET,
		EMPTY_TARGET,
		NO_CHUNK_LOADED,
		NO_STATE_CHANGE
	}

	public record ControlPlan(
		TimelineAnimationActionMode actionMode,
		String targetObjectId,
		List<BlockMutation> mutations,
		List<BlockMutation> pendingMutations,
		ControlSkipReason skipReason,
		int scannedBlocks,
		int loadedBlocks
	) {
		public ControlPlan(
			TimelineAnimationActionMode actionMode,
			String targetObjectId,
			List<BlockMutation> mutations,
			ControlSkipReason skipReason,
			int scannedBlocks,
			int loadedBlocks
		) {
			this(actionMode, targetObjectId, mutations, List.of(), skipReason, scannedBlocks, loadedBlocks);
		}

		public ControlPlan {
			mutations = mutations != null ? List.copyOf(mutations) : List.of();
			pendingMutations = pendingMutations != null ? List.copyOf(pendingMutations) : List.of();
		}

		@Override
		public List<BlockMutation> mutations() {
			return List.copyOf(mutations);
		}

		@Override
		public List<BlockMutation> pendingMutations() {
			return List.copyOf(pendingMutations);
		}

		public List<BlockMutation> allMutations() {
			if (pendingMutations.isEmpty()) return mutations();
			if (mutations.isEmpty()) return pendingMutations();
			List<BlockMutation> all = new ArrayList<>(mutations.size() + pendingMutations.size());
			all.addAll(mutations);
			all.addAll(pendingMutations);
			return List.copyOf(all);
		}

		public boolean hasMutations() {
			return !mutations.isEmpty() || !pendingMutations.isEmpty();
		}

		/**
		 * 是否有部分方块因区块未加载而跳过。
		 */
		public boolean hasUnloadedChunks() {
			return scannedBlocks > loadedBlocks;
		}

		/**
		 * 获取跳过的方块数量。
		 */
		public int getSkippedBlockCount() {
			return scannedBlocks - loadedBlocks;
		}
	}

	public List<BlockMutation> planMutations(World world, TimelineAnimationEvent event) {
		return plan(world, event).mutations();
	}

	public List<BlockMutation> planMutations(World world, CompiledStageEvent compiled) {
		return plan(world, compiled).mutations();
	}

	public ControlPlan plan(World world, TimelineAnimationEvent event) {
		if (world == null || event == null) {
			return invalidInput();
		}
		RuntimeStageObject target = stageObjectSystem != null ? stageObjectSystem.get(event.getTargetObjectId()) : null;
		return plan(event, target != null ? toCompiledTarget(target) : null,
			world::getBlockState, pos -> isBlockPosInLoadedChunk(world, pos));
	}

	/** Formal playback overload; block positions come only from the compiled target. */
	public ControlPlan plan(World world, CompiledStageEvent compiled) {
		if (world == null || compiled == null || compiled.event() == null) {
			return invalidInput();
		}
		return plan(compiled.event(), compiled.target(), world::getBlockState, pos -> isBlockPosInLoadedChunk(world, pos));
	}

	/** Testable frozen planning overload with no live stage registry or Minecraft world lookup. */
	public ControlPlan plan(
		CompiledStageEvent compiled,
		BlockStateLookup blockStates,
		Predicate<BlockPos> chunkLoaded
	) {
		if (compiled == null || compiled.event() == null) {
			return invalidInput();
		}
		return plan(compiled.event(), compiled.target(), blockStates, chunkLoaded);
	}

	private static ControlPlan invalidInput() {
		return new ControlPlan(TimelineAnimationActionMode.ANIMATE, "", List.of(),
			ControlSkipReason.INVALID_INPUT, 0, 0);
	}

	private static ControlPlan plan(
		TimelineAnimationEvent event,
		@Nullable CompiledStageTarget target,
		@Nullable BlockStateLookup blockStates,
		@Nullable Predicate<BlockPos> chunkLoaded
	) {
		List<BlockMutation> mutations = new ArrayList<>();
		List<BlockMutation> pendingMutations = new ArrayList<>();
		if (event == null || blockStates == null || chunkLoaded == null) {
			return invalidInput();
		}

		TimelineAnimationActionMode actionMode = event.getActionMode();
		String targetObjectId = target != null ? target.id() : event.getTargetObjectId();
		if (actionMode == TimelineAnimationActionMode.ANIMATE
				|| actionMode == TimelineAnimationActionMode.BUILD) {
			return new ControlPlan(actionMode, targetObjectId, mutations,
				ControlSkipReason.ANIMATE_MODE, 0, 0);
		}
		if (target == null) {
			return new ControlPlan(actionMode, targetObjectId, mutations,
				ControlSkipReason.MISSING_TARGET, 0, 0);
		}
		if (target.blocks().isEmpty()) {
			return new ControlPlan(actionMode, targetObjectId, mutations,
				ControlSkipReason.EMPTY_TARGET, 0, 0);
		}

		BlockState toState = actionMode == TimelineAnimationActionMode.CLEAR
			? Blocks.AIR.getDefaultState()
			: resolvePlacementBlockState(event);

		int scannedBlocks = 0;
		int loadedBlocks = 0;
		for (BlockPos pos : target.blocks()) {
			scannedBlocks++;
			if (pos == null) continue;
			if (!chunkLoaded.test(pos)) {
				// The authoritative journal captures the real from-state after the chunk loads.
				pendingMutations.add(new BlockMutation(pos.toImmutable(), Blocks.AIR.getDefaultState(), toState));
				continue;
			}
			loadedBlocks++;
			BlockState fromState = blockStates.getBlockState(pos);
			if (!fromState.equals(toState)) {
				mutations.add(new BlockMutation(pos.toImmutable(), fromState, toState));
			}
		}

		ControlSkipReason reason = ControlSkipReason.NONE;
		if (loadedBlocks == 0) {
			reason = ControlSkipReason.NO_CHUNK_LOADED;
			LOGGER.warn("BeatBlock BlockControlExecutor: 所有方块所在区块均未加载 (targetObjectId={}, scannedBlocks={})",
				targetObjectId, scannedBlocks);
		} else if (mutations.isEmpty() && pendingMutations.isEmpty()) {
			reason = ControlSkipReason.NO_STATE_CHANGE;
		} else if (scannedBlocks > loadedBlocks) {
			int skipped = scannedBlocks - loadedBlocks;
			LOGGER.debug("BeatBlock BlockControlExecutor: 部分方块所在区块未加载 (targetObjectId={}, skipped={}/{})",
				targetObjectId, skipped, scannedBlocks);
		}
		return new ControlPlan(actionMode, targetObjectId, mutations, pendingMutations,
			reason, scannedBlocks, loadedBlocks);
	}

	private static @Nullable CompiledStageTarget toCompiledTarget(RuntimeStageObject target) {
		if (target == null) {
			return null;
		}
		var groupSpec = target.getGroupSpec();
		return new CompiledStageTarget(
			target.getId(),
			target.getName(),
			target.getBlocks(),
			target.getCenter(),
			groupSpec != null ? groupSpec.getSortingStrategy() : GroupSortingStrategy.SEQUENTIAL,
			groupSpec != null ? groupSpec.getStaggerDelaySeconds() : 0.0
		);
	}

		/**
		 * Apply mutations and return a per-operation receipt.
		 * Unloaded chunks count as deferred; rejected {@code setBlockState} as failed;
		 * already-matching states as alreadySatisfied.
		 */
		public com.beatblock.client.MutationReceipt applyMutations(World world, List<BlockMutation> mutations) {
			if (world == null || mutations == null || mutations.isEmpty()) {
				return com.beatblock.client.MutationReceipt.noOp();
			}
			int applied = 0;
			int alreadySatisfied = 0;
			int deferred = 0;
			int failed = 0;
			for (BlockMutation mutation : mutations) {
				if (mutation == null || mutation.pos() == null || mutation.toState() == null) {
					failed++;
					continue;
				}
				if (!isBlockPosInLoadedChunk(world, mutation.pos())) {
					deferred++;
					continue;
				}
				if (world.getBlockState(mutation.pos()).equals(mutation.toState())) {
					alreadySatisfied++;
					continue;
				}
				if (world.setBlockState(mutation.pos(), mutation.toState(), 3)) {
					applied++;
				} else {
					failed++;
				}
			}
			return com.beatblock.client.MutationReceipt.fromCounts(
				mutations.size(), applied, alreadySatisfied, deferred, failed);
		}

	private static BlockState resolvePlacementBlockState(TimelineAnimationEvent event) {
		if (event == null) return PlaceBlockResolver.resolve(null);
		String raw = event.getPayload().resolvePlaceBlockId().orElse(PlaceBlockResolver.DEFAULT_PLACE_BLOCK_ID);
		return PlaceBlockResolver.resolve(raw);
	}

	/**
	 * Prefer {@link World#getChunkAsView} — {@code World#isChunkLoaded(BlockPos)} is deprecated.
	 * <p>Yarn 1.21.11: {@code getChunkAsView} already delegates to
	 * {@code getChunk(cx, cz, ChunkStatus.FULL, false)}, so it is equivalent to a FULL
	 * loaded-chunk check (R3-01 claim of EMPTY/proto equivalence does not hold here).
	 */
	private static boolean isBlockPosInLoadedChunk(@Nullable World world, @Nullable BlockPos pos) {
		if (world == null || pos == null) {
			return false;
		}
		return world.getChunkAsView(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}
}
