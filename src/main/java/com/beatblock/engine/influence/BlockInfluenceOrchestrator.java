package com.beatblock.engine.influence;

import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.BuildSequencer;
import com.beatblock.engine.EffectContext;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.impact.ImpactPhaseMapper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 统一帧编排：动画 preset 求值 + APPEARANCE 脉冲 + VFX 命中触发 + 建造 EXISTENCE mutation。
 * <p>
 * AE.1.1 R1: Impact 采样由 {@link InfluenceSamplingIntent} 驱动（BB-332）；
 * 离散跨越先于结束清理（BB-333）；播放轮次 / 导出帧重置分离（BB-334）。
 */
public final class BlockInfluenceOrchestrator {

	private static final InfluenceFrame EMPTY_FRAME = new InfluenceFrame();

	private final BlockInfluenceEvaluator evaluator = new BlockInfluenceEvaluator();
	private final AppearancePulseTracker appearanceTracker = new AppearancePulseTracker();
	private final ImpactVfxTracker impactVfxTracker = new ImpactVfxTracker();
	private final Map<String, Float> lastProgressByInstance = new HashMap<>();
	private final Map<String, Double> lastDocTimeByInstance = new HashMap<>();
	private final Set<String> endingKeysScratch = new HashSet<>();

	private static final double ROUND_START_EPSILON = 1e-9;

	private double lastTickTimelineSeconds = Double.NaN;
	/** Inclusive round-open boundary: previous for INITIAL/LOOP = roundStart − ε (BB-338). */
	private double roundStartSeconds = 0.0;

	private InfluenceFrame lastFrame = EMPTY_FRAME;
	private @org.jspecify.annotations.Nullable Vec3d runtimeCameraPosition;
	private @org.jspecify.annotations.Nullable Vec3d runtimeCameraForward;

	public BlockInfluenceOrchestrator() {
	}

	public void setRuntimeCamera(
		@org.jspecify.annotations.Nullable Vec3d cameraPosition,
		@org.jspecify.annotations.Nullable Vec3d cameraForward
	) {
		this.runtimeCameraPosition = cameraPosition;
		this.runtimeCameraForward = cameraForward;
	}

	public InfluenceFrame getLastFrame() {
		return lastFrame;
	}

	/** Stop / project switch / loop restart / formal seek settle — full Impact re-arm. */
	public void resetPlayRound() {
		resetPlayRound(0.0);
	}

	/**
	 * Play-round wipe with inclusive open boundary at {@code roundStartSeconds} (BB-338).
	 * Impacts strictly before the boundary do not fire; an impact at the boundary fires once.
	 */
	public void resetPlayRound(double roundStartSeconds) {
		lastTickTimelineSeconds = Double.NaN;
		lastProgressByInstance.clear();
		lastDocTimeByInstance.clear();
		endingKeysScratch.clear();
		impactVfxTracker.clearAll();
		appearanceTracker.clearAll();
		lastFrame = EMPTY_FRAME;
		setRoundStartSeconds(roundStartSeconds);
	}

	public void setRoundStartSeconds(double roundStartSeconds) {
		this.roundStartSeconds = Double.isFinite(roundStartSeconds)
			? Math.max(0.0, roundStartSeconds)
			: 0.0;
	}

	public double roundStartSeconds() {
		return roundStartSeconds;
	}

	/**
	 * Export per-frame schedule rebuild: keep fired set, set previous sample time explicitly.
	 * Prefer a finite previous from {@code startTimeSeconds − ε} (BB-339); NaN falls back to −ε.
	 */
	public void beginExportFrame(double previousExportSampleTime) {
		lastProgressByInstance.clear();
		lastDocTimeByInstance.clear();
		endingKeysScratch.clear();
		lastTickTimelineSeconds = Double.isFinite(previousExportSampleTime)
			? previousExportSampleTime
			: -ROUND_START_EPSILON;
		lastFrame = EMPTY_FRAME;
	}

	public void applyFrame(InfluenceFrame frame, AnimationPlayer animationPlayer, WorldMutationSink sink) {
		if (animationPlayer != null && frame != null) {
			animationPlayer.replaceCurrentFrameBlocks(frame.getAnimatedBlocks());
		}
		if (frame != null && sink != null && !frame.getWorldMutations().isEmpty()) {
			sink.apply(frame.getWorldMutations());
		}
	}

