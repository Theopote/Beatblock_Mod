package com.beatblock.automap.spatial;

import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.payload.StageEventPayload;
import com.beatblock.timeline.playback.CompiledSpatialSchedule;
import com.beatblock.timeline.playback.CompiledStageTarget;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * AE.3.3/3.4: compute intra-object propagation from a frozen target and bake Effective Start/End
 * into a compiled timeline event. Document params stay user-authored; derived keys + schedule
 * live on the compiled copy only (BB-413 / BB-414 / BB-420).
 */
public final class IntraObjectSpatialBake {

	public static final String KEY_MUSIC_IMPACT_TIME = "musicImpactTimeSeconds";
	public static final String KEY_EFFECTIVE_START = "effectiveStartSeconds";

	private IntraObjectSpatialBake() {}

	/** Compile-time bake result: event timing + optional authoritative schedule. */
	public record BakeResult(
		@Nullable TimelineAnimationEvent event,
		@Nullable CompiledSpatialSchedule schedule
	) {
		public static BakeResult of(@Nullable TimelineAnimationEvent event) {
			return new BakeResult(event, null);
		}
	}

	/**
	 * Bake group effective interval for ANIMATE events with multi-block spatial dispatch.
	 * Returns {@code event} unchanged when there is no group propagation to bake.
	 */
	public static TimelineAnimationEvent bakeCompiled(
		@Nullable TimelineAnimationEvent event,
		@Nullable CompiledStageTarget target
	) {
		return bake(event, target).event();
	}

	/** BB-420: bake event timing and a schedule the runtime can consume without recomputing. */
	public static BakeResult bake(
		@Nullable TimelineAnimationEvent event,
		@Nullable CompiledStageTarget target
	) {
		if (event == null || target == null || target.blocks() == null || target.blocks().size() <= 1) {
			return BakeResult.of(EffectiveTiming.bakeEventDuration(event));
		}
		SpatialParams spatial = resolveSpatialParams(event);
		SpatialDispatchMode mode = resolveSpatialMode(event, target, spatial);
		if (mode == SpatialDispatchMode.ALL) {
			return BakeResult.of(EffectiveTiming.bakeEventDuration(event));
		}

		double motionHint = EffectiveTiming.motionDurationOf(
			event.getParameters(), event.getDurationSeconds());
		if (event.getParameters().get(EffectiveTiming.KEY_MOTION_DURATION) instanceof Number n) {
			motionHint = Math.max(0.0, n.doubleValue());
		} else if (event.getParameters().containsKey(EffectiveTiming.KEY_EFFECTIVE_DURATION)
			&& event.getParameters().containsKey(EffectiveTiming.KEY_PROPAGATION_MAX_DELTA)) {
			double maxDelta = EffectiveTiming.maxDeltaOf(event.getParameters());
			motionHint = Math.max(0.0, event.getDurationSeconds() - maxDelta);
		}

		double stepOrSpan = resolveStepOrSpan(event, target, mode, spatial, motionHint);
		if (stepOrSpan <= 0.0) {
			return BakeResult.of(EffectiveTiming.bakeEventDuration(event));
		}

			boolean treatAsTotalSpan = spatial.hasExplicitSpan();
			ImpactAlign align = spatial.impactAlign();
			boolean reverse = spatial.reverse() || resolveReverse(event);
			MotifAxisKind axis = resolveAxis(event);
			// Seed RANDOM from authored time (before Effective Start shift).
			List<BlockPos> blocks = sortBlocks(target, mode, event);
			PropagationRequest request = SpatialMotifMapping.fromDispatchMode(
				mode, axis, stepOrSpan, reverse, treatAsTotalSpan, align);

		List<SpatialParticipant> participants = new ArrayList<>(blocks.size());
		for (BlockPos block : blocks) {
			String id = block.getX() + "," + block.getY() + "," + block.getZ();
			participants.add(SpatialParticipant.of(id, new Vec3d(
				block.getX() + 0.5, block.getY(), block.getZ() + 0.5)));
		}
			SpatialOffsetTable table = SpatialPropagator.compute(participants, request);
			double motion = Math.max(EffectiveTiming.MIN_LOCAL_MOTION_SECONDS, motionHint);
			double anticipation = ImpactAnchorTiming.normalizedOffsetSeconds(
				event.getParameters(), motion);
			double musicImpactTime = event.getTimeSeconds() + anticipation;

			double originalMaxDelta = table.maxDeltaSeconds();
			// BB-425: FIRST/MID/LAST share one max-span contract vs authored start A.
			double availableStart = musicImpactTime - anticipation;
			double maxDelta = Math.min(originalMaxDelta, allowedMaxDelta(align, availableStart, originalMaxDelta));
			if (Math.abs(maxDelta - originalMaxDelta) > 1e-12) {
				table = scaleTable(table, originalMaxDelta, maxDelta);
			}
			double alignDelta = table.alignDelta();
			double rawFirstStart = musicImpactTime - anticipation - alignDelta;
			double effectiveStart = Math.max(0.0, rawFirstStart);
			if (anticipation > musicImpactTime && musicImpactTime >= 0.0) {
				anticipation = musicImpactTime;
				effectiveStart = 0.0;
			}
				// BB-432: event interval = local motion + span (not retention 0.05 floor).
				double effectiveDuration = EffectiveTiming.eventIntervalDuration(motion, maxDelta);
				double effectiveEnd = effectiveStart + effectiveDuration;

		Map<String, Object> mutable = new HashMap<>(event.getParameters());
		mutable.remove(EffectiveTiming.KEY_EFFECTIVE_DURATION);
		mutable.remove(EffectiveTiming.KEY_PROPAGATION_MAX_DELTA);
		mutable.remove(EffectiveTiming.KEY_MOTION_DURATION);
		mutable.remove(KEY_EFFECTIVE_START);
		mutable.remove(KEY_MUSIC_IMPACT_TIME);
		EffectiveTiming.writeInto(mutable, motion, maxDelta, align);
		mutable.put(KEY_EFFECTIVE_START, effectiveStart);
		mutable.put(KEY_MUSIC_IMPACT_TIME, musicImpactTime);
		if (anticipation > 0.0) {
			mutable.put(ImpactAnchorTiming.KEY_OFFSET, anticipation);
		}

			TimelineAnimationEvent baked = new TimelineAnimationEvent(
				event.getEventId(),
				effectiveStart,
				Math.max(EffectiveTiming.MIN_LOCAL_MOTION_SECONDS, effectiveEnd - effectiveStart),
				event.getAnimationTypeId(),
				event.getTargetObjectId(),
				event.getEnergy(),
				mutable
			);
			CompiledSpatialSchedule schedule = new CompiledSpatialSchedule(
				table, musicImpactTime, motion, anticipation);
			return new BakeResult(baked, schedule);
		}

