package com.beatblock.engine;

import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.selection.BlockStateLookup;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.BuildOpKind;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledBuildLayer;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledStageTarget;
import com.beatblock.timeline.generation.PacingRequest;
import com.beatblock.timeline.generation.PacingStrategy;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Predicate;

/**
 * 累积式建造序列器：将 RuntimeStageObject 的方块按 BuildSequenceMode 排序，
 * 根据事件时长逐步放置（BUILD）或逐步移除（DISSOLVE 反向）。
 * <p>
 * 节拍对齐只消费调用方传入的 {@code referenceBeatTimes} / {@code bpm}
 * （通常来自 {@code CompiledTimelineSnapshot}），不持有 live {@code Timeline}。
 */
public final class BuildSequencer {

	private final StageObjectSystem stageObjectSystem;
	private final BuildLayerManager buildLayerManager;
	/**
	 * 每帧最多产生的世界 mutation 数量。默认无上限；
	 * 播放路径可由 {@code BeatBlockClientDriver} 注入有限预算，避免单 tick 卡顿。
	 */
	private int mutationBudgetPerTick = Integer.MAX_VALUE;
	private BuildExecutionPolicy executionPolicy = BuildExecutionPolicy.REALTIME;

	public BuildSequencer(StageObjectSystem stageObjectSystem, BuildLayerManager buildLayerManager) {
		this.stageObjectSystem = stageObjectSystem;
		this.buildLayerManager = buildLayerManager;
	}

	/** 应用执行策略（预算 + 未加载区块行为）。 */
	public void setExecutionPolicy(BuildExecutionPolicy policy) {
		this.executionPolicy = policy != null ? policy : BuildExecutionPolicy.REALTIME;
		setMutationBudgetPerTick(this.executionPolicy.mutationBudgetPerTick());
	}

	public BuildExecutionPolicy getExecutionPolicy() {
		return executionPolicy;
	}

	/**
	 * 设置每帧 mutation 预算。{@code <= 0} 视为无上限。
	 */
	public void setMutationBudgetPerTick(int budget) {
		this.mutationBudgetPerTick = budget <= 0 ? Integer.MAX_VALUE : budget;
	}

	public int getMutationBudgetPerTick() {
		return mutationBudgetPerTick;
	}

	/**
	 * 活跃的建造序列实例。
	 */
	public static final class BuildInstance {
		private final String eventId;
		private final String targetId;
		private final List<BlockPos> orderedBlocks;
		private final BlockState targetState;
		private final Map<BlockPos, BlockState> perBlockTargetStates;
		private final double startTime;
		private final double endTime;
		private final BuildOpKind opKind;
		/** 每个方块各自的揭示时间戳（卡节拍），null 时回退到线性插值 */
		private final List<Double> blockTimestamps;
		private int placedCount;

		BuildInstance(String eventId, String targetId, List<BlockPos> orderedBlocks, BlockState targetState,
		              Map<BlockPos, BlockState> perBlockTargetStates,
		              double startTime, double endTime, BuildOpKind opKind,
		              List<Double> blockTimestamps) {
			this.eventId = eventId != null ? eventId : "";
			this.targetId = targetId != null ? targetId : "";
			this.orderedBlocks = orderedBlocks;
			this.targetState = targetState;
			this.perBlockTargetStates = perBlockTargetStates;
			this.startTime = startTime;
			this.endTime = endTime;
			this.opKind = opKind != null ? opKind : BuildOpKind.PLACE_BUILD;
			this.blockTimestamps = blockTimestamps != null ? List.copyOf(blockTimestamps) : null;
			this.placedCount = 0;
		}

		/** Legacy test constructor. */
		BuildInstance(String eventId, List<BlockPos> orderedBlocks, BlockState targetState,
		              Map<BlockPos, BlockState> perBlockTargetStates,
		              double startTime, double endTime, boolean dissolve,
		              List<Double> blockTimestamps) {
			this(
				eventId,
				"",
				orderedBlocks,
				targetState,
				perBlockTargetStates,
				startTime,
				endTime,
				dissolve ? BuildOpKind.DISSOLVE : BuildOpKind.PLACE_BUILD,
				blockTimestamps
			);
		}

		public String getEventId() { return eventId; }
		public String getTargetId() { return targetId; }
		public BuildOpKind getOpKind() { return opKind; }
		public boolean isFinished() { return placedCount >= orderedBlocks.size(); }
		public int getPlacedCount() { return placedCount; }
		public int getTotalBlocks() { return orderedBlocks.size(); }
		List<Double> getBlockTimestamps() { return blockTimestamps; }

