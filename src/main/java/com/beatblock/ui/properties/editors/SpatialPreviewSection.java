package com.beatblock.ui.properties.editors;

import com.beatblock.BeatBlock;
import com.beatblock.automap.spatial.ImpactAlign;
import com.beatblock.automap.spatial.IntraObjectSpatialBake;
import com.beatblock.automap.spatial.SpatialOffset;
import com.beatblock.automap.spatial.SpatialOffsetTable;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledSpatialSchedule;
import com.beatblock.timeline.playback.CompiledStageTarget;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import imgui.ImVec2;
import imgui.type.ImFloat;
import imgui.type.ImInt;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AE.3.4 / AE.3.4.2 BB-433/434/435: light 2D spatial preview from the same bake schedule as compile.
 * Schedule cache is independent of XZ/XY/YZ projection (plane switches do not rebake).
 */
public final class SpatialPreviewSection implements EventPropertySection {

	private static final float PREVIEW_SIZE = 160f;
	private static final int SAMPLE_CAP = 256;
	private static final String[] PLANE_LABELS = { "XZ", "XY", "YZ" };

	private final ImFloat scrub = new ImFloat(0f);
	private final ImInt planeIndex = new ImInt(0);

	/** Level-1: spatial schedule fingerprint (no plane). */
	private String cachedScheduleFingerprint = "";
	private @Nullable SpatialOffsetTable cachedTable;
	private List<BlockPos> cachedDrawBlocks = List.of();
	private List<BlockPos> cachedBoundsBlocks = List.of();
	private Map<String, SpatialOffset> cachedOffsetById = Map.of();
	private double cachedMotion = 0.5;
	private double cachedMaxDelta = 0.0;
	private int cachedTotalBlockCount;
	private int cachedDrawBlockCount;

	/** Level-2: projection plane bounds. */
	private int cachedProjectionPlane = -1;
	private float cachedMinU;
	private float cachedMaxU;
	private float cachedMinV;
	private float cachedMaxV;

	@Override
	public Tab tab() {
		return Tab.SPATIAL;
	}

	@Override
	public int order() {
		return 40;
	}

	@Override
	public boolean supports(EventEditContext context) {
		return true;
	}

