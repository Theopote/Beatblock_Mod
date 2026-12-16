package com.beatblock.ui.properties.editors;

import com.beatblock.BeatBlock;
import com.beatblock.automap.spatial.ImpactAlign;
import com.beatblock.automap.spatial.IntraObjectSpatialBake;
import com.beatblock.automap.spatial.MotifAxisKind;
import com.beatblock.automap.spatial.PropagationRequest;
import com.beatblock.automap.spatial.SpatialMotifMapping;
import com.beatblock.automap.spatial.SpatialOffset;
import com.beatblock.automap.spatial.SpatialOffsetTable;
import com.beatblock.automap.spatial.SpatialParticipant;
import com.beatblock.automap.spatial.SpatialPropagator;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.timeline.AnimationEventParams;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.playback.CompiledStageTarget;
import com.beatblock.ui.i18n.BBTexts;
import imgui.ImGui;
import imgui.type.ImFloat;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * AE.3.3 Phase B: lightweight spatial preview using the same Propagator table as compile.
 */
public final class SpatialPreviewSection implements EventPropertySection {

	private final ImFloat scrub = new ImFloat(0f);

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
		TimelineAnimationEvent event = new TimelineAnimationEvent(
			raw.getId(),
			raw.getTimeSeconds(),
			animParams.durationSeconds(),
			animParams.animationType(),
			animParams.targetObject(),
			animParams.energy(),
			raw.getParameters()
		);
		RuntimeStageObject source = null;
		var bb = BeatBlock.getContext();
		if (bb != null && bb.blockAnimationEngine() != null) {
			source = bb.blockAnimationEngine().getStageObjectSystem().get(event.getTargetObjectId());
		}
		if (source == null || source.getBlocks() == null || source.getBlocks().isEmpty()) {
			ImGui.textDisabled(BBTexts.get("beatblock.event.spatial.preview.missing"));
			return;
		}

		SpatialParams spatial = SpatialParams.fromMap(event.getParameters());
		if (!context.inheritGroupSpatial.get()) {
			SpatialDispatchMode mode = SpatialDispatchMode.fromValue(
				AnimationPropertyEditor.SPATIAL_MODE_VALUES[
					Math.max(0, Math.min(context.spatialModeIndex.get(),
						AnimationPropertyEditor.SPATIAL_MODE_VALUES.length - 1))]);
			double delay = parseDouble(context.editorHost().spatialDelayBuffer.get(), -1.0);
			double span = parseDouble(context.editorHost().propagationSpanBuffer.get(), -1.0);
			spatial = new SpatialParams(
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

		CompiledStageTarget target = new CompiledStageTarget(
			source.getId(),
			source.getName(),
			source.getBlocks(),
			source.getCenter(),
			source.getGroupSpec().getSortingStrategy(),
			source.getGroupSpec().getStaggerDelaySeconds()
		);
		if (target.blocks().size() <= 1 || spatial.mode() == SpatialDispatchMode.ALL) {
			ImGui.textDisabled("Tutti / single-block — no stagger table");
			return;
		}

		double motion = parseDouble(context.editorHost().durationBuffer.get(), event.getDurationSeconds());
		double stepOrSpan = spatial.hasExplicitSpan()
			? spatial.propagationSpanSeconds()
			: (spatial.hasExplicitDelay() ? spatial.sequentialDelaySeconds() : 0.05);
		PropagationRequest request = SpatialMotifMapping.fromDispatchMode(
			spatial.mode(), MotifAxisKind.X, stepOrSpan, spatial.reverse(),
			spatial.hasExplicitSpan(), spatial.impactAlign());
		List<BlockPos> blocks = IntraObjectSpatialBake.sortBlocks(target, spatial.mode(), event);
		List<SpatialParticipant> participants = new ArrayList<>(blocks.size());
		for (BlockPos block : blocks) {
			String id = block.getX() + "," + block.getY() + "," + block.getZ();
			participants.add(SpatialParticipant.of(id, new Vec3d(
				block.getX() + 0.5, block.getY(), block.getZ() + 0.5)));
		}
		SpatialOffsetTable table = SpatialPropagator.compute(participants, request);
		ImGui.sliderFloat(
			BBTexts.get("beatblock.event.spatial.preview.scrub") + "##spatialPreviewScrub",
			scrub.getData(), 0f, 1f
		);
		double t = scrub.get() * (motion + table.maxDeltaSeconds());
		int shown = 0;
		int limit = Math.min(24, table.offsets().size());
		for (int i = 0; i < limit; i++) {
			SpatialOffset offset = table.offsets().get(i);
			boolean active = t >= offset.deltaSeconds() && t <= offset.deltaSeconds() + motion;
			ImGui.text(String.format(
				"%s Δ=%.3f %s",
				offset.participantId(),
				offset.deltaSeconds(),
				active ? "*" : ""
			));
			shown++;
		}
		if (table.offsets().size() > shown) {
			ImGui.textDisabled("… +" + (table.offsets().size() - shown) + " (sampled)");
		}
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
