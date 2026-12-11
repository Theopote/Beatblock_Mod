package com.beatblock.client.export;

import com.beatblock.client.MutationReceipt;
import com.beatblock.timeline.playback.BuildCompositionValidator;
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
 * 消除导出路径中重复调用 {@link StageStateResolver#resolve} 的双份状态解析风险。
 * <p>
 * Batch Success（MutationReceipt）与 Build State Alignment（per-target digests）必须分离（BB-250）。
 */
public final class ExportStageStateApplier {

	private ExportStageStateApplier() {}

	/** BUILD 进度对齐状态（BB-250）。严格导出不得将 {@link #UNVERIFIED} 当成成功。 */
	public enum BuildAlignment {
		/** 无 Expected BUILD，或已用 Applied digests 证明对齐。 */
		VERIFIED,
		/** Applied digests 与 Expected 不一致，或 batch 失败。 */
		MISMATCH,
		/** 有 Expected BUILD 但缺少 Applied digests（不可用整帧 receipt 冒充）。 */
		UNVERIFIED
	}

	/**
	 * Structured export verification reason (BB-289).
	 * Structural failures must not be overridden by full-region VERIFIED.
	 */
	public enum VerificationFailure {
		NONE,
		UNSUPPORTED_COMPOSITION,
		STAGE_LABEL_MISMATCH,
		MUTATION_FAILED,
		MISSING_EVIDENCE,
		WORLD_STATE_MISMATCH,
		/** Prefix digest mismatch — diagnostic only when region authority applies. */
		PREFIX_DIGEST_MISMATCH
	}

	/**
	 * 由权威 {@link VideoExportFrameState} 派生出的单帧舞台应用计划。
	 */
	public record ApplyPlan(
		double timelineTimeSeconds,
		PlaybackStateDigest expectedDigest,
		List<BlockPos> requiredBuildBlockPositions,
		List<BlockPos> requiredMutationPositions,
		ExportVfxState vfxState,
		boolean reusedResolvedStage
	) {
		public ApplyPlan {
			requiredBuildBlockPositions = List.copyOf(
				requiredBuildBlockPositions != null ? requiredBuildBlockPositions : List.of()
			);
			requiredMutationPositions = List.copyOf(
				requiredMutationPositions != null ? requiredMutationPositions : List.of()
			);
			vfxState = vfxState != null ? vfxState : new ExportVfxState(null, null);
		}

		/** 兼容旧构造：预加载默认等于可见集。 */
		public ApplyPlan(
			double timelineTimeSeconds,
			PlaybackStateDigest expectedDigest,
			List<BlockPos> requiredBuildBlockPositions,
			ExportVfxState vfxState,
			boolean reusedResolvedStage
		) {
			this(
				timelineTimeSeconds,
				expectedDigest,
				requiredBuildBlockPositions,
				requiredBuildBlockPositions,
				vfxState,
				reusedResolvedStage
			);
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
		@Nullable String mismatchDetail,
		boolean buildProgressAppliedVerified,
		BuildAlignment buildAlignment,
		VerificationFailure failure
	) {
		public ApplyVerification {
			expectedStageLabels = Map.copyOf(expectedStageLabels != null ? expectedStageLabels : Map.of());
			appliedStageLabels = Map.copyOf(appliedStageLabels != null ? appliedStageLabels : Map.of());
			buildAlignment = buildAlignment != null ? buildAlignment : BuildAlignment.UNVERIFIED;
			failure = failure != null ? failure : VerificationFailure.NONE;
		}

		/** Structural gate: region verify must not override these failures (BB-289). */
		public boolean isStructuralFailure() {
			return failure == VerificationFailure.UNSUPPORTED_COMPOSITION
				|| failure == VerificationFailure.STAGE_LABEL_MISMATCH
				|| failure == VerificationFailure.MUTATION_FAILED;
		}

		/** 兼容旧 7 参构造（无 failure 字段）。 */
		public ApplyVerification(
			boolean aligned,
			Map<String, String> expectedStageLabels,
			Map<String, String> appliedStageLabels,
			int preloadedBlockCount,
			@Nullable String mismatchDetail,
			boolean buildProgressAppliedVerified,
			BuildAlignment buildAlignment
		) {
			this(
				aligned,
				expectedStageLabels,
				appliedStageLabels,
				preloadedBlockCount,
				mismatchDetail,
				buildProgressAppliedVerified,
				buildAlignment,
				aligned ? VerificationFailure.NONE : VerificationFailure.MISSING_EVIDENCE
			);
		}

		/** 兼容旧 6 参构造。 */
		public ApplyVerification(
			boolean aligned,
			Map<String, String> expectedStageLabels,
			Map<String, String> appliedStageLabels,
			int preloadedBlockCount,
			@Nullable String mismatchDetail,
			boolean buildProgressAppliedVerified
		) {
			this(
				aligned,
				expectedStageLabels,
				appliedStageLabels,
				preloadedBlockCount,
				mismatchDetail,
				buildProgressAppliedVerified,
				buildProgressAppliedVerified ? BuildAlignment.VERIFIED : BuildAlignment.UNVERIFIED
			);
		}

		/** 兼容旧 5 参构造。 */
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
				resolved.requiredMutationPositions(),
				frameState.vfxState(),
				true
			);
		}
		ResolvedStageState fallback = StageStateResolver.resolve(snapshot, time);
		return new ApplyPlan(
			time,
			frameState.stageState(),
			fallback.requiredBuildBlockPositions(),
			fallback.requiredMutationPositions(),
			frameState.vfxState(),
			false
		);
	}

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
	 * 核验舞台重建后的 Applied 证据（BB-250）。
	 * <ul>
	 *   <li>有 Expected BUILD 时：必须提供 {@code appliedBuildProgress} 才能 VERIFIED</li>
	 *   <li>{@code mutationReceipt} 仅作 Batch Success 门禁，不能单独证明 Build Alignment</li>
	 *   <li>NO_OP / 无关成功写入不能证明非空 BUILD</li>
	 * </ul>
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

			// BB-261: unsupported BUILD composition cannot claim VERIFIED (Phase 2.2 deferred).
			if (BuildCompositionValidator.hasUnsupportedComposition(snapshot)) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"unsupported build composition: " + BuildCompositionValidator.unsupportedCompositionDetail(snapshot),
					false,
					BuildAlignment.UNVERIFIED,
					VerificationFailure.UNSUPPORTED_COMPOSITION
				);
			}

			if (!Objects.equals(expectedLabels, actualLabels)) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"stage labels mismatch: expected=" + expectedLabels + ", actual=" + actualLabels,
					false,
					BuildAlignment.MISMATCH,
					VerificationFailure.STAGE_LABEL_MISMATCH
				);
			}

			Map<String, BuildProgressDigest> expectedProgress =
				expectedDigest != null ? expectedDigest.buildProgress() : Map.of();
			boolean expectsBuild = !expectedProgress.isEmpty() && sumCompleted(expectedProgress) > 0;

			if (mutationReceipt != null && !mutationReceipt.isStrictSuccess()) {
				return new ApplyVerification(
					false,
					expectedLabels,
					actualLabels,
					preload,
					"mutation receipt not strict success: " + mutationReceipt,
					false,
					BuildAlignment.MISMATCH,
					VerificationFailure.MUTATION_FAILED
				);
			}

			if (appliedBuildProgress != null) {
				if (!Objects.equals(expectedProgress, appliedBuildProgress)) {
					return new ApplyVerification(
						false,
						expectedLabels,
						actualLabels,
						preload,
						"build progress mismatch: expected=" + expectedProgress
							+ ", applied=" + appliedBuildProgress,
						true,
						BuildAlignment.MISMATCH,
						VerificationFailure.PREFIX_DIGEST_MISMATCH
					);
				}
				return new ApplyVerification(
					true, expectedLabels, actualLabels, preload, null, true,
					BuildAlignment.VERIFIED, VerificationFailure.NONE);
			}

			if (!expectsBuild) {
				// No BUILD progress to prove — labels (+ optional batch) are enough.
				return new ApplyVerification(
					true, expectedLabels, actualLabels, preload, null, false,
					BuildAlignment.VERIFIED, VerificationFailure.NONE);
			}

			// Expected BUILD without per-target Applied digests → UNVERIFIED (BB-250).
			// Receipt alone (including NO_OP / unrelated PLACE) must not claim VERIFIED.
			return new ApplyVerification(
				false,
				expectedLabels,
				actualLabels,
				preload,
				"expected build progress lacks applied digests; receipt alone cannot prove alignment"
					+ (mutationReceipt != null ? ": " + mutationReceipt : ""),
				false,
				BuildAlignment.UNVERIFIED,
				VerificationFailure.MISSING_EVIDENCE
			);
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
