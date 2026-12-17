package com.beatblock.automap.choreography;

import com.beatblock.automap.spatial.EffectiveTiming;
import com.beatblock.automap.spatial.ImpactAlign;
import com.beatblock.automap.spatial.PropagationRequest;
import com.beatblock.automap.spatial.SpatialIntensity;
import com.beatblock.automap.spatial.SpatialMotifMapping;
import com.beatblock.automap.spatial.SpatialOffset;
import com.beatblock.automap.spatial.SpatialOffsetTable;
import com.beatblock.automap.spatial.SpatialParticipant;
import com.beatblock.automap.spatial.SpatialPropagator;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 将 {@link SpatialMotifPhrase} 展开为带时间偏移的多目标动画事件草稿。
 * AE.3.1: delays come from {@link SpatialPropagator} (ByOrder / ByDistance + equal-key sync).
 */
public final class SpatialMotifCompiler {

	private SpatialMotifCompiler() {}

	public record ExpandedEvent(
		String targetObjectId,
		double timeSeconds,
		String primitiveId,
		float energy,
		double durationSeconds,
		Map<String, Object> params
	) {
		public ExpandedEvent {
			if (targetObjectId == null) targetObjectId = "";
			if (primitiveId == null) primitiveId = "";
			params = params != null ? Map.copyOf(params) : Map.of();
		}
	}

	public static List<ExpandedEvent> expand(
		SpatialMotifPhrase phrase,
		SpatialMotifLayout layout
	) {
		return expand(phrase, layout, false);
	}

	/**
	 * @param reverse when true, reverse propagation direction (RTL / reverse toggle).
	 */
	public static List<ExpandedEvent> expand(
		SpatialMotifPhrase phrase,
		SpatialMotifLayout layout,
		boolean reverse
	) {
		if (phrase == null || phrase.participantIds().size() < 2) return List.of();
		SpatialMotifLayout resolvedLayout = layout != null ? layout : SpatialMotifLayout.synthetic(
			phrase.participantIds(),
			phrase.axis()
		);

		List<SpatialParticipant> participants = new ArrayList<>();
		for (String id : phrase.participantIds()) {
			if (id == null || id.isBlank()) continue;
			Vec3d center = resolvedLayout.centerOf(id);
			if (center == null) continue; // production: skip missing; no silent ZERO
			participants.add(SpatialParticipant.of(id, center));
		}
		if (participants.size() < 2) return List.of();

		participants = orderForMotif(phrase, participants);

		PropagationRequest request = SpatialMotifMapping.fromMotif(
			phrase.motifId(), phrase.axis(), phrase.propagationDelaySeconds(), reverse);
		SpatialOffsetTable table = SpatialPropagator.compute(participants, request);

			// BB-415: local-only timing — do not leak group span into SpatialParams / re-bake.
			List<ExpandedEvent> out = new ArrayList<>(table.offsets().size());
			int index = 0;
			int n = table.offsets().size();
			SpatialIntensity intensity = SpatialIntensity.UNIFORM;
			for (SpatialOffset offset : table.offsets()) {
				double delay = offset.deltaSeconds();
				String primitive = resolvePrimitive(phrase, index);
				float energy = intensity.scale(
					resolveEnergy(phrase, index, n), index, n, delay, table.maxDeltaSeconds());
				Map<String, Object> params = baseParams(phrase, energy);
				params.put("spatialMotifId", phrase.motifId().name());
				params.put("spatialMotifIndex", index);
				params.put("propagationDeltaSeconds", delay);
				EffectiveTiming.writeInto(
					params, phrase.durationSeconds(), 0.0, ImpactAlign.FIRST);
				params.put("motifPropagationMaxDeltaSeconds", table.maxDeltaSeconds());
				out.add(new ExpandedEvent(
					offset.participantId(),
					phrase.timeSeconds() + delay,
					primitive,
					energy,
					phrase.durationSeconds(),
					params
				));
				index++;
			}
			return List.copyOf(out);
		}

	private static Map<String, Object> baseParams(SpatialMotifPhrase phrase, float energy) {
		Map<String, Object> params = new HashMap<>();
		params.put("energy", energy);
		if (phrase.useEnergyForHeight()) {
			params.put("height", energy * phrase.heightMultiplier());
		}
		return params;
	}

	private static String resolvePrimitive(SpatialMotifPhrase phrase, int index) {
		if (phrase.phaseMode() == MotifPhaseMode.COUNTERPOINT && (index & 1) == 1) {
			return counterPrimitive(phrase.primitiveId());
		}
		return phrase.primitiveId();
	}

