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

	/** 导出前需要确保已加载区块的方块坐标（直接复用 {@link ResolvedStageState} 采样结果）。 */
	public List<BlockPos> requiredBuildBlockPositions() {
		return resolvedStage != null ? resolvedStage.requiredBuildBlockPositions() : List.of();
	}
}