	/** Backward-compatible tick defaults to continuous play. */
	public int tick(
		double timelineTimeSeconds,
		AnimationPlayer animationPlayer,
		BuildSequencer buildSequencer,
		World world,
		WorldMutationSink sink
	) {
		return tick(
			timelineTimeSeconds,
			animationPlayer,
			buildSequencer,
			world,
			sink,
			InfluenceSamplingIntent.CONTINUOUS_PLAY
		);
	}

	/**
	 * @param intent authoritative sampling semantics (BB-332) — not inferred from Δt
	 */
	public int tick(
		double timelineTimeSeconds,
		AnimationPlayer animationPlayer,
		BuildSequencer buildSequencer,
		World world,
		WorldMutationSink sink,
		InfluenceSamplingIntent intent
	) {
		InfluenceSamplingIntent sampling =
			intent != null ? intent : InfluenceSamplingIntent.CONTINUOUS_PLAY;
		double previousTickTime = lastTickTimelineSeconds;

		boolean hasAnimations = animationPlayer != null && animationPlayer.hasActiveInstances();
		boolean hasBuilds = buildSequencer != null && world != null && buildSequencer.hasActiveInstances();

		InfluenceFrame frame = new InfluenceFrame();

		if (hasAnimations) {
			List<EngineAnimationInstance> snapshot =
				new ArrayList<>(animationPlayer.activeInstancesView());

			// BB-333: discrete Impact for every instance intersecting (prev, current],
			// including those whose continuous lifetime already ended this step.
			for (EngineAnimationInstance instance : snapshot) {
				if (instance == null) continue;
				if (!instance.intersectsSampleInterval(previousTickTime, timelineTimeSeconds)
					&& !instance.isActiveAt(timelineTimeSeconds)) {
					continue;
				}
				contributeImpactOnly(
					frame, instance, timelineTimeSeconds, previousTickTime, sampling);
			}

			// Continuous pose only while half-open active.
			for (EngineAnimationInstance instance : snapshot) {
				if (instance == null || !instance.isActiveAt(timelineTimeSeconds)) {
					continue;
				}
				contributePose(frame, instance, timelineTimeSeconds, world);
			}

			// Cleanup after crossing (BB-333): do not clear fired here — crossing already consumed.
			endingKeysScratch.clear();
			for (EngineAnimationInstance instance : snapshot) {
				if (instance != null && timelineTimeSeconds > instance.getEndTimeSeconds()) {
					endingKeysScratch.add(InfluenceInstanceKeys.key(instance));
				}
			}
			animationPlayer.removeEnded(timelineTimeSeconds);
			if (!endingKeysScratch.isEmpty()) {
				for (String key : endingKeysScratch) {
					lastProgressByInstance.remove(key);
					lastDocTimeByInstance.remove(key);
					appearanceTracker.clearInstance(key);
					// Keep impactVfxTracker.fired so the same play round cannot re-fire.
				}
				endingKeysScratch.clear();
			}
		} else if (animationPlayer != null && !animationPlayer.getCurrentFrameBlocks().isEmpty()) {
			animationPlayer.replaceCurrentFrameBlocks(Map.of());
		}

		if (hasBuilds) {
			buildSequencer.contributeExistenceMutations(frame, timelineTimeSeconds, world);
		}

		applyFrame(frame, animationPlayer, sink);
		lastFrame = frame.isEmpty() ? EMPTY_FRAME : frame;
		// BB-332: always advance playhead memory — including empty / blank regions.
		lastTickTimelineSeconds = timelineTimeSeconds;
		return frame.getWorldMutations().size();
	}

