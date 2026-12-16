package com.beatblock.automap.choreography;

import com.beatblock.BeatBlock;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.runtime.BeatBlockContext;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 从 {@link BlockAnimationEngine} 解析空间 motif 参与者中心。
 * <p>
 * AE.3.1 BB-404: production {@link #resolve} never fabricates missing centers;
 * {@link #resolveAllowingSynthetic} remains for explicit unit tests / demos.
 */
public final class SpatialMotifLayoutResolver {

	private SpatialMotifLayoutResolver() {}

	/** Production: missing stage objects are omitted (no synthetic coords). */
	public static SpatialMotifLayout resolve(
		List<String> participantIds,
		MotifAxis axis,
		@Nullable BlockAnimationEngine engine
	) {
		return resolveInternal(participantIds, axis, engine, false);
	}

	/** Test/demo only: fill missing IDs with synthetic layout along {@code axis}. */
	public static SpatialMotifLayout resolveAllowingSynthetic(
		List<String> participantIds,
		MotifAxis axis,
		@Nullable BlockAnimationEngine engine
	) {
		return resolveInternal(participantIds, axis, engine, true);
	}

	public static ResolveResult resolveDetailed(
		List<String> participantIds,
		MotifAxis axis,
		@Nullable BlockAnimationEngine engine
	) {
		if (participantIds == null || participantIds.isEmpty()) {
			return new ResolveResult(new SpatialMotifLayout(Map.of()), List.of());
		}
		StageObjectSystem system = stageSystem(engine);
		Map<String, Vec3d> centers = new LinkedHashMap<>();
		List<String> missing = new ArrayList<>();
		Set<String> seen = new LinkedHashSet<>();
		for (String participantId : participantIds) {
			if (participantId == null || participantId.isBlank()) continue;
			if (!seen.add(participantId)) continue; // dedupe
			RuntimeStageObject object = system != null ? system.get(participantId) : null;
			if (object != null) {
				centers.put(participantId, object.getCenter());
			} else {
				missing.add(participantId);
			}
		}
		return new ResolveResult(new SpatialMotifLayout(centers), List.copyOf(missing));
	}

	private static SpatialMotifLayout resolveInternal(
		List<String> participantIds,
		MotifAxis axis,
		@Nullable BlockAnimationEngine engine,
		boolean allowSynthetic
	) {
		ResolveResult detailed = resolveDetailed(participantIds, axis, engine);
		if (!allowSynthetic || detailed.missingIds().isEmpty()) {
			return detailed.layout();
		}
		Map<String, Vec3d> centers = new LinkedHashMap<>(detailed.layout().centers());
		centers.putAll(SpatialMotifLayout.synthetic(detailed.missingIds(), axis).centers());
		return new SpatialMotifLayout(centers);
	}

	public static SpatialMotifLayout resolveFromStageRoles(
		List<ChoreographyPlan.StageRoleAssignment> roles,
		MotifAxis axis,
		@Nullable BlockAnimationEngine engine
	) {
		return resolve(uniqueParticipantIds(roles), axis, engine);
	}

	public static SpatialMotifLayout resolveFromContext(
		List<String> participantIds,
		MotifAxis axis
	) {
		return resolve(participantIds, axis, currentAnimationEngine());
	}

	public static @Nullable BlockAnimationEngine currentAnimationEngine() {
		BeatBlockContext context = tryContext();
		return context != null ? context.blockAnimationEngine() : null;
	}

	private static List<String> uniqueParticipantIds(List<ChoreographyPlan.StageRoleAssignment> roles) {
		if (roles == null || roles.isEmpty()) return List.of();
		Set<String> ids = new LinkedHashSet<>();
		for (ChoreographyPlan.StageRoleAssignment role : roles) {
			if (role == null || role.targetObjectId() == null || role.targetObjectId().isBlank()) continue;
			ids.add(role.targetObjectId());
		}
		return new ArrayList<>(ids);
	}

	private static @Nullable StageObjectSystem stageSystem(@Nullable BlockAnimationEngine engine) {
		if (engine != null) {
			return engine.getStageObjectSystem();
		}
		BlockAnimationEngine contextEngine = currentAnimationEngine();
		return contextEngine != null ? contextEngine.getStageObjectSystem() : null;
	}

	private static @Nullable BeatBlockContext tryContext() {
		return BeatBlock.getContextOrNull();
	}

	public record ResolveResult(SpatialMotifLayout layout, List<String> missingIds) {
		public ResolveResult {
			layout = layout != null ? layout : new SpatialMotifLayout(Map.of());
			missingIds = missingIds != null ? List.copyOf(missingIds) : List.of();
		}

		public boolean hasMissing() {
			return !missingIds.isEmpty();
		}
	}
}
