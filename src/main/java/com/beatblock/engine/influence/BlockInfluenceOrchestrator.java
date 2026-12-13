package com.beatblock.engine.influence;

import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.BuildSequencer;
import com.beatblock.engine.EffectContext;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.timeline.impact.ImpactPhaseMapper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 统一帧编排：动画 preset 求值 + APPEARANCE 脉冲 + VFX 命中触发 + 建造 EXISTENCE mutation，单入口 apply。
 */
public final class BlockInfluenceOrchestrator {

	private static final InfluenceFrame EMPTY_FRAME = new InfluenceFrame();

	private final BlockInfluenceEvaluator evaluator = new BlockInfluenceEvaluator();
	private final AppearancePulseTracker appearanceTracker = new AppearancePulseTracker();
	private final ImpactVfxTracker impactVfxTracker = new ImpactVfxTracker();
	private final Map<String, Float> lastProgressByInstance = new HashMap<>();
	private final Map<String, Double> lastDocTimeByInstance = new HashMap<>();
	private final Set<String> endingKeysScratch = new HashSet<>();

	/** Last orchestrator tick time — used for seek / discontinuous playhead detection. */
	private double lastTickTimelineSeconds = Double.NaN;
	/** Max forward step treated as continuous play (~< 3 frames @ 30 FPS). */
	private static final double MAX_CONTINUOUS_FRAME_GAP_SECONDS = 0.1;

	private InfluenceFrame lastFrame = EMPTY_FRAME;
	private @org.jspecify.annotations.Nullable Vec3d runtimeCameraPosition;
	private @org.jspecify.annotations.Nullable Vec3d runtimeCameraForward;

	public BlockInfluenceOrchestrator() {
	}

	public void setRuntimeCamera(@org.jspecify.annotations.Nullable Vec3d cameraPosition, @org.jspecify.annotations.Nullable Vec3d cameraForward) {
		this.runtimeCameraPosition = cameraPosition;
		this.runtimeCameraForward = cameraForward;
	}

	public InfluenceFrame getLastFrame() {
		return lastFrame;
	}

	/**
	 * @param sink 真正的世界写入出口；world 仅用于读取当前方块状态，不在这里被写入。
	 *             由调用方决定写到哪个权威世界、在哪个线程写（见 BeatBlockAuthoritativeWorldMutator）。
	 */
	public void applyFrame(InfluenceFrame frame, AnimationPlayer animationPlayer, WorldMutationSink sink) {
		if (animationPlayer != null && frame != null) {
			animationPlayer.replaceCurrentFrameBlocks(frame.getAnimatedBlocks());
		}
		if (frame != null && sink != null && !frame.getWorldMutations().isEmpty()) {
			sink.apply(frame.getWorldMutations());
		}
	}

	/**
	 * 计算并应用单帧影响；返回本帧世界 mutation 数量。
	 * world 仅用于读取（isChunkLoaded/getBlockState 等），真正的写入通过 sink 完成。
	 */
	public int tick(
		double timelineTimeSeconds,
		AnimationPlayer animationPlayer,
		BuildSequencer buildSequencer,
		World world,
		WorldMutationSink sink
	) {
		boolean hasAnimations = animationPlayer != null && animationPlayer.hasActiveInstances();
		boolean hasBuilds = buildSequencer != null && world != null && buildSequencer.hasActiveInstances();
		if (!hasAnimations && !hasBuilds) {
			if (animationPlayer != null && !animationPlayer.getCurrentFrameBlocks().isEmpty()) {
				animationPlayer.replaceCurrentFrameBlocks(Map.of());
			}
			lastFrame = EMPTY_FRAME;
			return 0;
		}

		// 实例结束（或尚未开始而被移除）时统一清理：lastProgressByInstance 与
		// appearanceTracker 的闪烁状态都不再需要任何世界写入——闪烁纯粹是渲染层外观覆盖，
		// 停止设置覆盖、对应 AnimatedBlock 不再出现在下一帧即等于「自动还原」。
		if (hasAnimations) {
			endingKeysScratch.clear();
			for (EngineAnimationInstance instance : animationPlayer.activeInstancesView()) {
				if (!instance.isActiveAt(timelineTimeSeconds)) {
					endingKeysScratch.add(InfluenceInstanceKeys.key(instance));
				}
			}
			animationPlayer.removeEnded(timelineTimeSeconds);
			if (!endingKeysScratch.isEmpty()) {
				for (String key : endingKeysScratch) {
					lastProgressByInstance.remove(key);
					lastDocTimeByInstance.remove(key);
					appearanceTracker.clearInstance(key);
					impactVfxTracker.clearInstance(key);
				}
				endingKeysScratch.clear();
			}
		}

		double previousTickTime = lastTickTimelineSeconds;
		boolean discontinuous = isDiscontinuousPlayhead(previousTickTime, timelineTimeSeconds);

		InfluenceFrame frame = new InfluenceFrame();
		if (animationPlayer != null && animationPlayer.hasActiveInstances()) {
			for (EngineAnimationInstance instance : animationPlayer.activeInstancesView()) {
				if (!instance.isActiveAt(timelineTimeSeconds)) continue;
				contributeAnimation(
					frame, instance, timelineTimeSeconds, previousTickTime, discontinuous, world);
			}
		}
		if (hasBuilds) {
			buildSequencer.contributeExistenceMutations(frame, timelineTimeSeconds, world);
		}

		applyFrame(frame, animationPlayer, sink);
		lastFrame = frame.isEmpty() ? EMPTY_FRAME : frame;
		lastTickTimelineSeconds = timelineTimeSeconds;
		return frame.getWorldMutations().size();
	}