	private void contributePose(
		InfluenceFrame frame,
		EngineAnimationInstance instance,
		double timelineTimeSeconds,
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
		Map<String, Object> params = instance.getExtraParams();
		EffectContext ctx = new EffectContext(
			instance.getTarget().getCenter(),
			params,
			runtimeCameraPosition,
			runtimeCameraForward
		);
		double start = instance.getStartTimeSeconds();
		double duration = Math.max(0.01, instance.getEndTimeSeconds() - start);
		String presetId = preset.getId();
		boolean musical = ImpactAnchorTiming.usesMusicalImpact(presetId, params);
		float authoredPhase = ImpactPhaseMapper.remapAuthoredPhase(
			linearProgress, presetId, params, duration);

		// BB-349: Musical Drop/Pulse keep double phase until pose output.
		double musicalProgress = 0.0;
		double musicalUImpact = 0.0;
		if (musical) {
			if (timelineTimeSeconds < start) {
				musicalProgress = 0.0;
			} else if (timelineTimeSeconds >= instance.getEndTimeSeconds()) {
				musicalProgress = 1.0;
			} else {
				musicalProgress = (timelineTimeSeconds - start) / duration;
			}
			musicalUImpact = ImpactAnchorTiming.normalizedOffsetSeconds(params, duration) / duration;
		}

		// BB-348: shared curve sample once per instance, then apply per block.
		WeightedDropMotion.Sample dropSample = null;
		Float pulseScale = null;
		if (musical && "RhythmDrop".equals(presetId)) {
			float fallHeight = (float) ctx.paramDouble("meteorHeight", 6.0);
			dropSample = WeightedDropMotion.evaluate(
				musicalProgress, musicalUImpact, energy, fallHeight, params);
		} else if (musical && "Pulse".equals(presetId)) {
			pulseScale = PulseMotionStyle.scale(
				musicalProgress,
				musicalUImpact,
				energy,
				resolvePulsePeakScale(preset),
				PulseMotionStyle.fromParams(params));
		}

		for (BlockPos pos : instance.getTarget().getBlocks()) {
			var block = frame.animatedBlockFor(pos);
			block.resetToOriginal();
			if (dropSample != null) {
				Vec3d p = block.getPosition();
				// BB-344: bottom-anchor compensation for center-point renderer scale.
				double y = p.y + dropSample.heightAboveBaseline() + dropSample.bottomAnchorYOffset();
				block.setPosition(p.x, y, p.z);
				block.setScale(dropSample.scale());
			} else if (pulseScale != null) {
				block.setScale(pulseScale);
			} else {
				evaluator.applyPreset(block, preset, authoredPhase, energy, ctx);
			}
		}

		if (world != null) {
			appearanceTracker.contribute(
				instanceKey, instance, preset, frame, world, linearProgress, previousProgress, ctx);
		}
	}

	private void contributeImpactOnly(
		InfluenceFrame frame,
		EngineAnimationInstance instance,
		double timelineTimeSeconds,
		double previousTickTime,
		InfluenceSamplingIntent sampling
	) {
		if (instance.getTarget() == null || instance.getDefinition() == null) return;
		BlockInfluencePreset preset = instance.getDefinition().getPreset();
		String instanceKey = InfluenceInstanceKeys.key(instance);
		float linearProgress = instance.getProgress(timelineTimeSeconds);
		float previousProgress = lastProgressByInstance.getOrDefault(instanceKey, 0f);
		EffectContext ctx = new EffectContext(
			instance.getTarget().getCenter(),
			instance.getExtraParams(),
			runtimeCameraPosition,
			runtimeCameraForward
		);

		InfluenceSamplingIntent effective = sampling;
		// Explicit rewind under continuous play is still pose reconstruction (not Δt Seek guess).
		if ((sampling == InfluenceSamplingIntent.CONTINUOUS_PLAY
			|| sampling == InfluenceSamplingIntent.EXPORT_FRAME)
			&& Double.isFinite(previousTickTime)
			&& timelineTimeSeconds + 1e-9 < previousTickTime) {
			effective = InfluenceSamplingIntent.SEEK_POSE;
		}

		switch (effective) {
			case SEEK_POSE -> impactVfxTracker.syncSeek(
				instanceKey, instance, preset, timelineTimeSeconds, ctx);
			case INITIAL_PLAY, LOOP_RESTART -> impactVfxTracker.contribute(
				instanceKey,
				instance,
				preset,
				frame,
				linearProgress,
				previousProgress,
				timelineTimeSeconds,
				roundStartSeconds - ROUND_START_EPSILON,
				ctx
			);
			case EXPORT_FRAME, CONTINUOUS_PLAY -> {
				double prev = Double.isFinite(previousTickTime)
					? previousTickTime
					: roundStartSeconds - ROUND_START_EPSILON;
				impactVfxTracker.contribute(
					instanceKey,
					instance,
					preset,
					frame,
					linearProgress,
					previousProgress,
					timelineTimeSeconds,
					prev,
					ctx
				);
			}
		}
	}

	ImpactVfxTracker impactVfxTracker() {
		return impactVfxTracker;
	}

	public double lastTickTimelineSeconds() {
		return lastTickTimelineSeconds;
	}

	private static float resolvePulsePeakScale(BlockInfluencePreset preset) {
		if (preset == null) {
			return 1.3f;
		}
		for (ChannelSpec channel : preset.getChannels()) {
			if (channel != null
				&& channel.enabled()
				&& channel.path() == PathKind.SCALE_UNIFORM) {
				return channel.to() > 1f ? channel.to() : 1.3f;
			}
		}
		return 1.3f;
	}
}
