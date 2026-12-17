package com.beatblock.timeline.playback;

import com.beatblock.automap.spatial.IntraObjectSpatialBake;
import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.BlockBuildOrder;
import com.beatblock.engine.BuildSequenceMode;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.camera.CameraViewMath;
import com.beatblock.engine.layer.BlockEntitySnapshotCodec;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.generation.StepBurstEventFactory;
import com.beatblock.timeline.payload.StageEventPayload;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sub-compiler for stage animation events, STEP-to-BURST expansion, and frozen build layers.
 */
final class StageEventCompiler {

	record StageSelectionResult(
		List<TimelineAnimationEvent> events,
		List<String> skippedEventIds,
		List<TimelineSourceLocation> skippedLocations
	) {}

	private StageEventCompiler() {}

	static StageSelectionResult selectAndCopyStageEvents(
		Timeline document,
		TimelineCompiler.SkipSelection skipSelection
	) {
		List<String> skippedEventIds = new ArrayList<>();
		List<TimelineSourceLocation> skippedLocations = new ArrayList<>();
		List<TimelineAnimationEvent> sourceEvents = document.getStageEvents();
		List<TimelineAnimationEvent> events = new ArrayList<>();
		for (int sourceIndex = 0; sourceIndex < sourceEvents.size(); sourceIndex++) {
			TimelineAnimationEvent event = sourceEvents.get(sourceIndex);
			if (event == null) continue;
			boolean skip = skipSelection.sourceIndexes().contains(sourceIndex)
				|| (!event.getEventId().isBlank() && skipSelection.eventIds().contains(event.getEventId()));
			if (skip) {
				if (!event.getEventId().isBlank()) skippedEventIds.add(event.getEventId());
				TimelineSourceLocation location = skipSelection.locationsByIndex().get(sourceIndex);
				if (location == null) {
					location = new TimelineSourceLocation("", "", event.getEventId(), sourceIndex);
				}
				skippedLocations.add(location);
				continue;
			}
			events.add(copyEvent(event));
		}
		events.sort(Comparator
			.comparingDouble(TimelineAnimationEvent::getTimeSeconds)
			.thenComparing(TimelineAnimationEvent::getEventId));

		Set<String> stageEventIds = new HashSet<>();
		for (TimelineAnimationEvent sourceEvent : sourceEvents) {
			if (sourceEvent != null && !sourceEvent.getEventId().isBlank()) {
				stageEventIds.add(sourceEvent.getEventId());
			}
		}
		for (String skippedId : skipSelection.eventIds()) {
			if (!stageEventIds.contains(skippedId)) {
				skippedEventIds.add(skippedId);
			}
		}
		return new StageSelectionResult(events, skippedEventIds, skippedLocations);
	}

	/**
	 * Freeze unresolved STEP into BURST events inside the compiled program.
	 * Camera-dependent ordering uses the compiled camera track at the STEP event time —
	 * never the live runtime camera.
	 */
	static List<TimelineAnimationEvent> expandUnresolvedStepEvents(
		List<TimelineAnimationEvent> events,
		@Nullable BlockAnimationEngine engine,
		CompiledCameraTrack cameraTrack,
		double bpm,
		double[] referenceBeats
	) {
		if (engine == null || events == null || events.isEmpty()) {
			return events;
		}
		List<TimelineAnimationEvent> out = new ArrayList<>(events.size());
		boolean expandedAny = false;
		for (TimelineAnimationEvent event : events) {
			if (event == null) {
				continue;
			}
			if (!StepBurstEventFactory.isStepDispatch(event)) {
				out.add(event);
				continue;
			}
			RuntimeStageObject target = engine.getStageObjectSystem().get(event.getTargetObjectId());
			if (target == null || target.getBlocks().isEmpty()) {
				out.add(event);
				continue;
			}

			Vec3d cameraPos = null;
			Vec3d cameraForward = null;
			TimelineCameraEvaluator.CameraSample sample = TimelineCameraEvaluator.evaluate(
				cameraTrack,
				bpm,
				event.getTimeSeconds(),
				target.getCenter(),
				0f,
				0f
			);
			if (sample != null && sample.position() != null) {
				cameraPos = sample.position();
				cameraForward = CameraViewMath.forwardFromRotation(sample.yawDeg(), sample.pitchDeg());
			}

			List<TimelineAnimationEvent> bursts = StepBurstEventFactory.expand(
				event, target, referenceBeats, bpm, cameraPos, cameraForward);
			if (bursts.isEmpty()) {
				out.add(event);
				continue;
			}
			expandedAny = true;
			String baseId = event.getEventId().isBlank() ? "step" : event.getEventId();
			for (int i = 0; i < bursts.size(); i++) {
				TimelineAnimationEvent burst = bursts.get(i);
				out.add(copyEvent(new TimelineAnimationEvent(
					baseId + "#burst#" + i,
					burst.getTimeSeconds(),
					burst.getDurationSeconds(),
					burst.getAnimationTypeId(),
					burst.getTargetObjectId(),
					burst.getEnergy(),
					burst.getParameters()
				)));
			}
		}
		if (!expandedAny) {
			return events;
		}
		out.sort(Comparator
			.comparingDouble(TimelineAnimationEvent::getTimeSeconds)
			.thenComparing(TimelineAnimationEvent::getEventId));
		return List.copyOf(out);
	}

