package com.beatblock.timeline.playback;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 舞台状态的唯一语义入口：从冻结 {@link CompiledTimelineSnapshot} 解析 time T 的期望态。
 * <p>
 * Scrub → 视觉预览；Formal rewind / Loop / Export → 权威写入；逻辑态均由此解析，
 * 避免 UI Seek 与 Formal Seek 各写一套「应该是什么」。
 */
public final class StageStateResolver {

	private StageStateResolver() {}

	public static ResolvedStageState resolve(CompiledTimelineSnapshot program, double timeSeconds) {
		return resolve(program, timeSeconds, null, 0f, 0f);
	}

	public static ResolvedStageState resolve(
		CompiledTimelineSnapshot program,
		double timeSeconds,
		@Nullable Vec3d cameraAnchor,
		float fallbackYawDeg,
		float fallbackPitchDeg
	) {
		if (program == null) {
			throw new IllegalArgumentException("program must not be null");
		}
		if (!Double.isFinite(timeSeconds)) {
			throw new IllegalArgumentException("timeSeconds must be finite");
		}
		double t = Math.max(0.0, timeSeconds);
		PlaybackStateDigest digest = PlaybackStateDigest.reconstructAt(program, t);
		ExportVfxState vfx = ExportVfxState.resolve(program.globalEvents(), t);
		List<BlockPos> visibleBlocks = collectVisibleBuildBlocks(program, t, digest.buildProgress());
		List<BlockPos> mutationBlocks = collectRequiredMutationPositions(program, t);

		TimelineCameraEvaluator.CameraSample camera = null;
		if (cameraAnchor != null) {
			camera = TimelineCameraEvaluator.evaluate(
				program.cameraTrack(),
				program.bpm(),
				t,
				cameraAnchor,
				fallbackYawDeg,
				fallbackPitchDeg
			);
		}

		return new ResolvedStageState(
			t,
			digest.stageStates(),
			digest.buildProgress(),
			digest.globalStates(),
			vfx,
			visibleBlocks,
			mutationBlocks,
			camera
		);
	}

	/**
	 * 收集 time T 时仍应可见的 BUILD 方块坐标。
	 * <p>
	 * 同一目标的多个 BUILD / DISSOLVE 事件以 {@link BuildProgressDigest#eventId()} 为准，
	 * 只取最终覆盖该目标的事件，避免用后一事件的完成数去切前一事件的方块序（BB-248）。
	 */
	static List<BlockPos> collectRequiredBuildBlocks(
		CompiledTimelineSnapshot program,
		double timeSeconds,
		Map<String, BuildProgressDigest> progressByTarget
	) {
		return collectVisibleBuildBlocks(program, timeSeconds, progressByTarget);
	}

	static List<BlockPos> collectVisibleBuildBlocks(
		CompiledTimelineSnapshot program,
		double timeSeconds,
		Map<String, BuildProgressDigest> progressByTarget
	) {
		if (program == null || progressByTarget == null || progressByTarget.isEmpty()) {
			return List.of();
		}
		List<BlockPos> out = new ArrayList<>();
		for (CompiledStageEvent compiled : program.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) continue;
			if (compiled.semantics() == PlaybackSemantics.TRANSIENT) continue;
			if (!StageEventEligibility.isEligible(compiled)) continue;
			TimelineAnimationEvent event = compiled.event();
			if (event.getActionMode() != TimelineAnimationActionMode.BUILD) continue;
			if (event.getTimeSeconds() > timeSeconds) continue;

			CompiledStageTarget target = compiled.target();
			if (target == null || target.blocks().isEmpty()) continue;
			String key = event.getTargetObjectId().isBlank()
				? "event:" + compiled.stableSequence()
				: event.getTargetObjectId();
			BuildProgressDigest progress = progressByTarget.get(key);
			if (progress == null) continue;
			// Only the winning (last) event for this target contributes required blocks.
			if (!progress.eventId().isBlank() && !progress.eventId().equals(event.getEventId())) {
				continue;
			}

			List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
			BuildOpKind op = BuildOpKind.resolve(compiled);
			List<BlockPos> visible = BuildProgressDigest.visibleBlocks(
				ordered, progress.completedBlockCount(), op.usesDissolveVisibility());
			for (BlockPos pos : visible) {
				if (pos != null) out.add(pos.toImmutable());
			}
		}
		return List.copyOf(out);
	}

	/**
	 * Mutation / chunk preload set: union of all BUILD/DISSOLVE/PLACE/CLEAR target blocks
	 * that have started by {@code timeSeconds}, including already-cleared positions (BB-252).
	 */
	static List<BlockPos> collectRequiredMutationPositions(
		CompiledTimelineSnapshot program,
		double timeSeconds
	) {
		if (program == null) {
			return List.of();
		}
		Set<BlockPos> out = new LinkedHashSet<>();
		for (CompiledStageEvent compiled : program.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) continue;
			if (compiled.semantics() == PlaybackSemantics.TRANSIENT) continue;
			if (!StageEventEligibility.isEligible(compiled)) continue;
			TimelineAnimationEvent event = compiled.event();
			TimelineAnimationActionMode mode = event.getActionMode();
			if (mode != TimelineAnimationActionMode.BUILD
				&& mode != TimelineAnimationActionMode.PLACE
				&& mode != TimelineAnimationActionMode.CLEAR) {
				continue;
			}
			if (event.getTimeSeconds() > timeSeconds) continue;
			CompiledStageTarget target = compiled.target();
			if (target == null || target.blocks().isEmpty()) continue;
			for (BlockPos pos : target.blocks()) {
				if (pos != null) out.add(pos.toImmutable());
			}
		}
		return List.copyOf(out);
	}
}
