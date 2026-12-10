package com.beatblock.timeline.playback;

import com.beatblock.selection.BlockStateLookup;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * World-verified Applied BUILD digests (BB-261).
 * Reads authoritative {@link BlockState} after mutation settlement — never uses
 * sequencer {@code placedCount} / Submitted digests as Applied evidence.
 */
public final class BuildWorldProgressSampler {

	private BuildWorldProgressSampler() {}

	/**
	 * Sample Applied digests for Expected BUILD targets by reading world BlockState
	 * along each compiled BUILD order.
	 */
	public static Map<String, BuildProgressDigest> sample(
		@Nullable CompiledTimelineSnapshot program,
		double timeSeconds,
		@Nullable BlockStateLookup world
	) {
		if (program == null || world == null || !Double.isFinite(timeSeconds)) {
			return Map.of();
		}
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, timeSeconds);
		if (expected.isEmpty()) {
			return Map.of();
		}
		Map<String, CompiledStageEvent> byKey = indexEligibleBuilds(program, timeSeconds);
		Map<String, BuildProgressDigest> applied = new LinkedHashMap<>();
		for (Map.Entry<String, BuildProgressDigest> entry : expected.entrySet()) {
			CompiledStageEvent compiled = byKey.get(entry.getKey());
			if (compiled == null) {
				continue;
			}
			BuildProgressDigest digest = sampleOne(compiled, world);
			if (digest != null) {
				applied.put(entry.getKey(), digest);
			}
		}
		return Map.copyOf(applied);
	}

	private static Map<String, CompiledStageEvent> indexEligibleBuilds(
		CompiledTimelineSnapshot program,
		double timeSeconds
	) {
		Map<String, CompiledStageEvent> out = new LinkedHashMap<>();
		for (CompiledStageEvent compiled : program.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) {
				continue;
			}
			if (compiled.semantics() == PlaybackSemantics.TRANSIENT) {
				continue;
			}
			if (!StageEventEligibility.isEligible(compiled)) {
				continue;
			}
			TimelineAnimationEvent event = compiled.event();
			if (event.getActionMode() != TimelineAnimationActionMode.BUILD) {
				continue;
			}
			if (event.getTimeSeconds() > timeSeconds) {
				continue;
			}
			String key = event.getTargetObjectId() != null && !event.getTargetObjectId().isBlank()
				? event.getTargetObjectId()
				: "event:" + compiled.stableSequence();
			out.put(key, compiled);
		}
		return out;
	}

	private static @Nullable BuildProgressDigest sampleOne(
		CompiledStageEvent compiled,
		BlockStateLookup world
	) {
		TimelineAnimationEvent event = compiled.event();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		int total = ordered.size();
		BuildOpKind op = BuildOpKind.resolve(compiled);
		int completed = countCompletedFromWorld(ordered, op, compiled, world);
		return BuildProgressDigest.fromPlacedProgress(
			event.getTargetObjectId(),
			event.getEventId(),
			ordered,
			completed,
			op
		);
	}

	/**
	 * Walk the BUILD order and count consecutive blocks whose world state matches
	 * the intended post-mutation state for this op.
	 */
	static int countCompletedFromWorld(
		List<BlockPos> ordered,
		BuildOpKind op,
		CompiledStageEvent compiled,
		BlockStateLookup world
	) {
		if (ordered == null || ordered.isEmpty() || world == null) {
			return 0;
		}
		Map<BlockPos, BlockState> perBlock = null;
		if (compiled.buildLayer() != null) {
			perBlock = compiled.buildLayer().capturedStates();
		}
		BlockState defaultDesired = resolveDesiredState(compiled, op);
		int completed = 0;
		for (BlockPos pos : ordered) {
			if (pos == null) {
				break;
			}
			BlockState desired = perBlock != null && perBlock.containsKey(pos)
				? perBlock.get(pos)
				: defaultDesired;
			if (desired == null) {
				desired = defaultDesired;
			}
			BlockState actual = world.getBlockState(pos);
			if (actual == null || !actual.equals(desired)) {
				break;
			}
			completed++;
		}
		return completed;
	}

	private static BlockState resolveDesiredState(CompiledStageEvent compiled, BuildOpKind op) {
		if (op == BuildOpKind.DISSOLVE || op == BuildOpKind.LAYER_REVEAL) {
			return Blocks.AIR.getDefaultState();
		}
		String placeBlockId = null;
		if (compiled.event() != null
			&& compiled.event().getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Build build) {
			placeBlockId = build.placeBlockId();
		}
		return resolveBuildBlockState(placeBlockId);
	}

	private static BlockState resolveBuildBlockState(@Nullable String placeBlockId) {
		if (placeBlockId == null || placeBlockId.isBlank()) {
			return Blocks.DIAMOND_BLOCK.getDefaultState();
		}
		try {
			Identifier id = Identifier.of(placeBlockId.trim());
			if (!Registries.BLOCK.containsId(id)) {
				return Blocks.DIAMOND_BLOCK.getDefaultState();
			}
			Block block = Registries.BLOCK.get(id);
			return block.getDefaultState();
		} catch (RuntimeException ex) {
			return Blocks.DIAMOND_BLOCK.getDefaultState();
		}
	}
}