		/**
		 * BB-425: maximum propagation span that keeps the first participant at or after t=0
		 * while preserving FIRST / MID / LAST alignment around authored start {@code A}.
		 * <ul>
		 *   <li>FIRST — unconstrained by project start</li>
		 *   <li>MID — {@code 2 × A}</li>
		 *   <li>LAST — {@code A}</li>
		 * </ul>
		 */
		public static double allowedMaxDelta(ImpactAlign align, double availableStartSeconds, double requestedMaxDelta) {
			double requested = Math.max(0.0, requestedMaxDelta);
			double a = Math.max(0.0, availableStartSeconds);
			ImpactAlign resolved = align != null ? align : ImpactAlign.FIRST;
			return switch (resolved) {
				case FIRST -> requested;
				case MID -> Math.min(requested, 2.0 * a);
				case LAST -> Math.min(requested, a);
			};
		}

		/**
		 * Uniformly scale deltas so maxDelta matches the clamped span (FIRST/MID/LAST align stays coherent).
		 */
		static SpatialOffsetTable scaleTable(
		SpatialOffsetTable table,
		double originalMaxDelta,
		double newMaxDelta
	) {
		if (table == null || table.offsets().isEmpty()) {
			return table;
		}
		double safeNew = Math.max(0.0, newMaxDelta);
		if (originalMaxDelta <= 1e-12) {
			return new SpatialOffsetTable(
				table.offsets(), 0.0, table.center(), table.request());
		}
		if (Math.abs(safeNew - originalMaxDelta) < 1e-12) {
			return table;
		}
		double scale = safeNew / originalMaxDelta;
		List<SpatialOffset> scaled = new ArrayList<>(table.offsets().size());
		for (SpatialOffset o : table.offsets()) {
			scaled.add(new SpatialOffset(
				o.participantId(),
				o.deltaSeconds() * scale,
				o.syncKey(),
				o.orderIndex()
			));
		}
		return new SpatialOffsetTable(scaled, safeNew, table.center(), table.request());
	}

	private static SpatialParams resolveSpatialParams(TimelineAnimationEvent event) {
		if (event.getPayload() instanceof StageEventPayload.Animate animate) {
			return animate.spatial();
		}
		return SpatialParams.fromMap(event.getParameters());
	}

	private static SpatialDispatchMode resolveSpatialMode(
		TimelineAnimationEvent event,
		CompiledStageTarget target,
		SpatialParams spatial
	) {
		if (!spatial.inheritGroupSpatial()) {
			return spatial.mode();
		}
		if (target.sorting() != null) {
			return target.sorting().toSpatialDispatchMode();
		}
		return SpatialDispatchMode.ALL;
	}

