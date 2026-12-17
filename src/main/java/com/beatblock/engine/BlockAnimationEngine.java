package com.beatblock.engine;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.automap.spatial.ImpactAlign;
import com.beatblock.automap.spatial.IntraObjectSpatialBake;
import com.beatblock.automap.spatial.MotifAxisKind;
import com.beatblock.automap.spatial.PropagationRequest;
import com.beatblock.automap.spatial.SpatialIntensity;
import com.beatblock.automap.spatial.SpatialMotifMapping;
import com.beatblock.automap.spatial.SpatialOffsetTable;
import com.beatblock.automap.spatial.SpatialParticipant;
import com.beatblock.automap.spatial.SpatialPropagator;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledStageTarget;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Objects;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * 第 3 层 — 舞台播放器门面：整合 StageObjectSystem、AnimationLibrary、AnimationPlayer。
 * <p>
 * 只接受 {@link com.beatblock.timeline.TimelineAnimationEvent}，不感知音频分析。
 * 由 {@link com.beatblock.client.BeatBlockClientDriver} 按时间轴时钟派发。
 */
public final class BlockAnimationEngine {

	private final StageObjectSystem stageObjectSystem = new StageObjectSystem();
	private final AnimationLibrary animationLibrary = new AnimationLibrary();
	private final AnimationPlayer animationPlayer = new AnimationPlayer();
	private final BlockControlExecutor blockControlExecutor = new BlockControlExecutor(stageObjectSystem);
	private final BuildLayerManager buildLayerManager = new BuildLayerManager(stageObjectSystem);
	private final BuildSequencer buildSequencer = new BuildSequencer(stageObjectSystem, buildLayerManager);
	private final com.beatblock.engine.influence.BlockInfluenceOrchestrator influenceOrchestrator =
		new com.beatblock.engine.influence.BlockInfluenceOrchestrator();
	private Vec3d runtimeCameraPosition = Vec3d.ZERO;
	private Vec3d runtimeCameraForward = new Vec3d(0, 0, 1);
	/** After {@link #resetPlayRound()}, first CONTINUOUS_PLAY becomes INITIAL/LOOP (BB-332/334). */
	private volatile boolean playRoundNeedsInitialSample = true;
	private volatile boolean loopRestartPending = false;

