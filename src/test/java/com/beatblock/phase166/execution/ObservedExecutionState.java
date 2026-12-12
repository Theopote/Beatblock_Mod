package com.beatblock.phase166.execution;

import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.timeline.playback.BuildProgressDigest;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Snapshot of in-memory execution after Playback / Seek / Loop (Phase 1.6.6 Wave B class B).
 * <p>
 * BB-299 field semantics:
 * <ul>
 *   <li><b>Observed</b>: {@code world}, {@code submittedBuildProgress}, mixer gains,
 *       {@code impulseTriggeredCount}, {@code hasActiveBuildInstances}</li>
 *   <li><b>Resolved / Expected</b> (not GPU / Camera-driver applied): {@code camera} from
 *       {@code StageStateResolver}, {@code vfx} from {@code ExportVfxState.resolve},
 *       {@code expectedBuildProgress} from {@code BuildProgressDigest.fromProgram}</li>
 * </ul>
 * FOV is not on {@link TimelineCameraEvaluator.CameraSample} — treat as class-C manual check.
 */
public record ObservedExecutionState(
	double timeSeconds,
	Map<BlockPos, BlockState> world,
	Map<String, BuildProgressDigest> submittedBuildProgress,
	Map<String, BuildProgressDigest> expectedBuildProgress,
	TimelineCameraEvaluator.@Nullable CameraSample camera,
	ExportVfxState vfx,
	float masterGain,
	Map<String, Float> logicalStemGains,
	Map<String, Float> effectiveStemGains,
	int impulseTriggeredCount,
	boolean hasActiveBuildInstances,
	boolean audioBaselineCaptured
) {
	public ObservedExecutionState {
		world = freezeWorld(world);
		submittedBuildProgress = submittedBuildProgress != null
			? Map.copyOf(submittedBuildProgress) : Map.of();
		expectedBuildProgress = expectedBuildProgress != null
			? Map.copyOf(expectedBuildProgress) : Map.of();
		logicalStemGains = logicalStemGains != null ? Map.copyOf(logicalStemGains) : Map.of();
		effectiveStemGains = effectiveStemGains != null ? Map.copyOf(effectiveStemGains) : Map.of();
		vfx = vfx != null ? vfx : ExportVfxState.resolve(java.util.List.of(), timeSeconds);
	}

	private static Map<BlockPos, BlockState> freezeWorld(@Nullable Map<BlockPos, BlockState> world) {
		if (world == null || world.isEmpty()) {
			return Map.of();
		}
		Map<BlockPos, BlockState> copy = new LinkedHashMap<>();
		for (Map.Entry<BlockPos, BlockState> e : world.entrySet()) {
			if (e.getKey() != null && e.getValue() != null) {
				copy.put(e.getKey().toImmutable(), e.getValue());
			}
		}
		return Map.copyOf(copy);
	}

	public boolean worldEquals(ObservedExecutionState other) {
		return other != null && Objects.equals(world, other.world);
	}
}