	static List<CompiledBuildLayer> compileBuildLayers(@Nullable BuildLayerManager layerManager) {
		if (layerManager == null) {
			return List.of();
		}
		List<CompiledBuildLayer> out = new ArrayList<>();
		for (BuildLayer layer : layerManager.getAll()) {
			if (layer == null) {
				continue;
			}
			RuntimeStageObject stage = layer.getStageObject();
			List<BlockPos> blocks = stage != null
				? List.copyOf(stage.getBlocks())
				: List.of();
			String state = layer.getState() != null ? layer.getState().name() : "FREE_VISIBLE";
			Map<BlockPos, String> encodedNbt = new LinkedHashMap<>();
			try {
				for (Map.Entry<BlockPos, net.minecraft.nbt.NbtCompound> entry
					: layer.getCapturedBlockEntityNbt().entrySet()) {
					if (entry.getKey() != null && entry.getValue() != null) {
						encodedNbt.put(entry.getKey().toImmutable(),
							BlockEntitySnapshotCodec.encode(entry.getValue()));
					}
				}
			} catch (java.io.IOException ex) {
				throw new TimelineCompilationException(
					"Unable to freeze block-entity snapshot for build layer " + layer.getId(), ex);
			}
			out.add(new CompiledBuildLayer(
				layer.getId(),
				layer.getName(),
				layer.getStageObjectId(),
				layer.getBoundClipId(),
				state,
				layer.getGroupId(),
				blocks,
				layer.getCapturedStates(),
				encodedNbt
			));
		}
		out.sort(Comparator.comparing(CompiledBuildLayer::layerId));
		return List.copyOf(out);
	}

	static List<CompiledStageEvent> compileStageEvents(
		List<TimelineAnimationEvent> events,
		@Nullable BlockAnimationEngine engine,
		@Nullable BuildLayerManager layerManager,
		List<CompiledBuildLayer> buildLayers,
		CompilePolicy policy
	) {
		Map<String, CompiledBuildLayer> layersById = new LinkedHashMap<>();
		for (CompiledBuildLayer layer : buildLayers) {
			if (layer != null) {
				layersById.put(layer.layerId(), layer);
			}
		}
		List<CompiledStageEvent> compiled = new ArrayList<>(events.size());
		long sequence = 0;
		for (TimelineAnimationEvent event : events) {
			var definition = engine != null
				? engine.getAnimationLibrary().get(event.getAnimationTypeId())
				: null;
			StageEventPayload payload = event.getPayload();
			String layerId = payload instanceof StageEventPayload.Build build ? build.layerId() : null;
			CompiledBuildLayer frozenLayer = layerId != null ? layersById.get(layerId) : null;
			RuntimeStageObject source = null;
			if (layerId != null && layerManager != null) {
				BuildLayer layer = layerManager.get(layerId);
				if (layer != null) {
					source = layer.getStageObject();
				}
			}
			if (source == null && engine != null) {
				source = engine.getStageObjectSystem().get(event.getTargetObjectId());
			}
			if (policy == CompilePolicy.STRICT && layerId != null && frozenLayer == null) {
				throw new TimelineCompilationException(
					"Missing frozen build layer for event " + event.getEventId() + ": " + layerId);
			}

			CompiledStageTarget target = compileStageTarget(source);
			List<BlockPos> orderedBlocks = target != null ? target.blocks() : List.of();
			if (event.getActionMode() != TimelineAnimationActionMode.ANIMATE
				&& policy == CompilePolicy.STRICT) {
				if (target == null) {
					throw new TimelineCompilationException(
						"Missing frozen target for event " + event.getEventId()
							+ " (" + event.getActionMode() + ")");
				}
				if (target.blocks().isEmpty()) {
					throw new TimelineCompilationException(
						"Empty frozen target for event " + event.getEventId()
							+ " (" + event.getActionMode() + ")");
				}
			}

			if (payload instanceof StageEventPayload.Build build) {
				BuildSequenceMode mode = BuildSequenceMode.fromValue(build.buildMode());
				if (frozenLayer != null) {
					if (policy == CompilePolicy.STRICT) {
						for (BlockPos pos : frozenLayer.blocks()) {
							if (pos == null || !frozenLayer.capturedStates().containsKey(pos)) {
								throw new TimelineCompilationException(
									"Missing captured block state for build layer " + layerId
										+ " at " + pos + " (event " + event.getEventId() + ")");
							}
						}
					}
					if (target != null) {
						orderedBlocks = BlockBuildOrder.sortBlocks(
							frozenLayer.blocks(), mode, target.center(), event, target.id());
					}
				} else if (target != null) {
					orderedBlocks = BlockBuildOrder.sortBlocks(
						target.blocks(), mode, target.center(), event, target.id());
					if (build.dissolve()) {
						orderedBlocks = new ArrayList<>(orderedBlocks);
						Collections.reverse(orderedBlocks);
					}
				}
			}
			// BB-413/414/420: bake Effective Start/End + authoritative spatial schedule.
			CompiledSpatialSchedule schedule = null;
			TimelineAnimationEvent baked = event;
			if (event.getActionMode() == TimelineAnimationActionMode.ANIMATE) {
				IntraObjectSpatialBake.BakeResult bake = IntraObjectSpatialBake.bake(event, target);
				baked = bake.event() != null ? bake.event() : event;
				schedule = bake.schedule();
			}
			compiled.add(new CompiledStageEvent(
				baked, definition, target, sequence++, frozenLayer, orderedBlocks, schedule));
		}
		// BB-419: MID/LAST can move Effective Start earlier — re-sort for PlaybackEngine cursor.
		compiled.sort(Comparator
			.comparingDouble((CompiledStageEvent c) -> c.event() != null ? c.event().getTimeSeconds() : 0.0)
			.thenComparing(c -> c.event() != null ? c.event().getEventId() : ""));
		List<CompiledStageEvent> ordered = new ArrayList<>(compiled.size());
		for (int i = 0; i < compiled.size(); i++) {
			ordered.add(compiled.get(i).withStableSequence(i));
		}
		return List.copyOf(ordered);
	}