	/** 同一帧/同一事件内 spatial 排序结果缓存，避免每次调度重复排序。LRU 防止编辑阶段对象变化时泄漏。 */
	private static final int SPATIAL_SORT_CACHE_LIMIT = 256;
	private final Map<SpatialSortKey, List<BlockPos>> spatialSortCache =
		Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<SpatialSortKey, List<BlockPos>> eldest) {
				return size() > SPATIAL_SORT_CACHE_LIMIT;
			}
		});
	private record SpatialSortKey(CompiledStageTarget target, SpatialDispatchMode mode, long seed) {}

	public void setRuntimeCameraPosition(Vec3d cameraPosition) {
		if (cameraPosition == null) return;
		this.runtimeCameraPosition = cameraPosition;
	}

	public void setRuntimeCameraOrientation(float yawDegrees, float pitchDegrees) {
		this.runtimeCameraForward = com.beatblock.engine.camera.CameraViewMath.forwardFromRotation(yawDegrees, pitchDegrees);
	}

	public Vec3d getRuntimeCameraPosition() {
		return runtimeCameraPosition;
	}

	public Vec3d getRuntimeCameraForward() {
		return runtimeCameraForward;
	}

	public StageObjectSystem getStageObjectSystem() {
		return stageObjectSystem;
	}

	public AnimationLibrary getAnimationLibrary() {
		return animationLibrary;
	}

	public AnimationPlayer getAnimationPlayer() {
		return animationPlayer;
	}

	public BlockControlExecutor getBlockControlExecutor() {
		return blockControlExecutor;
	}

	public BuildSequencer getBuildSequencer() {
		return buildSequencer;
	}

	public BuildLayerManager getBuildLayerManager() {
		return buildLayerManager;
	}

	/**
	 * 每帧调用：根据时间线时间更新动画，移除已结束实例（不执行世界写入）。
	 */
		public void tick(double timelineTimeSeconds) {
			tick(timelineTimeSeconds, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		}

		/**
		 * 统一影响帧 tick：渲染层 preset 求值 + 可选世界层 BUILD mutation。
		 * world 仅用于读取当前方块状态（isChunkLoaded/getBlockState 等）；真正的写入通过 sink 完成，
		 * 由调用方决定写到哪个权威世界、在哪个线程写。
		 */
		public void tick(double timelineTimeSeconds, @Nullable World world, WorldMutationSink sink) {
			tick(timelineTimeSeconds, world, sink, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		}

		public void tick(
			double timelineTimeSeconds,
			@Nullable World world,
			WorldMutationSink sink,
			InfluenceSamplingIntent intent
		) {
			InfluenceSamplingIntent sampling = resolvePlayRoundIntent(intent);
			influenceOrchestrator.setRuntimeCamera(runtimeCameraPosition, runtimeCameraForward);
			influenceOrchestrator.tick(
				timelineTimeSeconds, animationPlayer, buildSequencer, world, sink, sampling);
		}

		private InfluenceSamplingIntent resolvePlayRoundIntent(InfluenceSamplingIntent intent) {
			InfluenceSamplingIntent requested =
				intent != null ? intent : InfluenceSamplingIntent.CONTINUOUS_PLAY;
			if (requested == InfluenceSamplingIntent.CONTINUOUS_PLAY && playRoundNeedsInitialSample) {
				InfluenceSamplingIntent first = loopRestartPending
					? InfluenceSamplingIntent.LOOP_RESTART
					: InfluenceSamplingIntent.INITIAL_PLAY;
				playRoundNeedsInitialSample = false;
				loopRestartPending = false;
				return first;
			}
			if (requested == InfluenceSamplingIntent.INITIAL_PLAY
				|| requested == InfluenceSamplingIntent.LOOP_RESTART) {
				playRoundNeedsInitialSample = false;
				loopRestartPending = false;
			}
			// BB-341: successful formal SEEK_POSE settle is not a new play-round open.
			// Next realtime advance must be CONTINUOUS_PLAY, not INITIAL_PLAY.
			if (requested == InfluenceSamplingIntent.SEEK_POSE) {
				playRoundNeedsInitialSample = false;
			}
			return requested;
		}

	public com.beatblock.engine.influence.InfluenceFrame getLastInfluenceFrame() {
		return influenceOrchestrator.getLastFrame();
	}

	/**
	 * 将 Timeline 动画事件加入播放器（需将 targetObjectId 解析为 RuntimeStageObject，animationTypeId 解析为 AnimationDefinition）。
	 */
	public void scheduleFromTimelineEvent(String animationTypeId, String targetObjectId, double startTimeSeconds, double durationSeconds, float energy) {
		AnimationDefinition def = animationLibrary.get(animationTypeId);
		RuntimeStageObject target = stageObjectSystem.get(targetObjectId);
		if (def == null || target == null) return;
		double endTime = startTimeSeconds + Math.max(0.01, durationSeconds);
		animationPlayer.addInstance(new EngineAnimationInstance(def, target, startTimeSeconds, endTime, energy));
	}

		public int scheduleTimelineEvent(TimelineAnimationEvent event) {
			return scheduleTimelineEvent(event, new double[0], 120.0);
		}

		/**
		 * @return number of animation instances created (0 → dispatcher should SKIPPED, BB-255)
		 */
		public int scheduleTimelineEvent(TimelineAnimationEvent event, double[] referenceBeatTimesSeconds, double timelineBpm) {
			if (event == null) return 0;
			TimelineAnimationActionMode actionMode = event.getActionMode();
			if (actionMode == TimelineAnimationActionMode.ANIMATE) {
				return scheduleAnimateEvent(event);
			}
			return 0;
		}

		/**
		 * @return number of animation instances created (0 → dispatcher should SKIPPED, BB-255)
		 */
		public int scheduleTimelineEvent(
			com.beatblock.timeline.playback.CompiledStageEvent compiled,
			double[] referenceBeatTimesSeconds,
			double timelineBpm
		) {
			if (compiled == null || compiled.event() == null) return 0;
			TimelineAnimationEvent event = compiled.event();
			if (event.getActionMode() == TimelineAnimationActionMode.ANIMATE) {
				return scheduleAnimateEvent(
					event,
					compiled.animationDefinition(),
					compiled.target(),
					compiled.spatialSchedule());
			}
			return 0;
		}

	private static CompiledStageTarget toCompiledStageTarget(RuntimeStageObject source) {
		if (source == null) return null;
		var groupSpec = source.getGroupSpec();
		return new CompiledStageTarget(
			source.getId(),
			source.getName(),
			source.getBlocks(),
			source.getCenter(),
			groupSpec != null ? groupSpec.getSortingStrategy() : GroupSortingStrategy.SEQUENTIAL,
			groupSpec != null ? groupSpec.getStaggerDelaySeconds() : 0.0
		);
	}

		private int scheduleAnimateEvent(TimelineAnimationEvent event) {
			if (event == null) return 0;
			return scheduleAnimateEvent(event, animationLibrary.get(event.getAnimationTypeId()),
				toCompiledStageTarget(stageObjectSystem.get(event.getTargetObjectId())), null);
		}

		private int scheduleAnimateEvent(TimelineAnimationEvent event, AnimationDefinition definition,
			CompiledStageTarget target,
			com.beatblock.timeline.playback.@Nullable CompiledSpatialSchedule spatialSchedule) {
			if (com.beatblock.timeline.generation.StepBurstEventFactory.isStepDispatch(event)) {
				throw new IllegalStateException(
					"Unresolved STEP reached runtime (eventId="
						+ (event != null ? event.getEventId() : "")
						+ "); compile with TimelineCompiler.compileForPlayback first");
			}
			return scheduleFromTimelineEventWithSpatial(event, definition, target, spatialSchedule);
		}

			private int scheduleFromTimelineEventWithSpatial(TimelineAnimationEvent event,
				AnimationDefinition def, CompiledStageTarget target,
				com.beatblock.timeline.playback.@Nullable CompiledSpatialSchedule spatialSchedule) {
				if (event == null) return 0;
				if (def == null || target == null || target.blocks() == null || target.blocks().isEmpty()) {
					return 0;
				}

				var payload = event.getPayload();
				if (payload instanceof com.beatblock.timeline.payload.StageEventPayload.Animate animate) {
					var ref = animate.singleBlock();
					if (ref != null) {
						scheduleSingleBlockBurst(event, target, def, new BlockPos(ref.x(), ref.y(), ref.z()));
						return 1;
					}
				}

				Map<String, Object> influenceParams = influenceParams(event);
				// BB-420: prefer compile-time schedule (clamped span + deterministic order).
				if (spatialSchedule != null && spatialSchedule.hasPropagation()
					&& spatialSchedule.table() != null) {
					return scheduleFromCompiledSpatial(
						event, def, target, spatialSchedule, influenceParams);
				}

				SpatialDispatchMode spatialMode = resolveSpatialMode(event, target);
				SpatialParams spatialParams = resolveSpatialParams(event);
				double motionHint = EffectiveTiming.motionDurationOf(
					event.getParameters(), event.getDurationSeconds());
				double stepOrSpan = resolveSpatialStepOrSpan(
					event, target, spatialMode, spatialParams, motionHint, target.blocks().size());
				if (spatialMode == SpatialDispatchMode.ALL || stepOrSpan <= 0.0 || target.blocks().size() <= 1) {
					double motionDuration = Math.max(0.01, motionHint);
					double endTime = event.getTimeSeconds() + motionDuration;
					RuntimeStageObject allBlocksTarget = new RuntimeStageObject(
						target.id(),
						target.name(),
						target.blocks(),
						target.center(),
						new GroupSpec("manual_snapshot", Map.of(), target.sorting(), target.staggerDelaySeconds())
					);
					Map<String, Object> params = new LinkedHashMap<>(influenceParams);
					EffectiveTiming.writeInto(params, motionDuration, 0.0, ImpactAlign.FIRST);
					animationPlayer.addInstance(new EngineAnimationInstance(
						def, allBlocksTarget, event.getTimeSeconds(), endTime, event.getEnergy(),
						params, event.getEventId()));
					return 1;
				}

				// Fallback when no compiled schedule (e.g. live preview without compile).
				List<BlockPos> blocks = sortBlocksForSpatialMode(target, spatialMode, event);
				boolean reverse = spatialParams.reverse() || resolveSpatialReverse(event);
				boolean treatAsTotalSpan = spatialParams.hasExplicitSpan();
				ImpactAlign align = spatialParams.impactAlign();
				MotifAxisKind axis = IntraObjectSpatialBake.resolveAxis(event);
				PropagationRequest request = SpatialMotifMapping.fromDispatchMode(
					spatialMode, axis, stepOrSpan, reverse, treatAsTotalSpan, align);

				List<SpatialParticipant> participants = new ArrayList<>(blocks.size());
				Map<String, BlockPos> byId = new LinkedHashMap<>();
				for (BlockPos block : blocks) {
					String id = block.getX() + "," + block.getY() + "," + block.getZ();
					byId.put(id, block);
					participants.add(SpatialParticipant.of(id, new Vec3d(
						block.getX() + 0.5, block.getY(), block.getZ() + 0.5)));
				}
				SpatialOffsetTable table = SpatialPropagator.compute(participants, request);
				return emitPerBlockInstances(
					event, def, target, table, byId, influenceParams, align,
					resolveMotionDurationSeconds(event, table),
					resolveMusicImpactTime(event, ImpactAnchorTiming.normalizedOffsetSeconds(
						event.getParameters(), resolveMotionDurationSeconds(event, table))),
					ImpactAnchorTiming.normalizedOffsetSeconds(
						event.getParameters(), resolveMotionDurationSeconds(event, table)));
			}

				private int scheduleFromCompiledSpatial(
					TimelineAnimationEvent event,
					AnimationDefinition def,
					CompiledStageTarget target,
					com.beatblock.timeline.playback.CompiledSpatialSchedule spatialSchedule,
					Map<String, Object> influenceParams
				) {
					SpatialOffsetTable table = spatialSchedule.table();
					if (table == null) {
						return 0;
					}
					Map<String, BlockPos> byId = new LinkedHashMap<>();
					for (BlockPos block : target.blocks()) {
						byId.put(block.getX() + "," + block.getY() + "," + block.getZ(), block);
					}
					ImpactAlign align = resolveSpatialParams(event).impactAlign();
					return emitPerBlockInstances(
						event, def, target, table, byId, influenceParams, align,
						spatialSchedule.motionDurationSeconds(),
						spatialSchedule.musicImpactTimeSeconds(),
						spatialSchedule.anticipationSeconds());
				}

			private int emitPerBlockInstances(
				TimelineAnimationEvent event,
				AnimationDefinition def,
				CompiledStageTarget target,
				SpatialOffsetTable table,
				Map<String, BlockPos> byId,
				Map<String, Object> influenceParams,
				ImpactAlign align,
				double motionDuration,
				double musicImpactTime,
				double anticipation
			) {
				Vec3d center = target.center();
				float baseEnergy = event.getEnergy();
				SpatialIntensity intensity = SpatialIntensity.fromParams(event.getParameters());
				Map<String, Object> params = new LinkedHashMap<>(influenceParams);
				EffectiveTiming.writeInto(params, motionDuration, table.maxDeltaSeconds(), align);
				int created = 0;
				int index = 0;
				int n = Math.max(1, table.offsets().size());
				for (var offset : table.offsets()) {
					BlockPos block = byId.get(offset.participantId());
					if (block == null) continue;
					double start = table.startSeconds(offset, musicImpactTime, anticipation);
					double end = start + motionDuration;
					float energy = intensity.scale(
						baseEnergy, index, n, offset.deltaSeconds(), table.maxDeltaSeconds());
					RuntimeStageObject perBlockTarget = new RuntimeStageObject(
						target.id() + "#" + index,
						target.name(),
						List.of(block),
						center,
						new GroupSpec("manual_snapshot", Map.of(), target.sorting(), target.staggerDelaySeconds())
					);
					animationPlayer.addInstance(new EngineAnimationInstance(
						def, perBlockTarget, start, end, energy, params,
						event.getEventId() + "#" + index));
					created++;
					index++;
				}
				return created;
			}

		private void scheduleSingleBlockBurst(
			TimelineAnimationEvent event,
			CompiledStageTarget target,
			AnimationDefinition def,
			net.minecraft.util.math.BlockPos block
		) {
			RuntimeStageObject perBlockTarget = new RuntimeStageObject(
				target.id() + "#block",
				target.name(),
				List.of(block),
				target.center(),
				new GroupSpec("manual_snapshot", Map.of(), target.sorting(), target.staggerDelaySeconds())
			);
			double endTime = event.getTimeSeconds() + Math.max(0.01, event.getDurationSeconds());
			animationPlayer.addInstance(new EngineAnimationInstance(
				def, perBlockTarget, event.getTimeSeconds(), endTime, event.getEnergy(),
				influenceParams(event), event.getEventId()));
		}

	/**
	 * Influence evaluation still consumes a parameter map (flash / vfx / trajectory extras).
	 * Dispatch decisions above use {@link TimelineAnimationEvent#getPayload()} only.
	 */
	private static Map<String, Object> influenceParams(TimelineAnimationEvent event) {
		return event != null ? event.getPayload().toParameterMap() : Map.of();
	}

	/** Local motion duration (not effective span). Prefer authored motionDurationSeconds. */
	private static double resolveMotionDurationSeconds(TimelineAnimationEvent event, SpatialOffsetTable table) {
		Map<String, Object> params = event != null ? event.getParameters() : null;
		if (params != null && params.get("motionDurationSeconds") instanceof Number n) {
			return Math.max(0.01, n.doubleValue());
		}
		double eventDuration = event != null ? Math.max(0.01, event.getDurationSeconds()) : 0.5;
		// If event already stores effective duration, peel off propagation span.
		if (params != null && params.get("effectiveDurationSeconds") instanceof Number eff
			&& Math.abs(eff.doubleValue() - eventDuration) < 1e-6
			&& table != null && table.maxDeltaSeconds() > 1e-9) {
			return Math.max(0.01, eventDuration - table.maxDeltaSeconds());
		}
		return eventDuration;
	}

			private static boolean resolveSpatialReverse(TimelineAnimationEvent event) {
				if (event == null) return false;
				if (event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Animate animate
					&& animate.spatial().reverse()) {
					return true;
				}
				Object raw = event.getParameters().get("spatialReverse");
				if (raw instanceof Boolean b) return b;
				if (raw != null) return Boolean.parseBoolean(String.valueOf(raw));
				return false;
			}

		private static SpatialParams resolveSpatialParams(TimelineAnimationEvent event) {
			if (event != null && event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Animate animate) {
				return animate.spatial();
			}
			return SpatialParams.fromMap(event != null ? event.getParameters() : null);
		}

		/**
		 * BB-407: explicit {@code propagationSpanSeconds} wins as total span; else per-step delay.
		 */
		private static double resolveSpatialStepOrSpan(
			TimelineAnimationEvent event,
			CompiledStageTarget target,
			SpatialDispatchMode mode,
			SpatialParams spatial,
			double motionDurationSeconds,
			int blockCount
		) {
			if (mode == null || mode == SpatialDispatchMode.ALL || blockCount <= 1) return 0.0;
			if (spatial != null && spatial.hasExplicitSpan()) {
				return spatial.propagationSpanSeconds();
			}
			return resolveSpatialStepDelay(event, target, mode, motionDurationSeconds, blockCount);
		}

		private static SpatialDispatchMode resolveSpatialMode(TimelineAnimationEvent event, CompiledStageTarget target) {
		if (event != null && event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Animate animate) {
			var spatial = animate.spatial();
			if (!spatial.inheritGroupSpatial()) {
				return spatial.mode();
			}
			if (target != null && target.sorting() != null) {
				return target.sorting().toSpatialDispatchMode();
			}
			return SpatialDispatchMode.ALL;
		}
		if (target == null || target.sorting() == null) return SpatialDispatchMode.ALL;
		return target.sorting().toSpatialDispatchMode();
	}

	private static double resolveSpatialStepDelay(TimelineAnimationEvent event, CompiledStageTarget target, SpatialDispatchMode mode,
	                                             double durationSeconds, int blockCount) {
		if (mode == null || mode == SpatialDispatchMode.ALL || blockCount <= 1) return 0.0;
		if (event != null && event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Animate animate) {
			var spatial = animate.spatial();
			if (spatial.hasExplicitDelay()) {
				return spatial.sequentialDelaySeconds();
			}
			if (!spatial.inheritGroupSpatial()) {
				double duration = Math.max(0.05, durationSeconds);
				double byDuration = duration / Math.max(2.0, Math.min(28.0, blockCount * 0.6));
				return Math.max(0.01, Math.min(0.06, byDuration));
			}
			if (target != null && target.staggerDelaySeconds() > 0.0) {
				return target.staggerDelaySeconds();
			}
			double duration = Math.max(0.05, durationSeconds);
			double byDuration = duration / Math.max(2.0, Math.min(28.0, blockCount * 0.6));
			return Math.max(0.01, Math.min(0.06, byDuration));
		}
		if (target != null && target.staggerDelaySeconds() > 0.0) {
			return target.staggerDelaySeconds();
		}

		double duration = Math.max(0.05, durationSeconds);
		double byDuration = duration / Math.max(2.0, Math.min(28.0, blockCount * 0.6));
		return Math.max(0.01, Math.min(0.06, byDuration));
	}

	private List<BlockPos> sortBlocksForSpatialMode(CompiledStageTarget target, SpatialDispatchMode mode, TimelineAnimationEvent event) {
		List<BlockPos> blocks = target.blocks();
		if (blocks.size() <= 1 || mode == SpatialDispatchMode.ALL) return blocks;
		long seed = spatialSeed(event, target);
		SpatialSortKey key = new SpatialSortKey(target, mode, seed);
		List<BlockPos> cached = spatialSortCache.get(key);
		if (cached != null) return cached;

		List<BlockPos> sorted = new ArrayList<>(blocks);
		Vec3d center = target.center();
		switch (mode) {
			case SEQUENTIAL, MIRROR, ALTERNATE -> sorted.sort(Comparator
				.comparingInt(BlockPos::getX)
				.thenComparingInt(BlockPos::getZ)
				.thenComparingInt(BlockPos::getY));
			case RADIAL -> sorted.sort(Comparator
				.comparingDouble((BlockPos p) -> distanceSqToCenter(p, center))
				.thenComparingInt(BlockPos::getY));
			case SPIRAL -> sorted.sort(Comparator
				.comparingDouble((BlockPos p) -> angleAroundCenter(p, center))
				.thenComparingDouble(p -> distanceSqToCenter(p, center)));
			case RANDOM -> sorted.sort(Comparator.comparingLong(p -> mixedHash(seed, p)));
			default -> { }
		}
		List<BlockPos> result = Collections.unmodifiableList(sorted);
		spatialSortCache.put(key, result);
		return result;
	}

	private static double distanceSqToCenter(BlockPos pos, Vec3d center) {
		double dx = (pos.getX() + 0.5) - center.x;
		double dy = pos.getY() - center.y;
		double dz = (pos.getZ() + 0.5) - center.z;
		return dx * dx + dy * dy + dz * dz;
	}

	private static double angleAroundCenter(BlockPos pos, Vec3d center) {
		double dx = (pos.getX() + 0.5) - center.x;
		double dz = (pos.getZ() + 0.5) - center.z;
		double angle = Math.atan2(dz, dx);
		if (angle < 0) angle += Math.PI * 2.0;
		return angle;
	}

	private static double resolveMusicImpactTime(TimelineAnimationEvent event, double anticipation) {
			if (event != null && event.getParameters() != null) {
				Object raw = event.getParameters().get(IntraObjectSpatialBake.KEY_MUSIC_IMPACT_TIME);
				if (raw instanceof Number n && Double.isFinite(n.doubleValue())) {
					return n.doubleValue();
				}
			}
			return event != null ? event.getTimeSeconds() + Math.max(0.0, anticipation) : 0.0;
		}

		private static long spatialSeed(TimelineAnimationEvent event, CompiledStageTarget target) {
			double anticipation = ImpactAnchorTiming.normalizedOffsetSeconds(
				event != null ? event.getParameters() : null,
				event != null ? event.getDurationSeconds() : 0.05);
			double seedTime = resolveMusicImpactTime(event, anticipation) - anticipation;
			long t = Double.doubleToLongBits(seedTime);
			long id = Objects.hashCode(event != null ? event.getEventId() : null);
			long targetId = Objects.hashCode(target != null ? target.id() : null);
			return (t ^ (id * 31L) ^ (targetId * 131L));
		}

	private static long mixedHash(long seed, BlockPos p) {
		long h = seed;
		h ^= ((long) p.getX()) * 0x9E3779B185EBCA87L;
		h ^= ((long) p.getY()) * 0xC2B2AE3D27D4EB4FL;
		h ^= ((long) p.getZ()) * 0x165667B19E3779F9L;
		h ^= (h >>> 33);
		h *= 0xff51afd7ed558ccdL;
		h ^= (h >>> 33);
		h *= 0xc4ceb9fe1a85ec53L;
		h ^= (h >>> 33);
		return h;
	}

	public List<BlockControlExecutor.BlockMutation> planControlMutations(TimelineAnimationEvent event, World world) {
		if (event == null || world == null) return List.of();
		return blockControlExecutor.planMutations(world, event);
	}

	public BlockControlExecutor.ControlPlan planControl(TimelineAnimationEvent event, World world) {
		if (event == null || world == null) {
			return new BlockControlExecutor.ControlPlan(
				TimelineAnimationActionMode.ANIMATE,
				"",
				List.of(),
				BlockControlExecutor.ControlSkipReason.INVALID_INPUT,
				0,
				0
			);
		}
		return blockControlExecutor.plan(world, event);
	}

	/** 通过注入的 sink 应用 PLACE/CLEAR mutation；sink 决定写到哪个权威世界、在哪个线程写。 */
	public void applyControlMutations(List<BlockControlExecutor.BlockMutation> mutations, WorldMutationSink sink) {
		if (mutations == null || mutations.isEmpty() || sink == null) return;
		sink.apply(mutations);
	}

	/** 当前帧参与动画的方块及其状态，供渲染层做 Matrix 变换后绘制 */
	public Map<BlockPos, AnimatedBlock> getCurrentFrameBlocks() {
		return animationPlayer.getCurrentFrameBlocks();
	}

		/** Clear scheduled instances/builds only (export frame rebuild may follow with beginExportFrame). */
		public void clear() {
			animationPlayer.clear();
			buildSequencer.clear();
		}

		/** Stop / seek settle / loop / project switch — wipe Impact tracker state (BB-334). */
		public void resetPlayRound() {
			resetPlayRound(0.0);
		}

		/**
		 * Play-round wipe with round-open boundary at {@code roundStartSeconds} (BB-338).
		 * Mid-song Start Play / Loop In pass the inclusive open time here.
		 */
		public void resetPlayRound(double roundStartSeconds) {
			clear();
			influenceOrchestrator.resetPlayRound(roundStartSeconds);
			playRoundNeedsInitialSample = true;
			loopRestartPending = false;
		}

		/** Mark next CONTINUOUS_PLAY sample as {@link InfluenceSamplingIntent#LOOP_RESTART}. */
		public void markLoopRestart() {
			loopRestartPending = true;
			playRoundNeedsInitialSample = true;
		}

		/** Export ordered frame after schedule rebuild (BB-334). */
		public void beginExportFrame(double previousExportSampleTime) {
			influenceOrchestrator.beginExportFrame(previousExportSampleTime);
			playRoundNeedsInitialSample = false;
			loopRestartPending = false;
		}

		com.beatblock.engine.influence.BlockInfluenceOrchestrator influenceOrchestrator() {
			return influenceOrchestrator;
		}
	}