	@Override
	public void render(EventEditContext context) {
		ImGui.separator();
		ImGui.text(BBTexts.get("beatblock.event.spatial.preview"));
		TimelineEvent raw = context.ref() != null ? context.ref().event() : null;
		if (raw == null || raw.getType() != EventType.ANIMATION) {
			ImGui.textDisabled(BBTexts.get("beatblock.event.spatial.preview.missing"));
			return;
		}
		AnimationEventParams animParams = AnimationEventParams.fromParameterMap(raw.getParameters());
		RuntimeStageObject source = null;
		long systemRevision = 0L;
		var bb = BeatBlock.getContext();
		if (bb != null && bb.blockAnimationEngine() != null) {
			StageObjectSystem system = bb.blockAnimationEngine().getStageObjectSystem();
			source = system.get(animParams.targetObject());
			systemRevision = system.getContentRevision();
		}
		if (source == null || source.getBlocks() == null || source.getBlocks().isEmpty()) {
			ImGui.textDisabled(BBTexts.get("beatblock.event.spatial.preview.missing"));
			return;
		}

		CompiledStageTarget target = new CompiledStageTarget(
			source.getId(),
			source.getName(),
			source.getBlocks(),
			source.getCenter(),
			source.getGroupSpec().getSortingStrategy(),
			source.getGroupSpec().getStaggerDelaySeconds()
		);

		SpatialParams spatial = resolveFormSpatial(context, raw);
		double motion = parseDouble(context.editorHost().durationBuffer.get(), animParams.durationSeconds());
		String animationType = context.selectedAnimationId() != null
			? context.selectedAnimationId()
			: animParams.animationType();
		double anticipation = ImpactAnchorTiming.normalizedOffsetSeconds(raw.getParameters(), Math.max(0.01, motion));
		String spatialAxis = resolveSpatialAxis(raw, context);
		String scheduleFingerprint = scheduleFingerprint(
			raw.getId(),
			raw.getTimeSeconds(),
			animationType,
			target.id(),
			systemRevision,
			source.getGeometryRevision(),
			spatial,
			spatialAxis,
			motion,
			anticipation
		);

		// BB-434: scrub / plane must not rebake; only scheduleFingerprint invalidates bake.
		if (!scheduleFingerprint.equals(cachedScheduleFingerprint)) {
			TimelineAnimationEvent previewEvent = buildPreviewEvent(
				raw, animParams, spatial, motion, animationType, spatialAxis);
			IntraObjectSpatialBake.BakeResult baked = IntraObjectSpatialBake.bake(previewEvent, target);
			CompiledSpatialSchedule schedule = baked.schedule();
			SpatialOffsetTable table = schedule != null ? schedule.table() : null;
			if (schedule != null && schedule.hasPropagation() && table != null) {
				cachedTable = table;
				cachedMaxDelta = table.maxDeltaSeconds();
				cachedMotion = schedule.motionDurationSeconds();
			} else {
				cachedTable = null;
				cachedMaxDelta = 0.0;
				cachedMotion = motion;
			}
			List<BlockPos> allBlocks = source.getBlocks();
			cachedTotalBlockCount = allBlocks.size();
			// BB-435: bounds from full object; draw list may be sampled.
			cachedBoundsBlocks = List.copyOf(allBlocks);
			cachedDrawBlocks = sampleBlocks(allBlocks);
			cachedDrawBlockCount = cachedDrawBlocks.size();
			cachedOffsetById = indexOffsets(cachedTable);
			cachedScheduleFingerprint = scheduleFingerprint;
			cachedProjectionPlane = -1; // force same-frame projection refresh
		}

		SpatialOffsetTable previewTable = cachedTable;
		if (previewTable == null
			|| previewTable.offsets().size() <= 1
			|| target.blocks().size() <= 1) {
			ImGui.textDisabled("Tutti / single-block — no stagger table");
			return;
		}

		ImGui.combo("##spatialPreviewPlane", planeIndex, PLANE_LABELS);
		ImGui.sameLine();
		ImGui.textDisabled(planeIndex.get() == 0 ? "顶视图" : "立面");

		int plane = planeIndex.get();
		if (plane != cachedProjectionPlane) {
			// BB-434: same-frame bounds update — no schedule rebake.
			cacheProjectionBounds(cachedBoundsBlocks, plane);
			cachedProjectionPlane = plane;
		}

		ImGui.sliderFloat(
			BBTexts.get("beatblock.event.spatial.preview.scrub") + "##spatialPreviewScrub",
			scrub.getData(), 0f, 1f
		);
		double span = cachedMotion + Math.max(0.0, cachedMaxDelta);
		double t = scrub.get() * Math.max(1e-6, span);
		drawPlane(cachedDrawBlocks, cachedOffsetById, t, cachedMotion, plane);

		// BB-435: restore sample-count hint.
		String sampleHint = cachedDrawBlockCount < cachedTotalBlockCount
			? String.format("sampled %d/%d", cachedDrawBlockCount, cachedTotalBlockCount)
			: String.format("n=%d", cachedTotalBlockCount);
		ImGui.textDisabled(String.format(
			"%s  maxΔ=%.3fs  motion=%.3fs  %d%%",
			sampleHint,
			cachedMaxDelta,
			cachedMotion,
			Math.round(scrub.get() * 100f)
		));
	}