	private static double resolveStepOrSpan(
		TimelineAnimationEvent event,
		CompiledStageTarget target,
		SpatialDispatchMode mode,
		SpatialParams spatial,
		double motionDurationSeconds
	) {
		int blockCount = target.blocks().size();
		if (mode == SpatialDispatchMode.ALL || blockCount <= 1) return 0.0;
		if (spatial.hasExplicitSpan()) {
			return spatial.propagationSpanSeconds();
		}
		if (spatial.hasExplicitDelay()) {
			return spatial.sequentialDelaySeconds();
		}
		if (!spatial.inheritGroupSpatial()) {
			double duration = Math.max(0.05, motionDurationSeconds);
			double byDuration = duration / Math.max(2.0, Math.min(28.0, blockCount * 0.6));
			return Math.max(0.01, Math.min(0.06, byDuration));
		}
		if (target.staggerDelaySeconds() > 0.0) {
			return target.staggerDelaySeconds();
		}
		double duration = Math.max(0.05, motionDurationSeconds);
		double byDuration = duration / Math.max(2.0, Math.min(28.0, blockCount * 0.6));
		return Math.max(0.01, Math.min(0.06, byDuration));
	}

		private static boolean resolveReverse(TimelineAnimationEvent event) {
			Object raw = event.getParameters().get("spatialReverse");
			if (raw instanceof Boolean b) return b;
			if (raw != null) return Boolean.parseBoolean(String.valueOf(raw));
			return false;
		}

		/** Optional authored axis (`spatialAxis` / MotifAxis name); default X. */
		public static MotifAxisKind resolveAxis(@Nullable TimelineAnimationEvent event) {
			if (event == null) return MotifAxisKind.X;
			Object raw = event.getParameters().get("spatialAxis");
			if (raw == null) return MotifAxisKind.X;
			return MotifAxisKind.fromMotifAxis(
				com.beatblock.automap.choreography.MotifAxis.fromValue(raw));
		}

	/** Deterministic sort matching BlockAnimationEngine / StepBurst (no instance cache). */
	public static List<BlockPos> sortBlocks(
		CompiledStageTarget target,
		SpatialDispatchMode mode,
		TimelineAnimationEvent event
	) {
		List<BlockPos> blocks = new ArrayList<>(target.blocks());
		if (blocks.size() <= 1 || mode == SpatialDispatchMode.ALL) return blocks;
		Vec3d center = target.center();
		long seed = spatialSeed(event, target);
		return switch (mode) {
			case SEQUENTIAL, MIRROR, ALTERNATE -> {
				blocks.sort(Comparator
					.comparingInt(BlockPos::getX)
					.thenComparingInt(BlockPos::getZ)
					.thenComparingInt(BlockPos::getY));
				yield blocks;
			}
			case RADIAL -> {
				blocks.sort(Comparator
					.comparingDouble((BlockPos p) -> distSq(p, center))
					.thenComparingInt(BlockPos::getY));
				yield blocks;
			}
			case SPIRAL -> {
				blocks.sort(Comparator
					.comparingDouble((BlockPos p) -> angle(p, center))
					.thenComparingDouble(p -> distSq(p, center)));
				yield blocks;
			}
			case RANDOM -> {
				blocks.sort(Comparator.comparingLong(p -> mix(seed, p)));
				yield blocks;
			}
			default -> blocks;
		};
	}

	private static long spatialSeed(TimelineAnimationEvent event, CompiledStageTarget target) {
		long t = Double.doubleToLongBits(event.getTimeSeconds());
		long id = Objects.hashCode(event.getEventId());
		long targetId = Objects.hashCode(target.id());
		return t ^ (id * 31L) ^ (targetId * 131L);
	}

	private static double distSq(BlockPos pos, Vec3d center) {
		double dx = (pos.getX() + 0.5) - center.x;
		double dy = pos.getY() - center.y;
		double dz = (pos.getZ() + 0.5) - center.z;
		return dx * dx + dy * dy + dz * dz;
	}

	private static double angle(BlockPos pos, Vec3d center) {
		double dx = (pos.getX() + 0.5) - center.x;
		double dz = (pos.getZ() + 0.5) - center.z;
		double a = Math.atan2(dz, dx);
		if (a < 0) a += Math.PI * 2.0;
		return a;
	}

	private static long mix(long seed, BlockPos p) {
		long h = seed;
		h ^= ((long) p.getX()) * 0x9E3779B185EBCA87L;
		h ^= ((long) p.getY()) * 0xC2B2AE3D27D4EB4FL;
		h ^= ((long) p.getZ()) * 0x165667B19E3779F9L;
		h ^= (h >>> 33);
		h *= 0xff51afd7ed558ccdL;
		h ^= (h >>> 33);
		h *= 0xc4ceb9fe1a85ec53L;
		h ^= (h >>> 33);
		return h;
	}
}