		BlockState resolveTargetState(BlockPos pos) {
			if (perBlockTargetStates != null && pos != null) {
				BlockState perBlock = perBlockTargetStates.get(pos);
				if (perBlock != null) return perBlock;
			}
			return targetState;
		}
	}

	private final List<BuildInstance> activeInstances = new ArrayList<>();
		/**
		 * Submitted BUILD digests from placedCount advances (BB-250/261).
		 * Not world-verified Applied — export must sample BlockState for Applied.
		 */
		private final Map<String, BuildProgressDigest> submittedProgressByTarget = new LinkedHashMap<>();

	/** 无节拍上下文时回退线性插值（测试 / 兼容）。 */
	public @Nullable BuildInstance schedule(TimelineAnimationEvent event) {
		return schedule(event, null, 0.0);
	}

	/**
	 * 从事件创建建造序列；节拍 pacing 仅使用冻结的 {@code referenceBeatTimes} / {@code bpm}。
	 */
	public @Nullable BuildInstance schedule(
		TimelineAnimationEvent event,
		double @Nullable [] referenceBeatTimes,
		double bpm
	) {
		if (event == null) return null;

		var payload = event.getPayload();
			String layerId = null;
			String buildModeRaw = "wall";
			String placeBlockId = null;
			if (payload instanceof com.beatblock.timeline.payload.StageEventPayload.Build build) {
				layerId = build.layerId();
				buildModeRaw = build.buildMode();
				placeBlockId = build.placeBlockId();
			}
		BuildLayer layer = layerId != null && buildLayerManager != null ? buildLayerManager.get(layerId) : null;

		RuntimeStageObject target;
		Map<BlockPos, BlockState> perBlockTargets = null;
		boolean layerReveal = false;

		if (layer != null) {
			target = layer.getStageObject();
			if (target == null) {
				return null;
			}
			perBlockTargets = new LinkedHashMap<>(layer.getCapturedStates());
			layerReveal = true;
		} else {
			target = stageObjectSystem.get(event.getTargetObjectId());
		}
		if (target == null) {
			return null;
		}
		List<BlockPos> targetBlocks = target.getBlocks();
		if (targetBlocks == null || targetBlocks.isEmpty()) {
			return null;
		}

		BuildSequenceMode mode = BuildSequenceMode.fromValue(buildModeRaw);
		BuildOpKind opKind = BuildOpKind.resolve(event, layerReveal);
		BlockState toState = opKind == BuildOpKind.DISSOLVE || opKind == BuildOpKind.LAYER_REVEAL
			? Blocks.AIR.getDefaultState()
			: resolveBuildBlockState(placeBlockId);

		List<BlockPos> ordered = BlockBuildOrder.sortBlocks(
			targetBlocks, mode, target.getCenter(), event, target.getId());
		if (opKind == BuildOpKind.DISSOLVE) {
			Collections.reverse(ordered);
		}

		double startTime = event.getTimeSeconds();
		double endTime = startTime + Math.max(0.05, event.getDurationSeconds());

		List<Double> blockTimestamps = computeBlockTimestamps(
			ordered.size(), startTime, endTime, referenceBeatTimes, bpm);

		BuildInstance instance = new BuildInstance(
			event.getEventId(), target.getId(), ordered, toState, perBlockTargets,
			startTime, endTime, opKind, blockTimestamps);
		activeInstances.add(instance);
		recordAppliedProgress(instance);
		return instance;
	}

