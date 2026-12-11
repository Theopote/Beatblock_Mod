package com.beatblock.timeline.playback;

import com.beatblock.engine.BlockBuildOrder;
import com.beatblock.engine.BuildSequenceMode;
import com.beatblock.engine.BuildSequencer;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import net.minecraft.util.math.BlockPos;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * BUILD 逻辑进度摘要：记录目标、已完成块数与可见方块集合指纹，
 * 用于区分「事件已调度」与「世界应呈现的建造进度」。
 */
public record BuildProgressDigest(
	String targetId,
	String eventId,
	int completedBlockCount,
	int totalBlockCount,
	String visibleBlockHash
) {
	public BuildProgressDigest {
		targetId = targetId != null ? targetId : "";
		eventId = eventId != null ? eventId : "";
		completedBlockCount = Math.max(0, completedBlockCount);
		totalBlockCount = Math.max(0, totalBlockCount);
		visibleBlockHash = visibleBlockHash != null ? visibleBlockHash : "";
	}

	public String fingerprint() {
		return targetId + "|" + eventId + "|" + completedBlockCount + "/" + totalBlockCount + "|" + visibleBlockHash;
	}

	/**
	 * Shared Expected/Applied progress map key (BB-279).
	 * Prefer targetId; when blank use {@code event:} + {@link CompiledStageEvent#stableSequence()}.
	 */
	public static String progressKey(@org.jspecify.annotations.Nullable String targetId, long stableSequence) {
		if (targetId != null && !targetId.isBlank()) {
			return targetId;
		}
		return "event:" + stableSequence;
	}

	public static String progressKey(CompiledStageEvent compiled) {
		if (compiled == null || compiled.event() == null) {
			return "event:0";
		}
		return progressKey(compiled.event().getTargetObjectId(), compiled.stableSequence());
	}

	/**
	 * 从冻结编译快照推导目标时刻的 BUILD 期望进度（不读 live Timeline / 不写世界）。
	 */
	public static Map<String, BuildProgressDigest> fromProgram(CompiledTimelineSnapshot program, double timeSeconds) {
		if (program == null) {
			return Map.of();
		}
		Map<String, BuildProgressDigest> out = new LinkedHashMap<>();
		double[] beats = program.referenceBeatTimesSeconds();
		double bpm = program.bpm();
		for (CompiledStageEvent compiled : program.compiledStageEvents()) {
			if (compiled == null || compiled.event() == null) continue;
			if (compiled.semantics() == PlaybackSemantics.TRANSIENT) continue;
			if (!StageEventEligibility.isEligible(compiled)) continue;
			TimelineAnimationEvent event = compiled.event();
			if (event.getActionMode() != TimelineAnimationActionMode.BUILD) continue;
			if (event.getTimeSeconds() > timeSeconds) continue;

			BuildProgressDigest digest = forBuildEvent(compiled, timeSeconds, beats, bpm);
			if (digest == null) continue;
			out.put(progressKey(compiled), digest);
		}
		return Map.copyOf(out);
	}

	static BuildProgressDigest forBuildEvent(
		CompiledStageEvent compiled,
		double timeSeconds,
		double[] beats,
		double bpm
	) {
		TimelineAnimationEvent event = compiled.event();
		CompiledStageTarget target = compiled.target();
		if (target == null || target.blocks().isEmpty()) {
			return new BuildProgressDigest(
				event.getTargetObjectId(),
				event.getEventId(),
				0,
				0,
				"empty"
			);
		}
		List<BlockPos> ordered = orderedBlocksForBuild(compiled);
		int total = ordered.size();

		double start = event.getTimeSeconds();
		double end = start + Math.max(0.05, event.getDurationSeconds());
		List<Double> timestamps = BuildSequencer.computeBlockTimestamps(total, start, end, beats, bpm);
		int completed;
		if (timestamps != null && !timestamps.isEmpty()) {
			completed = BuildSequencer.countRevealedBlocks(timestamps, timeSeconds, total);
			if (completed < 0) {
				completed = BlockBuildOrder.computeTargetBlockCount(total, start, end, timeSeconds);
			}
		} else {
			completed = BlockBuildOrder.computeTargetBlockCount(total, start, end, timeSeconds);
		}
		completed = Math.max(0, Math.min(total, completed));
		BuildOpKind op = BuildOpKind.resolve(compiled);
		String hash = hashBlocks(visibleBlocks(ordered, completed, op.usesDissolveVisibility()));
		return new BuildProgressDigest(event.getTargetObjectId(), event.getEventId(), completed, total, hash);
	}

	/** Shared BUILD op resolve — prefer {@link BuildOpKind#resolve(CompiledStageEvent)}. */
	public static BuildOpKind resolveOpKind(CompiledStageEvent compiled) {
		return BuildOpKind.resolve(compiled);
	}

	/**
	 * True when the compiled BUILD clears blocks (DISSOLVE only).
	 * Layer reveal is not dissolve visibility (BB-253/254).
	 */
	public static boolean isDissolve(CompiledStageEvent compiled) {
		return BuildOpKind.resolve(compiled) == BuildOpKind.DISSOLVE;
	}

	/**
	 * Blocks that should still exist at the given progress.
	 * PLACE_BUILD / LAYER_REVEAL: first {@code completed} of ordered;
	 * DISSOLVE: remaining suffix after {@code completed}.
	 */
	public static List<BlockPos> visibleBlocks(List<BlockPos> ordered, int completed, boolean dissolve) {
		if (ordered == null || ordered.isEmpty()) {
			return List.of();
		}
		int total = ordered.size();
		int done = Math.max(0, Math.min(completed, total));
		if (!dissolve) {
			return List.copyOf(ordered.subList(0, done));
		}
		return List.copyOf(ordered.subList(done, total));
	}

	public static List<BlockPos> orderedBlocksForBuild(CompiledStageEvent compiled) {
		if (!compiled.orderedBlocks().isEmpty()) {
			return compiled.orderedBlocks();
		}
		TimelineAnimationEvent event = compiled.event();
		CompiledStageTarget target = compiled.target();
		if (target == null) return List.of();
		String buildModeRaw = "wall";
		BuildOpKind op = BuildOpKind.resolve(compiled);
		if (event.getPayload() instanceof com.beatblock.timeline.payload.StageEventPayload.Build build) {
			buildModeRaw = build.buildMode();
		}
		List<BlockPos> ordered = BlockBuildOrder.sortBlocks(
			target.blocks(),
			BuildSequenceMode.fromValue(buildModeRaw),
			target.center(),
			event,
			target.id()
		);
		if (op == BuildOpKind.DISSOLVE) {
			ordered = new java.util.ArrayList<>(ordered);
			java.util.Collections.reverse(ordered);
		}
		return ordered;
	}

	/** BUILD-prefix hash helper (non-dissolve). Prefer {@link #hashBlocks(List)} for visible sets. */
	public static String hashVisiblePrefix(List<BlockPos> ordered, int completed) {
		return hashBlocks(visibleBlocks(ordered, completed, false));
	}

	public static String hashBlocks(List<BlockPos> blocks) {
		CRC32 crc = new CRC32();
		if (blocks != null) {
			for (BlockPos pos : blocks) {
				if (pos == null) continue;
				crc.update(Integer.toString(pos.getX()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
				crc.update((byte) ',');
				crc.update(Integer.toString(pos.getY()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
				crc.update((byte) ',');
				crc.update(Integer.toString(pos.getZ()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
				crc.update((byte) ';');
			}
		}
		return String.format(Locale.ROOT, "%08x", crc.getValue());
	}

	/**
	 * Snapshot an Applied digest from a live sequencer instance (BB-250).
	 */
	public static BuildProgressDigest fromPlacedProgress(
		String targetId,
		String eventId,
		List<BlockPos> orderedBlocks,
		int placedCount,
		BuildOpKind opKind
	) {
		List<BlockPos> ordered = orderedBlocks != null ? orderedBlocks : List.of();
		int total = ordered.size();
		int done = Math.max(0, Math.min(placedCount, total));
		boolean dissolveVis = opKind != null && opKind.usesDissolveVisibility();
		return new BuildProgressDigest(
			targetId != null ? targetId : "",
			eventId != null ? eventId : "",
			done,
			total,
			hashBlocks(visibleBlocks(ordered, done, dissolveVis))
		);
	}
}