	static Map<String, Object> freezeMap(@Nullable Map<String, Object> source) {
		if (source == null || source.isEmpty()) {
			return Map.of();
		}
		Map<String, Object> frozen = new LinkedHashMap<>();
		for (var entry : source.entrySet()) {
			frozen.put(entry.getKey(), freezeValue(entry.getValue()));
		}
		return Map.copyOf(frozen);
	}

	private static @Nullable CompiledStageTarget compileStageTarget(@Nullable RuntimeStageObject source) {
		if (source == null) {
			return null;
		}
		return new CompiledStageTarget(
			source.getId(),
			source.getName(),
			source.getBlocks(),
			source.getCenter(),
			source.getGroupSpec().getSortingStrategy(),
			source.getGroupSpec().getStaggerDelaySeconds()
		);
	}

	private static TimelineAnimationEvent copyEvent(TimelineAnimationEvent event) {
		StageEventPayload payload = event.getPayload();
		if (!Double.isFinite(payload.durationSeconds())) {
			throw new TimelineCompilationException(
				"Non-finite duration for event " + event.getEventId() + ": " + payload.durationSeconds());
		}
		return new TimelineAnimationEvent(
			event.getEventId(),
			event.getTimeSeconds(),
			payload.durationSeconds(),
			payload.animationType(),
			payload.targetObject(),
			payload.energy(),
			freezeMap(payload.toParameterMap())
		);
	}

	private static Object freezeValue(Object value) {
		if (value == null || value instanceof String || value instanceof Number
			|| value instanceof Boolean || value instanceof Character || value instanceof Enum<?>) {
			return value;
		}
		if (value instanceof Map<?, ?> map) {
			Map<String, Object> frozen = new LinkedHashMap<>();
			for (var entry : map.entrySet()) {
				frozen.put(String.valueOf(entry.getKey()), freezeValue(entry.getValue()));
			}
			return Map.copyOf(frozen);
		}
		if (value instanceof Iterable<?> iterable) {
			List<Object> frozen = new ArrayList<>();
			for (Object item : iterable) {
				frozen.add(freezeValue(item));
			}
			return List.copyOf(frozen);
		}
		if (value.getClass().isArray()) {
			List<Object> frozen = new ArrayList<>(Array.getLength(value));
			for (int i = 0; i < Array.getLength(value); i++) {
				frozen.add(freezeValue(Array.get(value, i)));
			}
			return List.copyOf(frozen);
		}
		throw new TimelineCompilationException(
			"Unsupported mutable parameter type: " + value.getClass().getName());
	}
}