	/**
	 * Formal playback overload: consumes only the compiled target, layer snapshot,
	 * and precomputed order. No live stage-object or layer lookup is performed.
	 */
	public @Nullable BuildInstance schedule(
		CompiledStageEvent compiled,
		double @Nullable [] referenceBeatTimes,
		double bpm
	) {
		if (compiled == null || compiled.event() == null
			|| compiled.event().getActionMode() != com.beatblock.timeline.TimelineAnimationActionMode.BUILD
			|| compiled.target() == null
			|| compiled.orderedBlocks().isEmpty()) {
			return null;
		}
		TimelineAnimationEvent event = compiled.event();
		CompiledStageTarget target = compiled.target();
		var payload = event.getPayload();
		String placeBlockId = payload instanceof com.beatblock.timeline.payload.StageEventPayload.Build build
			? build.placeBlockId()
			: null;
		CompiledBuildLayer buildLayer = compiled.buildLayer();
		Map<BlockPos, BlockState> perBlockTargets = null;
		if (buildLayer != null) {
			Map<BlockPos, BlockState> captured = buildLayer.capturedStates();
			if (captured == null) {
				throw new IllegalStateException(
					"Missing frozen captured states for build layer " + buildLayer.layerId());
			}
			perBlockTargets = captured;
			for (BlockPos pos : compiled.orderedBlocks()) {
				if (pos == null || !perBlockTargets.containsKey(pos)) {
					throw new IllegalStateException(
						"Missing frozen captured state for build layer " + buildLayer.layerId()
							+ " at " + pos);
				}
			}
		}
		BuildOpKind opKind = BuildOpKind.resolve(compiled);
		BlockState toState = opKind == BuildOpKind.DISSOLVE || opKind == BuildOpKind.LAYER_REVEAL
			? Blocks.AIR.getDefaultState()
			: resolveBuildBlockState(placeBlockId);
		double startTime = event.getTimeSeconds();
		double endTime = startTime + Math.max(0.05, event.getDurationSeconds());
		List<Double> blockTimestamps = computeBlockTimestamps(
			compiled.orderedBlocks().size(), startTime, endTime, referenceBeatTimes, bpm);
		String targetId = target.id();
		BuildInstance instance = new BuildInstance(
			event.getEventId(), targetId, compiled.orderedBlocks(), toState, perBlockTargets,
			startTime, endTime, opKind, blockTimestamps);
		activeInstances.add(instance);
		recordAppliedProgress(instance);
		return instance;
	}

	/**
	 * 使用冻结节拍网格预计算每个方块的揭示时间戳；无有效 beats 时返回 null（线性插值）。
	 */
	public static @Nullable List<Double> computeBlockTimestamps(
		int blockCount,
		double startTime,
		double endTime,
		double @Nullable [] referenceBeatTimes,
		double bpm
	) {
		if (blockCount <= 0) return null;
		double[] beats = referenceBeatTimes != null ? referenceBeatTimes : new double[0];
		if (beats.length == 0) return null;
		double safeBpm = bpm > 0 ? bpm : 120.0;

		PacingRequest request = new PacingRequest(
			blockCount,
			startTime,
			true,
			beats,
			safeBpm,
			60.0 / safeBpm
		);

		List<Double> timestamps = PacingStrategy.beatGrid().computeTimestamps(request);
		if (timestamps.isEmpty()) {
			return null;
		}
		List<Double> clamped = new ArrayList<>(timestamps.size());
		for (double t : timestamps) {
			clamped.add(Math.min(endTime, Math.max(startTime, t)));
		}
		return clamped;
	}

	/**
	 * 将本帧 EXISTENCE 维度的建造 mutation 写入 {@link com.beatblock.engine.influence.InfluenceFrame}。
	 */
	public void contributeExistenceMutations(
		com.beatblock.engine.influence.InfluenceFrame frame,
		double currentTime,
		World world
	) {
		if (frame == null || world == null || activeInstances.isEmpty()) return;
		contributeExistenceMutations(frame, currentTime, world::getBlockState, world::isChunkLoaded);
	}

	void contributeExistenceMutations(
		com.beatblock.engine.influence.InfluenceFrame frame,
		double currentTime,
		BlockStateLookup blockStates,
		Predicate<BlockPos> chunkLoaded
	) {
		if (frame == null || blockStates == null || chunkLoaded == null || activeInstances.isEmpty()) return;
		int remainingBudget = mutationBudgetPerTick;
		Iterator<BuildInstance> it = activeInstances.iterator();
		while (it.hasNext()) {
			if (remainingBudget <= 0) {
				break;
			}
			BuildInstance inst = it.next();
			if (currentTime < inst.startTime) continue;
			int target = computeTargetCount(inst, currentTime);
			while (inst.placedCount < target
				&& inst.placedCount < inst.orderedBlocks.size()
				&& remainingBudget > 0) {
				BlockPos pos = inst.orderedBlocks.get(inst.placedCount);
				BlockState desired = inst.resolveTargetState(pos);
				boolean loaded = chunkLoaded.test(pos);
				if (!loaded) {
					if (executionPolicy.advancePastUnloadedChunks()) {
						// Keep the intent; the authoritative journal captures state when the chunk loads.
						frame.addWorldMutation(new BlockControlExecutor.BlockMutation(
							pos.toImmutable(), Blocks.AIR.getDefaultState(), desired));
						inst.placedCount++;
						remainingBudget--;
						continue;
					}
					// OFFLINE_EXPORT：停在未加载块，等 chunk ready
					break;
				}
				BlockState current = blockStates.getBlockState(pos);
				if (!current.equals(desired)) {
					frame.addWorldMutation(new BlockControlExecutor.BlockMutation(
						pos.toImmutable(), current, desired));
						frame.addVfxTrigger(new com.beatblock.engine.influence.VfxTrigger(
							inst.opKind.usesDissolveVfx() ? "existence_dissolve" : "existence_place",
							pos.toImmutable(),
							currentTime,
							1f
						));
				}
					inst.placedCount++;
					remainingBudget--;
				}
				recordAppliedProgress(inst);
				if (inst.isFinished()) it.remove();
			}
		}