	private static boolean isDiscontinuousPlayhead(double previousTickTime, double currentTickTime) {
		if (!Double.isFinite(previousTickTime)) {
			return true;
		}
		if (currentTickTime + 1e-9 < previousTickTime) {
			return true;
		}
		return currentTickTime - previousTickTime > MAX_CONTINUOUS_FRAME_GAP_SECONDS;
	}

	private void contributeAnimation(
		InfluenceFrame frame,
		EngineAnimationInstance instance,
		double timelineTimeSeconds,
		double previousTickTime,
		boolean discontinuousPlayhead,
		World world
	) {
		if (instance.getTarget() == null || instance.getDefinition() == null) return;
		BlockInfluencePreset preset = instance.getDefinition().getPreset();

		String instanceKey = InfluenceInstanceKeys.key(instance);
		float linearProgress = instance.getProgress(timelineTimeSeconds);
		float previousProgress = lastProgressByInstance.getOrDefault(instanceKey, 0f);

		lastProgressByInstance.put(instanceKey, linearProgress);
		lastDocTimeByInstance.put(instanceKey, timelineTimeSeconds);

		float energy = instance.getEnergy();
		EffectContext ctx = new EffectContext(
			instance.getTarget().getCenter(),
			instance.getExtraParams(),
			runtimeCameraPosition,
			runtimeCameraForward
		);

		double duration = Math.max(0.01, instance.getEndTimeSeconds() - instance.getStartTimeSeconds());
		String animationType = preset.getId();
		float authoredPhase = ImpactPhaseMapper.remapAuthoredPhase(
			linearProgress, animationType, instance.getExtraParams(), duration);

		for (BlockPos pos : instance.getTarget().getBlocks()) {
			var block = frame.animatedBlockFor(pos);
			block.resetToOriginal();
			evaluator.applyPreset(block, preset, authoredPhase, energy, ctx);
		}

		if (world != null) {
			appearanceTracker.contribute(
				instanceKey, instance, preset, frame, world, linearProgress, previousProgress, ctx);
		}

		// Seek / scrub / mid-timeline cold start: pose only — arm without spawning.
		// Exception: first play from project t≈0 uses -∞ previous so Zero Anticipation can fire.
		if (discontinuousPlayhead) {
			boolean firstPlayFromZero = !Double.isFinite(previousTickTime)
				&& timelineTimeSeconds <= 1e-6;
			if (firstPlayFromZero) {
				impactVfxTracker.contribute(
					instanceKey,
					instance,
					preset,
					frame,
					linearProgress,
					previousProgress,
					timelineTimeSeconds,
					Double.NEGATIVE_INFINITY,
					ctx
				);
			} else {
				impactVfxTracker.syncSeek(instanceKey, instance, preset, timelineTimeSeconds, ctx);
			}
			return;
		}

		impactVfxTracker.contribute(
			instanceKey,
			instance,
			preset,
			frame,
			linearProgress,
			previousProgress,
			timelineTimeSeconds,
			previousTickTime,
			ctx
		);
	}

	/** Test / diagnostics access to Impact VFX tracker. */
	ImpactVfxTracker impactVfxTracker() {
		return impactVfxTracker;
	}
}
