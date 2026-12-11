package com.beatblock.phase166;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BeatBlock Reference Show v1 — programmable 30s fixture for Phase 1.6.6.
 * Fixed seeds / anchors; not a packaged beatmap project.
 */
public final class ReferenceShowV1 {

	public static final double DURATION_SECONDS = 30.0;
	public static final double BPM = 120.0;
	/** Canonical verification time from the acceptance timeline diagram. */
	public static final double VERIFY_AT_SECONDS = 15.0;
	public static final long RANDOM_SEED = 166_000L;

	private ReferenceShowV1() {}

	public record Fixture(
		Timeline timeline,
		BlockAnimationEngine engine,
		BuildLayerManager layers,
		CompiledTimelineSnapshot program
	) {}

	public static Fixture create() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		BuildLayerManager layers = engine.getBuildLayerManager();
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(DURATION_SECONDS);
		timeline.setMetadata("bpm", BPM);
		timeline.setMetadata("referenceShow", "v1");
		timeline.setMetadata("referenceShowSeed", RANDOM_SEED);

		List<BlockPos> placeBlocks = row(0, 64, 0, 10);
		engine.getStageObjectSystem().register(
			StageObjectSystem.fromBlocks("place-wall", "Place Wall", placeBlocks));

		List<BlockPos> dissolveBlocks = row(0, 65, 0, 10);
		engine.getStageObjectSystem().register(
			StageObjectSystem.fromBlocks("dissolve-wall", "Dissolve Wall", dissolveBlocks));

		List<BlockPos> revealBlocks = row(0, 66, 0, 10);
		Map<BlockPos, BlockState> captured = new LinkedHashMap<>();
		for (BlockPos pos : revealBlocks) {
			captured.put(pos, Blocks.EMERALD_BLOCK.getDefaultState());
		}
		var revealStage = StageObjectSystem.fromBlocks("reveal-wall", "Reveal Wall", revealBlocks);
		engine.getStageObjectSystem().register(revealStage);
		layers.registerRestored(new BuildLayer(
			"reveal-layer", "Reveal Layer", revealStage, LayerVisibilityState.FREE_HIDDEN, captured, null));

		// BUILD place 3–8s
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ref-place", 3.0, 5.0, "Pulse", "place-wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "place-wall",
				"buildMode", "wall",
				"durationSeconds", 5.0)));

		// LAYER_REVEAL 10–18s (covers 15s verify point)
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ref-reveal", 10.0, 8.0, "Pulse", "reveal-wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "reveal-wall",
				"layerId", "reveal-layer",
				"buildMode", "wall",
				"durationSeconds", 8.0)));

		// PLACE then DISSOLVE 21–26s on dissolve-wall (full place first via early build)
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ref-prebuild", 0.5, 2.0, "Pulse", "dissolve-wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "dissolve-wall",
				"buildMode", "wall",
				"durationSeconds", 2.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"ref-dissolve", 21.0, 5.0, "Pulse", "dissolve-wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "dissolve-wall",
				"buildMode", "wall",
				"buildDissolve", true,
				"durationSeconds", 5.0)));

		for (double t = 0.0; t <= DURATION_SECONDS; t += 0.5) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}

		// Globals spanning the show
		timeline.addGlobalPayloadEvent(7.0,
			new GlobalEventPayload.EnvironmentLighting("ShowLight", 1.1, 1f, 0.9f, 0.7f, 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(8.0,
			new GlobalEventPayload.AudioMix("MasterBus", "master", 0.8f, 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(9.0,
			new GlobalEventPayload.AudioMix("BassBus", "bass", 0.5f, 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(11.0,
			new GlobalEventPayload.LocalVisualWeather("Rain", "rain", 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(12.0,
			new GlobalEventPayload.ScreenTint("Mood", 0.4, 0.2f, 0.3f, 0.6f, 6.0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(14.0,
			new GlobalEventPayload.ScreenFlash("Hit", 1f, 1f, 1f, 0.4),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(16.0,
			new GlobalEventPayload.ParticleBurst("Spark", "flame", 0.0, 70.0, 0.0, 12, 0.4, 0.2),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(28.0,
			new GlobalEventPayload.EnvironmentReset("Reset"),
			TimelineEventOrigin.MANUAL);

		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, layers);
		return new Fixture(timeline, engine, layers, program);
	}

	public static CompiledTimelineSnapshot compileProgram() {
		return create().program();
	}

	private static List<BlockPos> row(int x0, int y, int z, int count) {
		List<BlockPos> blocks = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			blocks.add(new BlockPos(x0 + i, y, z));
		}
		return blocks;
	}
}
