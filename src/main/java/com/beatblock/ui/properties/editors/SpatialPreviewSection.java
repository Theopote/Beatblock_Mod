package com.beatblock.ui.properties.editors;

import com.beatblock.BeatBlock;
import com.beatblock.automap.spatial.ImpactAlign;
import com.beatblock.automap.spatial.IntraObjectSpatialBake;
import com.beatblock.automap.spatial.SpatialOffset;
import com.beatblock.automap.spatial.SpatialOffsetTable;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledSpatialSchedule;
import com.beatblock.timeline.playback.CompiledStageTarget;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import imgui.ImVec2;
import imgui.type.ImFloat;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AE.3.4 BB-422: light 2D top-down spatial preview from the same bake schedule as compile.
 */
public final class SpatialPreviewSection implements EventPropertySection {

	private static final float PREVIEW_SIZE = 160f;
	private static final int SAMPLE_CAP = 256;

	private final ImFloat scrub = new ImFloat(0f);

	private String cachedFingerprint = "";
	private @Nullable SpatialOffsetTable cachedTable;
	private List<BlockPos> cachedBlocks = List.of();
	private double cachedMotion = 0.5;
	private double cachedMaxDelta = 0.0;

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
		var bb = BeatBlock.getContext();
		if (bb != null && bb.blockAnimationEngine() != null) {
			source = bb.blockAnimationEngine().getStageObjectSystem().get(animParams.targetObject());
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
		String fingerprint = fingerprint(target.id(), spatial, motion, source.getBlocks().size());
		if (!fingerprint.equals(cachedFingerprint) || cachedTable == null) {
			TimelineAnimationEvent previewEvent = buildPreviewEvent(raw, animParams, spatial, motion);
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
			cachedBlocks = source.getBlocks();
			cachedFingerprint = fingerprint;
		}

		SpatialOffsetTable previewTable = cachedTable;
		if (previewTable == null
			|| previewTable.offsets().size() <= 1
			|| cachedMaxDelta <= 1e-12
			|| target.blocks().size() <= 1) {
			ImGui.textDisabled("Tutti / single-block — no stagger table");
			return;
		}

		ImGui.sliderFloat(
			BBTexts.get("beatblock.event.spatial.preview.scrub") + "##spatialPreviewScrub",
			scrub.getData(), 0f, 1f
		);
		double span = cachedMotion + cachedMaxDelta;
		double t = scrub.get() * Math.max(1e-6, span);
		drawTopDown(cachedBlocks, previewTable, t, cachedMotion);
		ImGui.textDisabled(String.format(
			"n=%d  maxΔ=%.3fs  motion=%.3fs",
			previewTable.offsets().size(),
			cachedMaxDelta,
			cachedMotion
		));
	}

	private static SpatialParams resolveFormSpatial(EventEditContext context, TimelineEvent raw) {
		if (context.inheritGroupSpatial.get()) {
			return SpatialParams.fromMap(raw.getParameters());
		}
		SpatialDispatchMode mode = SpatialDispatchMode.fromValue(
			AnimationPropertyEditor.SPATIAL_MODE_VALUES[
				Math.max(0, Math.min(context.spatialModeIndex.get(),
					AnimationPropertyEditor.SPATIAL_MODE_VALUES.length - 1))]);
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

	private static TimelineAnimationEvent buildPreviewEvent(
		TimelineEvent raw,
		AnimationEventParams animParams,
		SpatialParams spatial,
		double motion
	) {
		Map<String, Object> params = new HashMap<>(raw.getParameters());
		params.put("durationSeconds", motion);
		spatial.writeInto(params);
		if (!spatial.inheritGroupSpatial() && spatial.reverse()) {
			params.put("spatialReverse", true);
		} else if (!spatial.reverse()) {
			params.remove("spatialReverse");
		}
		return new TimelineAnimationEvent(
			raw.getId(),
			raw.getTimeSeconds(),
			motion,
			animParams.animationType(),
			animParams.targetObject(),
			animParams.energy(),
			params
		);
	}

	private static void drawTopDown(
		List<BlockPos> blocks,
		SpatialOffsetTable table,
		double t,
		double motion
	) {
		ImVec2 cursor = ImGui.getCursorScreenPos();
		float x0 = cursor.x;
		float y0 = cursor.y;
		ImGui.dummy(PREVIEW_SIZE, PREVIEW_SIZE);
		var dl = ImGui.getWindowDrawList();
		dl.addRectFilled(x0, y0, x0 + PREVIEW_SIZE, y0 + PREVIEW_SIZE, 0xFF1A1E24, 4f);
		dl.addRect(x0, y0, x0 + PREVIEW_SIZE, y0 + PREVIEW_SIZE, 0xFF4A5560, 4f, 0, 1f);

		int minX = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int minZ = Integer.MAX_VALUE;
		int maxZ = Integer.MIN_VALUE;
		int limit = Math.min(SAMPLE_CAP, blocks.size());
		for (int i = 0; i < limit; i++) {
			BlockPos b = blocks.get(i);
			minX = Math.min(minX, b.getX());
			maxX = Math.max(maxX, b.getX());
			minZ = Math.min(minZ, b.getZ());
			maxZ = Math.max(maxZ, b.getZ());
		}
		float spanX = Math.max(1, maxX - minX + 1);
		float spanZ = Math.max(1, maxZ - minZ + 1);
		float pad = 10f;
		float usable = PREVIEW_SIZE - pad * 2f;
		float scale = usable / Math.max(spanX, spanZ);
		float ox = x0 + pad + (usable - spanX * scale) * 0.5f;
		float oy = y0 + pad + (usable - spanZ * scale) * 0.5f;

		Map<String, SpatialOffset> byId = new HashMap<>(table.offsets().size());
		for (SpatialOffset offset : table.offsets()) {
			byId.put(offset.participantId(), offset);
		}
		for (int i = 0; i < limit; i++) {
			BlockPos b = blocks.get(i);
			String id = b.getX() + "," + b.getY() + "," + b.getZ();
			SpatialOffset offset = byId.get(id);
			double delta = offset != null ? offset.deltaSeconds() : 0.0;
			boolean active = t >= delta && t <= delta + motion;
			float cx = ox + (b.getX() - minX + 0.5f) * scale;
			float cy = oy + (b.getZ() - minZ + 0.5f) * scale;
			float r = Math.max(2.5f, scale * 0.35f);
			int color = active ? 0xFF3DDC97 : 0xFF6B7380;
			dl.addCircleFilled(cx, cy, r, color, 8);
		}
		if (blocks.size() > limit) {
			ImGui.textDisabled("… sampled " + limit + " / " + blocks.size());
		}
	}

	private static String fingerprint(
		String targetId,
		SpatialParams spatial,
		double motion,
		int blockCount
	) {
		return targetId + "|" + spatial.inheritGroupSpatial() + "|" + spatial.mode()
			+ "|" + spatial.reverse() + "|" + spatial.sequentialDelaySeconds()
			+ "|" + spatial.propagationSpanSeconds() + "|" + spatial.impactAlign()
			+ "|" + motion + "|" + blockCount;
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
