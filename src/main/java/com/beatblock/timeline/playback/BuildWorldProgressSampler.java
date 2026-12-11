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
 * Reads authoritative {@link BlockState} after mutation settlement — never uses
 * sequencer {@code placedCount} / Submitted digests as Applied evidence.
 * <p>
 * BB-272: {@link #verifyFullRegion} checks the entire BUILD order against Expected
 * completed prefix + frozen baseline for unfinished cells (not AIR-by-default).
 */
public final class BuildWorldProgressSampler {

	/** Full-region Applied verification outcome (BB-272). */
	public enum RegionAlignment {
		VERIFIED,
		MISMATCH,
		UNVERIFIED
	}

	/**
	 * Result of scanning every ordered BUILD cell against Expected + baseline.
	 */
	public record RegionVerification(
		RegionAlignment alignment,
		@Nullable String detail,
		int matchedCompleted,
		int totalBlocks
	) {
		public static RegionVerification verified(int matchedCompleted, int totalBlocks) {
			return new RegionVerification(RegionAlignment.VERIFIED, null, matchedCompleted, totalBlocks);
		}

		public static RegionVerification mismatch(String detail, int matchedCompleted, int totalBlocks) {
			return new RegionVerification(RegionAlignment.MISMATCH, detail, matchedCompleted, totalBlocks);
		}

		public static RegionVerification unverified(String detail, int matchedCompleted, int totalBlocks) {
			return new RegionVerification(RegionAlignment.UNVERIFIED, detail, matchedCompleted, totalBlocks);
		}

		public boolean verified() {
			return alignment == RegionAlignment.VERIFIED;
		}
	}

	private BuildWorldProgressSampler() {}

	/**
	 * Sample Applied digests for Expected BUILD targets by reading world BlockState
	 * along each compiled BUILD order (prefix progress only — not a VERIFIED gate).
	 */
	public static Map<String, BuildProgressDigest> sample(
		@Nullable CompiledTimelineSnapshot program,
		double timeSeconds,
		@Nullable BlockStateLookup world
	) {
		if (program == null || world == null) {
			return Map.of();
		}
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, timeSeconds);
		if (expected.isEmpty()) {
			return Map.of();
		}
		Map<String, CompiledStageEvent> byKey = indexEligibleBuilds(program);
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

	/**
	 * Capture baseline BlockStates for positions that BUILD (or other mutations) may touch.
	 * Call after journal restore and before reconstruction (BB-272).
	 */
	public static Map<BlockPos, BlockState> captureBaseline(
		@Nullable Iterable<BlockPos> positions,
		@Nullable BlockStateLookup world
	) {
		if (positions == null || world == null) {
			return Map.of();
		}
		Map<BlockPos, BlockState> baseline = new LinkedHashMap<>();
		for (BlockPos pos : positions) {
			if (pos == null) {
				continue;
			}
			BlockState state = world.getBlockState(pos);
			if (state == null) {
				continue;
			}
			baseline.put(pos.toImmutable(), state);
		}
		return Map.copyOf(baseline);
	}

	/**
	 * Verify every Expected BUILD target's full ordered region against world + baseline.
	 * Missing baseline for unfinished cells → {@link RegionAlignment#UNVERIFIED}.
	 */
	public static RegionVerification verifyFullRegion(
		@Nullable CompiledTimelineSnapshot program,
		double timeSeconds,
		@Nullable BlockStateLookup world,
		@Nullable Map<BlockPos, BlockState> baseline
	) {
		if (program == null || world == null) {
			return RegionVerification.unverified("missing program or world", 0, 0);
		}
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, timeSeconds);
		if (expected.isEmpty()) {
			return RegionVerification.verified(0, 0);
		}
		Map<BlockPos, BlockState> base = baseline != null ? baseline : Map.of();
		Map<String, CompiledStageEvent> byKey = indexEligibleBuilds(program);
		int matchedTotal = 0;
		int blockTotal = 0;
		for (Map.Entry<String, BuildProgressDigest> entry : expected.entrySet()) {
			CompiledStageEvent compiled = byKey.get(entry.getKey());
			if (compiled == null) {
				return RegionVerification.unverified(
					"missing compiled BUILD for target " + entry.getKey(), matchedTotal, blockTotal);
			}
			BuildProgressDigest exp = entry.getValue();
			RegionVerification one = verifyOneFullRegion(
				compiled, exp.completedBlockCount(), world, base);
			blockTotal += one.totalBlocks();
			matchedTotal += one.matchedCompleted();
			if (!one.verified()) {
				String detail = one.detail() != null
					? one.detail() + " (target=" + entry.getKey() + ")"
					: "region verify failed for " + entry.getKey();
				return new RegionVerification(one.alignment(), detail, matchedTotal, blockTotal);
			}
		}
		return RegionVerification.verified(matchedTotal, blockTotal);
	}

	static RegionVerification verifyOneFullRegion(
		CompiledStageEvent compiled,
		int expectedCompleted,
		BlockStateLookup world,
		Map<BlockPos, BlockState> baseline
	) {
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		if (ordered.isEmpty()) {
			return RegionVerification.verified(0, 0);
		}
		BuildOpKind op = BuildOpKind.resolve(compiled);
		Map<BlockPos, BlockState> perBlock = null;
		var buildLayer = compiled.buildLayer();
		if (buildLayer != null) {
			perBlock = buildLayer.capturedStates();
		}
		BlockState defaultDesired = resolveDesiredState(compiled, op);
		int done = Math.max(0, Math.min(expectedCompleted, ordered.size()));
		int matched = 0;
		for (int i = 0; i < ordered.size(); i++) {
			BlockPos pos = ordered.get(i);
			if (pos == null) {
				return RegionVerification.unverified(
					"null BUILD position at index " + i, matched, ordered.size());
			}
			BlockState desired = defaultDesired;
			if (perBlock != null) {
				BlockState layered = perBlock.get(pos);
				if (layered != null) {
					desired = layered;
				}
			}
			BlockState actual = world.getBlockState(pos);
			if (actual == null) {
				return RegionVerification.unverified(
					"unreadable BlockState at " + pos, matched, ordered.size());
			}
			if (i < done) {
				if (!desired.equals(actual)) {
					return RegionVerification.mismatch(
						"completed cell mismatch at " + pos
							+ ": expected=" + desired + ", actual=" + actual,
						matched,
						ordered.size());
				}
				matched++;
			} else {
				BlockState expectedBaseline = baseline.get(pos);
				if (expectedBaseline == null) {
					return RegionVerification.unverified(
						"missing baseline for unfinished cell " + pos, matched, ordered.size());
				}
				if (!expectedBaseline.equals(actual)) {
					return RegionVerification.mismatch(
						"unfinished cell drifted from baseline at " + pos
							+ ": baseline=" + expectedBaseline + ", actual=" + actual
							+ ", desiredIfBuilt=" + desired,
						matched,
						ordered.size());
				}
			}
		}
		return RegionVerification.verified(matched, ordered.size());
	}

	private static Map<String, CompiledStageEvent> indexEligibleBuilds(CompiledTimelineSnapshot program) {
		Map<String, CompiledStageEvent> out = new LinkedHashMap<>();
		for (CompiledStageEvent compiled : program.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) {
				continue;
			}
			TimelineAnimationEvent event = compiled.event();
			if (event.getActionMode() != TimelineAnimationActionMode.BUILD) {
				continue;
			}
			if (compiled.semantics() == PlaybackSemantics.TRANSIENT) {
				continue;
			}
			if (!StageEventEligibility.isEligible(compiled)) {
				continue;
			}
			String targetId = event.getTargetObjectId();
			String key = targetId != null && !targetId.isBlank() ? targetId : "event:" + event.getEventId();
			out.putIfAbsent(key, compiled);
		}
		return out;
	}

	private static @Nullable BuildProgressDigest sampleOne(
		CompiledStageEvent compiled,
		BlockStateLookup world
	) {
		TimelineAnimationEvent event = compiled.event();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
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
	 * the intended post-mutation state for this op (progress digest only).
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