		public List<BuildInstance> getActiveInstances() {
			return Collections.unmodifiableList(activeInstances);
		}

		public boolean hasActiveInstances() {
			return !activeInstances.isEmpty();
		}

		/**
		 * Submitted BUILD digests from sequencer placedCount (BB-261).
		 * Not world-verified Applied — use {@link com.beatblock.timeline.playback.BuildWorldProgressSampler}.
		 */
		public Map<String, BuildProgressDigest> snapshotSubmittedProgress() {
			return Map.copyOf(submittedProgressByTarget);
		}

		/**
		 * @deprecated BB-261: this was never world-verified Applied. Use
		 * {@link #snapshotSubmittedProgress()} or {@link com.beatblock.timeline.playback.BuildWorldProgressSampler}.
		 */
		@Deprecated
		public Map<String, BuildProgressDigest> snapshotAppliedProgress() {
			return snapshotSubmittedProgress();
		}

		private void recordAppliedProgress(BuildInstance inst) {
			if (inst == null) return;
			String key = !inst.targetId.isBlank() ? inst.targetId : "event:" + inst.eventId;
			submittedProgressByTarget.put(
				key,
				BuildProgressDigest.fromPlacedProgress(
					inst.targetId,
					inst.eventId,
					inst.orderedBlocks,
					inst.placedCount,
					inst.opKind
				)
			);
		}

	/**
	 * True when any active BUILD instance that has started by {@code targetTime}
	 * still needs placements to catch up to {@link #computeTargetCount} (BB-155).
	 */
	public boolean hasUnsubmittedWorkAt(double targetTime) {
		for (BuildInstance inst : activeInstances) {
			if (inst.startTime > targetTime) {
				continue;
			}
			if (inst.placedCount < computeTargetCount(inst, targetTime)) {
				return true;
			}
		}
		return false;
	}

	public void clear() {
		activeInstances.clear();
		submittedProgressByTarget.clear();
	}

	void enqueueBuildInstance(BuildInstance instance) {
		if (instance != null) activeInstances.add(instance);
	}

	BuildInstance createInstanceForTest(
		String eventId,
		List<BlockPos> orderedBlocks,
		BlockState targetState,
		Map<BlockPos, BlockState> perBlockTargets,
		double startTime,
		double endTime,
		boolean dissolve
	) {
		return new BuildInstance(eventId, orderedBlocks, targetState, perBlockTargets, startTime, endTime, dissolve, null);
	}

	static int computeTargetCount(BuildInstance inst, double currentTime) {
		if (inst.blockTimestamps != null && !inst.blockTimestamps.isEmpty()) {
			int count = 0;
			for (double timestamp : inst.blockTimestamps) {
				if (currentTime >= timestamp - 1e-6) {
					count++;
				} else {
					break;
				}
			}
			return count;
		}
		return BlockBuildOrder.computeTargetBlockCount(
			inst.orderedBlocks.size(),
			inst.startTime,
			inst.endTime,
			currentTime
		);
	}

	/** 公开：给定时间戳列表时，已揭示方块数（供 digest / 测试）。 */
	public static int countRevealedBlocks(@Nullable List<Double> blockTimestamps, double currentTime, int totalBlocks) {
		if (blockTimestamps == null || blockTimestamps.isEmpty()) {
			return -1;
		}
		int count = 0;
		for (double timestamp : blockTimestamps) {
			if (currentTime >= timestamp - 1e-6) {
				count++;
			} else {
				break;
			}
		}
		return Math.min(count, Math.max(0, totalBlocks));
	}

	private static BlockState resolveBuildBlockState(@Nullable String placeBlockId) {
		if (placeBlockId == null || placeBlockId.isBlank()) {
			return Blocks.DIAMOND_BLOCK.getDefaultState();
		}
		String str = placeBlockId.trim();
		try {
			Identifier id = Identifier.of(str);
			if (!Registries.BLOCK.containsId(id)) return Blocks.DIAMOND_BLOCK.getDefaultState();
			Block block = Registries.BLOCK.get(id);
			return block.getDefaultState();
		} catch (Exception ex) {
			return Blocks.DIAMOND_BLOCK.getDefaultState();
		}
	}
}