	private static float resolveEnergy(SpatialMotifPhrase phrase, int index, int participantCount) {
		float base = phrase.energy();
		if (phrase.phaseMode() == MotifPhaseMode.ALTERNATE && (index & 1) == 1) {
			return Math.max(0f, Math.min(1f, base * 0.75f));
		}
		double falloff = participantCount <= 1 ? 0.0 : (double) index / (participantCount - 1);
		return switch (phrase.motifId()) {
			case RIPPLE -> Math.max(0f, Math.min(1f, base * (float) (1.0 - 0.2 * falloff)));
			case CHASE -> Math.max(0f, Math.min(1f, base * (float) (1.0 - 0.12 * falloff)));
			case EXPLODE -> index == participantCount - 1
				? Math.max(0f, Math.min(1f, base * 1.15f))
				: base;
			default -> base;
		};
	}

	private static String counterPrimitive(String primitiveId) {
		String normalized = primitiveId != null ? primitiveId.toLowerCase(Locale.ROOT) : "pulse";
		return switch (normalized) {
			case "rise" -> "pulse";
			case "jump", "bounce" -> "pulse";
			case "pulse" -> "rise";
			default -> primitiveId != null && !primitiveId.isBlank() ? primitiveId : "pulse";
		};
	}

	/** Pre-sort for motifs that preserve custom order (CHASE / SPIRAL / ECHO). */
	private static List<SpatialParticipant> orderForMotif(
		SpatialMotifPhrase phrase,
		List<SpatialParticipant> participants
	) {
		SpatialMotifId motif = phrase.motifId();
		if (motif != SpatialMotifId.CHASE && motif != SpatialMotifId.SPIRAL && motif != SpatialMotifId.ECHO) {
			return participants;
		}
		List<SpatialParticipant> ordered = new ArrayList<>(participants);
		if (motif == SpatialMotifId.ECHO) {
			ordered.sort(Comparator.comparingInt(p -> phrase.participantIds().indexOf(p.id())));
			return ordered;
		}
		if (motif == SpatialMotifId.CHASE) {
			String leaderId = phrase.participantIds().isEmpty() ? "" : phrase.participantIds().getFirst();
			MotifAxis axis = phrase.axis() != null ? phrase.axis() : MotifAxis.X;
			ordered.sort((left, right) -> {
				if (leaderId.equals(left.id())) return -1;
				if (leaderId.equals(right.id())) return 1;
				return Double.compare(axisProjection(left.center(), axis), axisProjection(right.center(), axis));
			});
			return ordered;
		}
		// SPIRAL
		Vec3d centroid = centroidOf(ordered);
		double anchor = spiralAnchorAngle(centroid, ordered);
		ordered.sort(Comparator
			.comparingDouble((SpatialParticipant p) -> spiralAngleOffset(centroid, p.center(), anchor))
			.thenComparingDouble(p -> horizontalDistance(p.center(), centroid)));
		return ordered;
	}

	private static double axisProjection(Vec3d center, MotifAxis axis) {
		return switch (axis != null ? axis : MotifAxis.X) {
			case X -> center.x;
			case Y -> center.y;
			case Z -> center.z;
			case RADIAL -> horizontalDistance(center, Vec3d.ZERO);
		};
	}

	private static Vec3d centroidOf(List<SpatialParticipant> participants) {
		double x = 0, y = 0, z = 0;
		for (SpatialParticipant p : participants) {
			x += p.center().x;
			y += p.center().y;
			z += p.center().z;
		}
		double n = participants.size();
		return new Vec3d(x / n, y / n, z / n);
	}

	private static double spiralAnchorAngle(Vec3d centroid, List<SpatialParticipant> ranked) {
		SpatialParticipant anchor = ranked.stream()
			.max(Comparator.comparingDouble(p -> p.center().x - centroid.x))
			.orElse(ranked.getFirst());
		return rawSpiralAngle(centroid, anchor.center());
	}

	private static double spiralAngleOffset(Vec3d centroid, Vec3d point, double anchorAngle) {
		double angle = rawSpiralAngle(centroid, point);
		double delta = angle - anchorAngle;
		if (delta < 0.0) delta += Math.PI * 2.0;
		return delta;
	}

	private static double rawSpiralAngle(Vec3d centroid, Vec3d point) {
		double dx = point.x - centroid.x;
		double dz = point.z - centroid.z;
		double angle = Math.atan2(-dz, dx);
		if (angle < 0.0) angle += Math.PI * 2.0;
		return angle;
	}

	private static double horizontalDistance(Vec3d a, Vec3d b) {
		double dx = a.x - b.x;
		double dz = a.z - b.z;
		return Math.sqrt(dx * dx + dz * dz);
	}
}
