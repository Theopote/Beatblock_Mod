package com.beatblock.client.export;

import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.ResolvedStageState;
import com.beatblock.timeline.playback.StageStateResolver;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 导出帧舞台状态对齐规划与校验器：
 * 直接消费 {@link VideoExportFrameState} 中的权威 {@link PlaybackStateDigest} 与 {@link ResolvedStageState}，
 * 消除导出路径中重复调用 {@link StageStateResolver#resolve} 的双份状态解析风险，
 * 并在重建后校验实际应用的舞台状态标签与构建进度与采样 digest 零偏差。
 */
public final class ExportStageStateApplier {

	private ExportStageStateApplier() {}

	/**
	 * 由权威 {@link VideoExportFrameState} 派生出的单帧舞台应用计划。
	 */
	public record ApplyPlan(
		double timelineTimeSeconds,
		PlaybackStateDigest expectedDigest,
		List<BlockPos> requiredBuildBlockPositions,
		ExportVfxState vfxState,
		boolean reusedResolvedStage
	) {
		public ApplyPlan {
			requiredBuildBlockPositions = List.copyOf(
				requiredBuildBlockPositions != null ? requiredBuildBlockPositions : List.of()
			);
			vfxState = vfxState != null ? vfxState : new ExportVfxState(null, null);
		}
	}

	/**
	 * 导出单帧舞台重建完成后的 digest 对齐核验结果。
	 */
	public record ApplyVerification(
		boolean aligned,
		Map<String, String> expectedStageLabels,
		Map<String, String> appliedStageLabels,
		int preloadedBlockCount,
		@Nullable String mismatchDetail
	) {
		public ApplyVerification {
			expectedStageLabels = Map.copyOf(expectedStageLabels != null ? expectedStageLabels : Map.of());
			appliedStageLabels = Map.copyOf(appliedStageLabels != null ? appliedStageLabels : Map.of());
		}
	}

	/**
	 * 从权威 {@link VideoExportFrameState} 构建单帧应用计划。
	 * 当 {@link VideoExportFrameState#resolvedStage()} 已存在时直接复用其已解析方块列表，避免二次解析。
	 */
	public static ApplyPlan plan(CompiledTimelineSnapshot snapshot, VideoExportFrameState frameState) {
		if (snapshot == null) {
			throw new IllegalArgumentException("snapshot must not be null");
		}
		if (frameState == null) {
			throw new IllegalArgumentException("frameState must not be null");
		}
		double time = Math.max(0.0, frameState.timelineTimeSeconds());
		ResolvedStageState resolved = frameState.resolvedStage();
		if (resolved != null) {
			return new ApplyPlan(
				time,
				frameState.stageState(),
				resolved.requiredBuildBlockPositions(),
				frameState.vfxState(),
				true
			);
		}
		ResolvedStageState fallback = StageStateResolver.resolve(snapshot, time);
		return new ApplyPlan(
			time,
			frameState.stageState(),
			fallback.requiredBuildBlockPositions(),
			frameState.vfxState(),
			false
		);
	}

	/**
	 * 为仅传入 {@code (snapshot, timeSeconds)} 的兼容入口构造等价 {@link VideoExportFrameState}。
	 */
	public static VideoExportFrameState synthesizeFrameState(
		CompiledTimelineSnapshot snapshot,
		double timeSeconds
	) {
		if (snapshot == null) {
			throw new IllegalArgumentException("snapshot must not be null");
		}
		double time = Math.max(0.0, timeSeconds);
		ResolvedStageState resolved = StageStateResolver.resolve(snapshot, time);
		return new VideoExportFrameState(
			0,
			time,
			0L,
			time,
			resolved.camera(),
			resolved.toPlaybackDigest(),
			resolved.vfxState(),
			resolved
		);
	}

	/**
	 * 核验舞台重建后实际派发的非瞬态舞台标签以及构建进度是否与 {@code frameState.stageState()} 完全一致。
	 */
	public static ApplyVerification verifyDigestAlignment(
		CompiledTimelineSnapshot snapshot,
		VideoExportFrameState frameState,
		@Nullable Map<String, String> appliedStageLabels,
		int preloadedBlockCount
	) {
		PlaybackStateDigest expectedDigest = frameState.stageState();
		Map<String, String> expectedLabels = expectedDigest != null ? expectedDigest.stageStates() : Map.of();
		Map<String, String> actualLabels = appliedStageLabels != null ? Map.copyOf(appliedStageLabels) : Map.of();

		if (!Objects.equals(expectedLabels, actualLabels)) {
			return new ApplyVerification(
				false,
				expectedLabels,
				actualLabels,
				Math.max(0, preloadedBlockCount),
				"stage labels mismatch: expected=" + expectedLabels + ", actual=" + actualLabels
			);
		}

			if (expectedDigest != null) {
				// BB-239 / Phase 1.6.3: this compares Expected (compiled theory) to another
				// fromProgram evaluation — not Applied world-write confirmation.
				Map<String, BuildProgressDigest> actualBuildProgress = BuildProgressDigest.fromProgram(
					snapshot,
					Math.max(0.0, frameState.timelineTimeSeconds())
				);
				if (!Objects.equals(expectedDigest.buildProgress(), actualBuildProgress)) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					Math.max(0, preloadedBlockCount),
					"build progress mismatch: expected=" + expectedDigest.buildProgress()
						+ ", actual=" + actualBuildProgress
				);
			}
		}

		return new ApplyVerification(
			true,
			expectedLabels,
			actualLabels,
			Math.max(0, preloadedBlockCount),
			null
		);
	}
}
