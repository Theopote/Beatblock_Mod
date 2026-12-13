package com.beatblock.engine.influence;

import com.beatblock.engine.EffectContext;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.timeline.impact.ImpactAnchorMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import net.minecraft.util.math.BlockPos;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * VFX 通道：一次性 Impact 粒子触发。
 * <ul>
 *   <li>{@link ImpactAnchorMode#LEGACY_START}：归一化进度越过阈值（默认 t ≥ 0.92）</li>
 *   <li>{@link ImpactAnchorMode#MUSICAL_IMPACT}：文档时间边沿
 *       {@code previousDocTime < impactTime <= currentDocTime}</li>
 * </ul>
 * Seek / scrub 通过 {@link #syncSeek} 只武装状态、不补发历史粒子。
 */
public final class ImpactVfxTracker {

	private static final float DEFAULT_THRESHOLD = 0.92f;

	private final Set<String> fired = new HashSet<>();

	/**
	 * 每帧调用：若本帧正好越过触发点，对目标方块各派发一次 VFX。
	 *
	 * @param documentProgress linear progress from {@code getProgress} (not remapped)
	 * @param previousProgress previous linear progress
	 * @param currentDocTime   absolute timeline seconds for this sample
	 * @param previousDocTime  previous absolute timeline seconds ({@code NaN} ⇒ first sample)
	 */
	public void contribute(
		String instanceKey,
		EngineAnimationInstance instance,
		BlockInfluencePreset preset,
		InfluenceFrame frame,
		float documentProgress,
		float previousProgress,
		double currentDocTime,
		double previousDocTime,
		EffectContext ctx
	) {
		if (instance == null || preset == null || frame == null || ctx == null) return;
		if (!presetHasImpactVfx(preset)) return;
		if (fired.contains(instanceKey)) return;

		Map<String, Object> params = ctx.getExtraParams();
		String animationType = preset.getId();
		boolean musical = ImpactAnchorTiming.usesMusicalImpact(animationType, params);

		boolean crossed;
		float eventProgress;
		if (musical) {
			double start = instance.getStartTimeSeconds();
			double duration = Math.max(0.01, instance.getEndTimeSeconds() - start);
			double impactTime = ImpactAnchorTiming.impactTimeSeconds(start, params, duration);
			crossed = crossesImpact(previousDocTime, currentDocTime, impactTime);
			eventProgress = documentProgress;
		} else {
			float threshold = (float) ctx.paramDouble("impactThreshold", DEFAULT_THRESHOLD);
			// BB-342: after play-round / export rebuild, lastProgress may reset to 0 while
			// previousDocTime is already past the threshold — derive previous from sample time.
			float effectivePrevious = previousProgress;
			if (Double.isFinite(previousDocTime)) {
				effectivePrevious = instance.getProgress(previousDocTime);
			}
			crossed = documentProgress >= threshold && effectivePrevious < threshold;
			eventProgress = documentProgress;
		}
		if (!crossed) {
			return;
		}

		String kind = stringParam(ctx, "impactVfxKind", "rhythm_impact");
		double eventTimeSeconds = instance.getStartTimeSeconds()
			+ eventProgress * Math.max(0.01, instance.getEndTimeSeconds() - instance.getStartTimeSeconds());
		if (musical) {
			double start = instance.getStartTimeSeconds();
			double duration = Math.max(0.01, instance.getEndTimeSeconds() - start);
			eventTimeSeconds = ImpactAnchorTiming.impactTimeSeconds(start, params, duration);
		}

		for (BlockPos pos : instance.getTarget().getBlocks()) {
			if (pos == null) continue;
			frame.addVfxTrigger(new VfxTrigger(kind, pos.toImmutable(), eventTimeSeconds, instance.getEnergy()));
		}
		fired.add(instanceKey);
	}

	/**
	 * Backward-compatible overload used by existing tests (Legacy normalized edge only).
	 */
	public void contribute(
		String instanceKey,
		EngineAnimationInstance instance,
		BlockInfluencePreset preset,
		InfluenceFrame frame,
		float t,
		float previousT,
		EffectContext ctx
	) {
		double start = instance != null ? instance.getStartTimeSeconds() : 0.0;
		double duration = instance != null
			? Math.max(0.01, instance.getEndTimeSeconds() - instance.getStartTimeSeconds())
			: 1.0;
		double currentDoc = start + clamp01(t) * duration;
		double previousDoc = start + clamp01(previousT) * duration;
		contribute(instanceKey, instance, preset, frame, t, previousT, currentDoc, previousDoc, ctx);
	}

	/**
	 * Seek / scrub reconstruction: arm fired state without spawning.
	 * {@code currentDocTime >= impactTime} → mark fired; else clear.
	 */
	public void syncSeek(
		String instanceKey,
		EngineAnimationInstance instance,
		BlockInfluencePreset preset,
		double currentDocTime,
		EffectContext ctx
	) {
		if (instanceKey == null || instance == null || preset == null) {
			return;
		}
		if (!presetHasImpactVfx(preset)) {
			return;
		}
		Map<String, Object> params = ctx != null ? ctx.getExtraParams() : Map.of();
		String animationType = preset.getId();
		if (ImpactAnchorTiming.usesMusicalImpact(animationType, params)) {
			double start = instance.getStartTimeSeconds();
			double duration = Math.max(0.01, instance.getEndTimeSeconds() - start);
			double impactTime = ImpactAnchorTiming.impactTimeSeconds(start, params, duration);
			if (currentDocTime >= impactTime) {
				fired.add(instanceKey);
			} else {
				fired.remove(instanceKey);
			}
			return;
		}
		float threshold = ctx != null
			? (float) ctx.paramDouble("impactThreshold", DEFAULT_THRESHOLD)
			: DEFAULT_THRESHOLD;
		float progress = instance.getProgress(currentDocTime);
		if (progress >= threshold) {
			fired.add(instanceKey);
		} else {
			fired.remove(instanceKey);
		}
	}

	public void clearInstance(String instanceKey) {
		fired.remove(instanceKey);
	}

	/** Full play-round reset (BB-334). */
	public void clearAll() {
		fired.clear();
	}

	public boolean hasFired(String instanceKey) {
		return instanceKey != null && fired.contains(instanceKey);
	}

	/** {@code previousDocTime < impactTime <= currentDocTime}; first sample uses {@code -∞} prev when NaN. */
	static boolean crossesImpact(double previousDocTime, double currentDocTime, double impactTime) {
		if (!Double.isFinite(currentDocTime) || !Double.isFinite(impactTime)) {
			return false;
		}
		double prev = Double.isFinite(previousDocTime) ? previousDocTime : Double.NEGATIVE_INFINITY;
		return prev < impactTime && impactTime <= currentDocTime;
	}

	private static boolean presetHasImpactVfx(BlockInfluencePreset preset) {
		return !preset.channelsFor(InfluenceDimension.VFX).isEmpty();
	}

	private static String stringParam(EffectContext ctx, String key, String fallback) {
		Object raw = ctx.getExtraParams().get(key);
		return raw != null ? String.valueOf(raw) : fallback;
	}

	private static float clamp01(float v) {
		if (v <= 0f) return 0f;
		if (v >= 1f) return 1f;
		return v;
	}
}