	private void cacheProjectionBounds(List<BlockPos> blocks, int plane) {
		float minU = Float.POSITIVE_INFINITY;
		float maxU = Float.NEGATIVE_INFINITY;
		float minV = Float.POSITIVE_INFINITY;
		float maxV = Float.NEGATIVE_INFINITY;
		for (BlockPos b : blocks) {
			float u = planeU(b, plane);
			float v = planeV(b, plane);
			minU = Math.min(minU, u);
			maxU = Math.max(maxU, u);
			minV = Math.min(minV, v);
			maxV = Math.max(maxV, v);
		}
		cachedMinU = Float.isFinite(minU) ? minU : 0f;
		cachedMaxU = Float.isFinite(maxU) ? maxU : 0f;
		cachedMinV = Float.isFinite(minV) ? minV : 0f;
		cachedMaxV = Float.isFinite(maxV) ? maxV : 0f;
	}

	private void drawPlane(
		List<BlockPos> blocks,
		Map<String, SpatialOffset> byId,
		double t,
		double motion,
		int plane
	) {
		ImVec2 cursor = ImGui.getCursorScreenPos();
		float x0 = cursor.x;
		float y0 = cursor.y;
		ImGui.dummy(PREVIEW_SIZE, PREVIEW_SIZE);
		var dl = ImGui.getWindowDrawList();
		dl.addRectFilled(x0, y0, x0 + PREVIEW_SIZE, y0 + PREVIEW_SIZE, 0xFF1A1E24, 4f);
		dl.addRect(x0, y0, x0 + PREVIEW_SIZE, y0 + PREVIEW_SIZE, 0xFF4A5560, 4f, 0, 1f);

		float spanU = Math.max(1f, cachedMaxU - cachedMinU + 1f);
		float spanV = Math.max(1f, cachedMaxV - cachedMinV + 1f);
		float pad = 10f;
		float usable = PREVIEW_SIZE - pad * 2f;
		float scale = usable / Math.max(spanU, spanV);
		float ox = x0 + pad + (usable - spanU * scale) * 0.5f;
		float oy = y0 + pad + (usable - spanV * scale) * 0.5f;
		boolean yUp = planeUsesWorldYUp(plane);

		for (BlockPos b : blocks) {
			String id = b.getX() + "," + b.getY() + "," + b.getZ();
			SpatialOffset offset = byId.get(id);
			double delta = offset != null ? offset.deltaSeconds() : 0.0;
			boolean active = t >= delta && t <= delta + motion;
			float u = planeU(b, plane);
			float v = planeV(b, plane);
			float cx = ox + (u - cachedMinU + 0.5f) * scale;
			// BB-435: world Y up → invert screen V for elevation planes (ImGui Y grows down).
			float cy = yUp
				? oy + (cachedMaxV - v + 0.5f) * scale
				: oy + (v - cachedMinV + 0.5f) * scale;
			float r = Math.max(2.5f, scale * 0.35f);
			int color = active ? 0xFF3DDC97 : 0xFF6B7380;
			dl.addCircleFilled(cx, cy, r, color, 8);
		}
	}

	/** BB-435 projection axes: XZ top (X/Z), XY front (X/Y), YZ side (Z/Y). */
	public static float planeU(BlockPos b, int plane) {
		return switch (plane) {
			case 1 -> b.getX(); // XY
			case 2 -> b.getZ(); // YZ horizontal = Z
			default -> b.getX(); // XZ
		};
	}

	public static float planeV(BlockPos b, int plane) {
		return switch (plane) {
			case 1 -> b.getY(); // XY vertical = Y
			case 2 -> b.getY(); // YZ vertical = Y
			default -> b.getZ(); // XZ
		};
	}

	public static boolean planeUsesWorldYUp(int plane) {
		return plane == 1 || plane == 2;
	}

	private static List<BlockPos> sampleBlocks(List<BlockPos> blocks) {
		if (blocks.size() <= SAMPLE_CAP) {
			return List.copyOf(blocks);
		}
		List<BlockPos> sampled = new ArrayList<>(SAMPLE_CAP);
		double step = (double) blocks.size() / SAMPLE_CAP;
		for (int i = 0; i < SAMPLE_CAP; i++) {
			sampled.add(blocks.get(Math.min(blocks.size() - 1, (int) Math.floor(i * step))));
		}
		return List.copyOf(sampled);
	}

