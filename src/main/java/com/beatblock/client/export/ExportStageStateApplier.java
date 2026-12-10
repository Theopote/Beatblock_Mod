package com.beatblock.client.export;

import com.beatblock.client.MutationReceipt;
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
 * 并在重建后校验实际应用的舞台状态标签与（可选）Applied 构建进度。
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
	 * <p>
	 * {@code buildProgressAppliedVerified} 为 true 时表示 BUILD 进度已用 Applied 证据核验
	 * （applied digests 或 MutationReceipt），而非理论自比（BB-239）。
	 */
	public record ApplyVerification(
		boolean aligned,
		Map<String, String> expectedStageLabels,
		Map<String, String> appliedStageLabels,
		int preloadedBlockCount,
		@Nullable String mismatchDetail,
		boolean buildProgressAppliedVerified
	) {
		public ApplyVerification {
			expectedStageLabels = Map.copyOf(expectedStageLabels != null ? expectedStageLabels : Map.of());
			appliedStageLabels = Map.copyOf(appliedStageLabels != null ? appliedStageLabels : Map.of());
		}

		/** 兼容旧 5 参构造：默认未做 Applied BUILD 核验。 */
		public ApplyVerification(
			boolean aligned,
			Map<String, String> expectedStageLabels,
			Map<String, String> appliedStageLabels,
			int preloadedBlockCount,
			@Nullable String mismatchDetail
		) {
			this(aligned, expectedStageLabels, appliedStageLabels, preloadedBlockCount, mismatchDetail, false);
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
	 * 核验舞台标签；不将 {@link BuildProgressDigest#fromProgram} 自比当作 Applied（BB-239）。
	 * BUILD 进度仅在调用方提供 Applied digests / MutationReceipt 时核验。
	 */
	public static ApplyVerification verifyDigestAlignment(
		CompiledTimelineSnapshot snapshot,
		VideoExportFrameState frameState,
		@Nullable Map<String, String> appliedStageLabels,
		int preloadedBlockCount
	) {
		return verifyDigestAlignment(
			snapshot, frameState, appliedStageLabels, preloadedBlockCount, null, null);
	}

	/**
	 * 核验舞台重建后的 Applied 证据。
	 *
	 * @param appliedBuildProgress 权威路径下由执行侧给出的 BUILD 进度；非 null 时与 Expected 比较
	 * @param mutationReceipt      权威世界写入回执；在缺少 per-target digests 时作 Applied 门禁
	 */
	public static ApplyVerification verifyDigestAlignment(
		CompiledTimelineSnapshot snapshot,
		VideoExportFrameState frameState,
		@Nullable Map<String, String> appliedStageLabels,
		int preloadedBlockCount,
		@Nullable Map<String, BuildProgressDigest> appliedBuildProgress,
		@Nullable MutationReceipt mutationReceipt
	) {
		PlaybackStateDigest expectedDigest = frameState.stageState();
		Map<String, String> expectedLabels = expectedDigest != null ? expectedDigest.stageStates() : Map.of();
		Map<String, String> actualLabels = appliedStageLabels != null ? Map.copyOf(appliedStageLabels) : Map.of();
		int preload = Math.max(0, preloadedBlockCount);

		if (!Objects.equals(expectedLabels, actualLabels)) {
			return new ApplyVerification(
				false,
				expectedLabels,
				actualLabels,
				preload,
				"stage labels mismatch: expected=" + expectedLabels + ", actual=" + actualLabels,
				false
			);
		}

		Map<String, BuildProgressDigest> expectedProgress =
			expectedDigest != null ? expectedDigest.buildProgress() : Map.of();

		if (appliedBuildProgress != null) {
			if (!Objects.equals(expectedProgress, appliedBuildProgress)) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"build progress mismatch: expected=" + expectedProgress
						+ ", applied=" + appliedBuildProgress,
					true
				);
			}
			if (mutationReceipt != null && !mutationReceipt.isStrictSuccess()) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"mutation receipt not strict success: " + mutationReceipt,
					true
				);
			}
			return new ApplyVerification(
				true, expectedLabels, actualLabels, preload, null, true);
		}

		if (mutationReceipt != null) {
			if (!mutationReceipt.isStrictSuccess()) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"mutation receipt not strict success: " + mutationReceipt,
					true
				);
			}
			int expectedCompleted = sumCompleted(expectedProgress);
			int worldConfirmed = mutationReceipt.applied() + mutationReceipt.alreadySatisfied();
			// Expected mid/complete BUILD with requested work but zero confirmed writes → not Applied.
			if (expectedCompleted > 0
				&& mutationReceipt.requested() > 0
				&& worldConfirmed <= 0) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"expected build progress requires world writes but receipt confirmed none: "
						+ mutationReceipt,
					true
				);
			}
			return new ApplyVerification(
				true, expectedLabels, actualLabels, preload, null, true);
		}

		// Labels-only path: digest-only / unit tests. Never theory-self-compare (BB-239).
		return new ApplyVerification(
			true, expectedLabels, actualLabels, preload, null, false);
	}

	private static int sumCompleted(Map<String, BuildProgressDigest> progress) {
		if (progress == null || progress.isEmpty()) {
			return 0;
		}
		int sum = 0;
		for (BuildProgressDigest digest : progress.values()) {
			if (digest != null) {
				sum += digest.completedBlockCount();
			}
		}
		return sum;
	}
}
