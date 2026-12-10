package com.beatblock.client.export;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.ResolvedStageState;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** 单帧导出时刻的确定性逻辑状态（镜头 / 舞台 / VFX / 音频对齐）。 */
public record VideoExportFrameState(
	int frameIndex,
	double timelineTimeSeconds,
	long audioSampleIndex,
	double audioSourceTimeSeconds,
	TimelineCameraEvaluator.@Nullable CameraSample camera,
	PlaybackStateDigest stageState,
	ExportVfxState vfxState,
	@Nullable ResolvedStageState resolvedStage
) {
	/** 兼容构造：不含完整 {@link ResolvedStageState} 时仍保持原有 7 参签名。 */
	public VideoExportFrameState(
		int frameIndex,
		double timelineTimeSeconds,
		long audioSampleIndex,
		double audioSourceTimeSeconds,
		TimelineCameraEvaluator.@Nullable CameraSample camera,
		PlaybackStateDigest stageState,
		ExportVfxState vfxState
	) {
		this(
			frameIndex,
			timelineTimeSeconds,
			audioSampleIndex,
			audioSourceTimeSeconds,
			camera,
			stageState,
			vfxState,
			null
		);
	}

	/** 可见 BUILD 方块（digest / 呈现对齐）。 */
	public List<BlockPos> requiredBuildBlockPositions() {
		return resolvedStage != null ? resolvedStage.requiredBuildBlockPositions() : List.of();
	}

	/** Chunk preload / mutation 并集（含已消隐，BB-252）。 */
	public List<BlockPos> requiredMutationPositions() {
		if (resolvedStage == null) {
			return List.of();
		}
		List<BlockPos> mutations = resolvedStage.requiredMutationPositions();
		return mutations.isEmpty() ? resolvedStage.requiredBuildBlockPositions() : mutations;
	}
}