	private static Map<String, SpatialOffset> indexOffsets(@Nullable SpatialOffsetTable table) {
		if (table == null || table.offsets().isEmpty()) {
			return Map.of();
		}
		Map<String, SpatialOffset> byId = new HashMap<>(table.offsets().size());
		for (SpatialOffset offset : table.offsets()) {
			byId.put(offset.participantId(), offset);
		}
		return Map.copyOf(byId);
	}

	private static SpatialParams resolveFormSpatial(EventEditContext context, TimelineEvent raw) {
		if (context.inheritGroupSpatial.get()) {
			return SpatialParams.fromMap(raw.getParameters());
		}
		boolean step = context.stepDispatch.get();
		SpatialDispatchMode mode = AnimationPropertyEditor.resolveSpatialModeForUi(
			step, context.spatialModeIndex.get());
		double delay = parseDouble(context.editorHost().spatialDelayBuffer.get(), -1.0);
		double span = parseDouble(context.editorHost().propagationSpanBuffer.get(), -1.0);
		return new SpatialParams(
			false,
			mode,
			delay,
			context.spatialReverse.get(),
			span,
			ImpactAlign.fromValue(
				AnimationPropertyEditor.IMPACT_ALIGN_VALUES[
					Math.max(0, Math.min(context.impactAlignIndex.get(),
						AnimationPropertyEditor.IMPACT_ALIGN_VALUES.length - 1))])
		);
	}

	private static String resolveSpatialAxis(TimelineEvent raw, EventEditContext context) {
		Object fromParams = raw.getParameters().get("spatialAxis");
		if (fromParams != null) {
			return String.valueOf(fromParams);
		}
		return "X";
	}

	private static TimelineAnimationEvent buildPreviewEvent(
		TimelineEvent raw,
		AnimationEventParams animParams,
		SpatialParams spatial,
		double motion,
		String animationType,
		String spatialAxis
	) {
		Map<String, Object> params = new HashMap<>(raw.getParameters());
		params.put("durationSeconds", motion);
		spatial.writeInto(params);
		if (spatialAxis != null && !spatialAxis.isBlank()) {
			params.put("spatialAxis", spatialAxis);
		}
		if (!spatial.inheritGroupSpatial() && spatial.reverse()) {
			params.put("spatialReverse", true);
		} else if (!spatial.reverse()) {
			params.remove("spatialReverse");
		}
		String type = animationType != null && !animationType.isBlank()
			? animationType
			: animParams.animationType();
		return new TimelineAnimationEvent(
			raw.getId(),
			raw.getTimeSeconds(),
			motion,
			type,
			animParams.targetObject(),
			animParams.energy(),
			params
		);
	}

	/**
	 * BB-433/434: schedule cache key — StageObject id + geometry/system revision + spatial params + axis.
	 * Plane is intentionally excluded.
	 */
	public static String scheduleFingerprint(
		String eventId,
		double eventTime,
		String animationType,
		String targetId,
		long systemRevision,
		long geometryRevision,
		SpatialParams spatial,
		String spatialAxis,
		double motion,
		double anticipation
	) {
		return eventId + "|" + eventTime + "|" + animationType + "|" + targetId
			+ "|sys" + systemRevision + "|geo" + geometryRevision
			+ "|" + spatial.inheritGroupSpatial() + "|" + spatial.mode()
			+ "|" + spatial.reverse() + "|" + spatial.sequentialDelaySeconds()
			+ "|" + spatial.propagationSpanSeconds() + "|" + spatial.impactAlign()
			+ "|axis=" + (spatialAxis != null ? spatialAxis : "X")
			+ "|" + motion + "|" + anticipation;
	}

	private static double parseDouble(String raw, double fallback) {
		if (raw == null || raw.isBlank()) return fallback;
		try {
			return Double.parseDouble(raw.trim());
		} catch (NumberFormatException ex) {
			return fallback;
		}
	}
}
