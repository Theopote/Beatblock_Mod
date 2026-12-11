package com.beatblock.phase166;

import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BeatBlock Reference Show v1 — programmable 30s fixture for Phase 1.6.6.
 * <p>
 * Fixed camera anchor / seed-derived stem PCM; emerald LAYER_REVEAL captured material.
 * Not a packaged beatmap project.
 */
public final class ReferenceShowV1 {

	public static final double DURATION_SECONDS = 30.0;
	public static final double BPM = 120.0;
	/** Canonical verification time from the acceptance timeline diagram. */
	public static final double VERIFY_AT_SECONDS = 15.0;
	/**
	 * Deterministic seed used when generating {@code bass.wav}/{@code high.wav} PCM
	 * under {@code src/test/resources/phase166/} (observable audio identity).
	 */
	public static final long RANDOM_SEED = 166_000L;

	/** Frozen camera evaluation anchor — wired into resolve / harness observe. */
	public static final Vec3d CAMERA_ANCHOR = new Vec3d(0.0, 70.0, 8.0);
	public static final float CAMERA_FALLBACK_YAW = 0f;
	public static final float CAMERA_FALLBACK_PITCH = 10f;

	public static final String STEM_BASS = "bass";
	public static final String STEM_HIGH = "high";

	private ReferenceShowV1() {}

	public record Fixture(
		Timeline timeline,
		BlockAnimationEngine engine,
		BuildLayerManager layers,
		CompiledTimelineSnapshot program,
		Map<BlockPos, BlockState> baselineWorld,
		Path stemRoot,
		Map<String, Path> stemPaths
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
			// Non-default captured material for LAYER_REVEAL (documented emerald).
			captured.put(pos, Blocks.EMERALD_BLOCK.getDefaultState());
		}
		var revealStage = StageObjectSystem.fromBlocks("reveal-wall", "Reveal Wall", revealBlocks);
		engine.getStageObjectSystem().register(revealStage);
		layers.registerRestored(new BuildLayer(
			"reveal-layer", "Reveal Layer", revealStage, LayerVisibilityState.FREE_HIDDEN, captured, null));

		// Original world baseline for export / loop restore (air under all show cells).
		Map<BlockPos, BlockState> baselineWorld = new LinkedHashMap<>();
		for (BlockPos pos : placeBlocks) {
			baselineWorld.put(pos.toImmutable(), Blocks.AIR.getDefaultState());
		}
		for (BlockPos pos : dissolveBlocks) {
			baselineWorld.put(pos.toImmutable(), Blocks.AIR.getDefaultState());
		}
		for (BlockPos pos : revealBlocks) {
			baselineWorld.put(pos.toImmutable(), Blocks.AIR.getDefaultState());
		}

		// Camera: PATH clip with keyframes, gap/release, second clip (Phase164 pattern).
		CameraTrackFactory.addPathSegment(
			timeline, 0.0, 6.0,
			CAMERA_ANCHOR.x, CAMERA_ANCHOR.y, CAMERA_ANCHOR.z,
			0.0, 5.0, "LINEAR");
		var camTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var firstClip = camTrack != null && !camTrack.getClips().isEmpty()
			? camTrack.getClips().getFirst() : null;
		if (firstClip != null) {
			TimelineOperations.addEvent(firstClip, 3.0, EventType.CAMERA_KEYFRAME,
				Map.of("x", 4.0, "y", 72.0, "z", 6.0, "yawDeg", 25.0, "pitchDeg", 8.0, "ease", "LINEAR"));
			TimelineOperations.addEvent(firstClip, 6.0, EventType.CAMERA_KEYFRAME,
				Map.of("x", 8.0, "y", 74.0, "z", 4.0, "yawDeg", 45.0, "pitchDeg", 12.0, "ease", "LINEAR"));
		}
		// Gap 6–9s = camera release (no active clip).
		CameraTrackFactory.addPathSegment(
			timeline, 9.0, 11.0,
			CAMERA_ANCHOR.x + 2.0, CAMERA_ANCHOR.y + 1.0, CAMERA_ANCHOR.z - 1.0,
			90.0, 0.0, "LINEAR");
		var secondClip = camTrack != null && camTrack.getClips().size() >= 2
			? camTrack.getClips().get(1) : null;
		if (secondClip != null) {
			TimelineOperations.addEvent(secondClip, 15.0, EventType.CAMERA_KEYFRAME,
				Map.of("x", 2.0, "y", 71.0, "z", 10.0, "yawDeg", 120.0, "pitchDeg", -5.0, "ease", "LINEAR"));
			TimelineOperations.addEvent(secondClip, 20.0, EventType.CAMERA_KEYFRAME,
				Map.of("x", 0.0, "y", 70.0, "z", 8.0, "yawDeg", 180.0, "pitchDeg", 0.0, "ease", "LINEAR"));
		}

		Path stemRoot = materializeStemRoot();
		Map<String, Path> stemPaths = Map.of(
			STEM_BASS, stemRoot.resolve("bass.wav"),
			STEM_HIGH, stemRoot.resolve("high.wav")
		);
		timeline.setMetadata("stemPath_" + STEM_BASS, "bass.wav");
		timeline.setMetadata("stemPath_" + STEM_HIGH, "high.wav");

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

		// 1.0s kicks keep beat-paced BUILD partial at the 15s verify point (Reveal still mid).
		for (double t = 0.0; t <= DURATION_SECONDS; t += 1.0) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}

		// Globals spanning the show — Master + Stem AudioMix on real channel names.
		timeline.addGlobalPayloadEvent(7.0,
			new GlobalEventPayload.EnvironmentLighting("ShowLight", 1.1, 1f, 0.9f, 0.7f, 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(8.0,
			new GlobalEventPayload.AudioMix("MasterBus", "master", 0.8f, 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(9.0,
			new GlobalEventPayload.AudioMix("BassBus", STEM_BASS, 0.5f, 0),
			TimelineEventOrigin.MANUAL);
		timeline.addGlobalPayloadEvent(9.5,
			new GlobalEventPayload.AudioMix("HighBus", STEM_HIGH, 0.6f, 0),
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
		return new Fixture(timeline, engine, layers, program, Map.copyOf(baselineWorld), stemRoot, stemPaths);
	}

	public static CompiledTimelineSnapshot compileProgram() {
		return create().program();
	}

	/**
	 * Copy classpath stems into a writable beatmap root so {@link com.beatblock.audio.AudioPathPolicy}
	 * can resolve embedded paths. PCM identity is {@link #RANDOM_SEED}-derived at resource generation time.
	 */
	public static Path materializeStemRoot() {
		try {
			Path root = Files.createTempDirectory("phase166-refshow-stems-");
			copyResourceStem("phase166/bass.wav", root.resolve("bass.wav"));
			copyResourceStem("phase166/high.wav", root.resolve("high.wav"));
			return root;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void copyResourceStem(String resource, Path dest) throws IOException {
		try (InputStream in = ReferenceShowV1.class.getClassLoader().getResourceAsStream(resource)) {
			if (in == null) {
				throw new IOException("missing test resource: " + resource);
			}
			Files.copy(in, dest);
		}
	}

	private static List<BlockPos> row(int x0, int y, int z, int count) {
		List<BlockPos> blocks = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			blocks.add(new BlockPos(x0 + i, y, z));
		}
		return blocks;
	}
}
