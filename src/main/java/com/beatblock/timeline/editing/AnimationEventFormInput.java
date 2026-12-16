package com.beatblock.timeline.editing;

/**
 * 动画事件属性表单（已从 UI 缓冲解析为 typed 值）。
 * AE.3.2: {@code spatialReverse} / {@code propagationSpanSeconds} / {@code impactAlign}
 * 允许通过现有属性契约配置群体传播参数。
 */
public record AnimationEventFormInput(
	double timeSeconds,
	double durationSeconds,
	float energy,
	float energyThreshold,
	String actionMode,
	String animationId,
	String targetObjectId,
	boolean inheritGroupSpatial,
	String spatialMode,
	double spatialDelaySeconds,
	boolean stepDispatch,
	String stepStartMode,
	String stepCompletionMode,
	String pacingMode,
	int blocksPerBeat,
	double distancePaceSecondsPerBlock,
	double distancePaceMinGapSeconds,
	boolean cameraAdaptiveStep,
	boolean cameraFrustumGating,
	double cameraEdgePriority,
	boolean usePhaseAnimation,
	double entryDurationPercent,
	double idleDurationPercent,
	double exitDurationPercent,
	double cameraNearDistance,
	double cameraFarDistance,
	double cameraNearScale,
	double cameraFarScale,
	String placeBlockId,
	String flashBlockId,
	boolean vfxEnabled,
	boolean spatialReverse,
	double propagationSpanSeconds,
	String impactAlign
) {
	/** Legacy 31-arg form used by existing authoring tests. */
	public AnimationEventFormInput(
		double timeSeconds,
		double durationSeconds,
		float energy,
		float energyThreshold,
		String actionMode,
		String animationId,
		String targetObjectId,
		boolean inheritGroupSpatial,
		String spatialMode,
		double spatialDelaySeconds,
		boolean stepDispatch,
		String stepStartMode,
		String stepCompletionMode,
		String pacingMode,
		int blocksPerBeat,
		double distancePaceSecondsPerBlock,
		double distancePaceMinGapSeconds,
		boolean cameraAdaptiveStep,
		boolean cameraFrustumGating,
		double cameraEdgePriority,
		boolean usePhaseAnimation,
		double entryDurationPercent,
		double idleDurationPercent,
		double exitDurationPercent,
		double cameraNearDistance,
		double cameraFarDistance,
		double cameraNearScale,
		double cameraFarScale,
		String placeBlockId,
		String flashBlockId,
		boolean vfxEnabled
	) {
		this(
			timeSeconds, durationSeconds, energy, energyThreshold, actionMode, animationId, targetObjectId,
			inheritGroupSpatial, spatialMode, spatialDelaySeconds, stepDispatch, stepStartMode, stepCompletionMode,
			pacingMode, blocksPerBeat, distancePaceSecondsPerBlock, distancePaceMinGapSeconds,
			cameraAdaptiveStep, cameraFrustumGating, cameraEdgePriority, usePhaseAnimation,
			entryDurationPercent, idleDurationPercent, exitDurationPercent,
			cameraNearDistance, cameraFarDistance, cameraNearScale, cameraFarScale,
			placeBlockId, flashBlockId, vfxEnabled,
			false, -1.0, "FIRST"
		);
	}
}
