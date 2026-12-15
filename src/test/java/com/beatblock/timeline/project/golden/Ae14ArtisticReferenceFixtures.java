package com.beatblock.timeline.project.golden;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.influence.WeightedDropMotion;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AE.1.4 artistic reference projects (Gravity / Pulse / Rhythm Dialogue).
 * Reuses Golden / OSC / stage paths — not a second showcase framework.
 */
public final class Ae14ArtisticReferenceFixtures {

	public static final String AUDIO_GRAVITY = "synthetic://ae14/gravity.wav";
	public static final String AUDIO_PULSE = "synthetic://ae14/pulse.wav";
	public static final String AUDIO_DIALOGUE = "synthetic://ae14/rhythm-dialogue.wav";

	private Ae14ArtisticReferenceFixtures() {
	}

	/** Reference A — Gravity: Musical Weighted Drop, 18s @ 120 BPM. */
	public static GoldenProjectContext gravity() {
		final double duration = 18.0;
		final double bpm = 120.0;
		Timeline timeline = baseTimeline("AE14 Gravity", "ae14-a-gravity", duration, bpm, AUDIO_GRAVITY);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		addGround(layers);
		List<String> groupA = addCubeColumn(layers, "DropA", 0, 64, 0, 3, Blocks.BLUE_CONCRETE.getDefaultState());
		List<String> groupB = addCubeColumn(layers, "DropB", 3, 66, 0, 3, Blocks.LIGHT_BLUE_CONCRETE.getDefaultState());
		// BB-373: true multi-block StageObject for sync landing vs ground contact.
		String slab = addMultiBlockSlab(layers, "SyncSlab", -1, 64, 2, 3, 1, Blocks.CYAN_CONCRETE.getDefaultState());

		timeline.addMarker(new TimelineMarker("intro", 0.0, "Intro", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("accents", 4.0, "Accents", MarkerType.DROP));
		timeline.addMarker(new TimelineMarker("groups", 10.0, "Groups", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("sync", 14.0, "Sync Landing", MarkerType.DROP));

		// Single-block accents on downbeats (Impact offset ~ fall prep).
		double[] accentBeats = {4.0, 5.0, 6.0, 7.0, 8.0};
		for (int i = 0; i < accentBeats.length; i++) {
			String target = groupA.get(i % groupA.size());
			double start = accentBeats[i] - 0.6;
			addMusicalDrop(timeline, "g-a-" + i, start, 1.2, 0.6, target, 0.85f + (i % 2) * 0.1f, 0.22f, 5.0f, 0.12f, 8.0);
		}
		// Alternating single-block drops with Bounce/Damping contrast.
		double[] groupBeats = {10.0, 11.0, 12.0, 13.0};
		for (int i = 0; i < groupBeats.length; i++) {
			List<String> group = (i % 2 == 0) ? groupA : groupB;
			String target = group.get(i % group.size());
			double start = groupBeats[i] - 0.5;
			float bounce = (i % 3 == 0) ? 0.30f : WeightedDropMotion.DEFAULT_BOUNCE;
			float damping = (i % 3 == 1) ? 8.0f : WeightedDropMotion.DEFAULT_DAMPING;
			addMusicalDrop(timeline, "g-b-" + i, start, 1.0, 0.5, target, 0.7f, bounce, damping, 0.14f, 6.0 + i);
		}
		// Multi-block sync landing (same Impact, shared StageObject).
		addMusicalDrop(timeline, "g-sync", 14.0 - 0.55, 1.1, 0.55, slab, 0.95f, 0.20f, 5.5f, 0.14f, 9.0);
		// Zero Anticipation hit on final accent.
		addMusicalDrop(timeline, "g-zero", 16.0, 0.8, 0.0, groupA.getFirst(), 1.0f, 0.18f, 5.0f, 0.12f, 10.0);

		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 4.0, 10.0, 14.0, 16.0, duration});
	}

	/** Reference B — Pulse: Soft / Punch / Elastic on same rhythm + Energy. */
	public static GoldenProjectContext pulse() {
		final double duration = 18.0;
		final double bpm = 120.0;
		Timeline timeline = baseTimeline("AE14 Pulse", "ae14-b-pulse", duration, bpm, AUDIO_PULSE);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		addGround(layers);
		String soft = addCube(layers, "SoftCube", 0, 64, 0, Blocks.CYAN_CONCRETE.getDefaultState());
		String punch = addCube(layers, "PunchCube", 2, 64, 0, Blocks.ORANGE_CONCRETE.getDefaultState());
		String elastic = addCube(layers, "ElasticCube", 4, 64, 0, Blocks.LIME_CONCRETE.getDefaultState());

		timeline.addMarker(new TimelineMarker("soft", 2.0, "Soft", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("punch", 7.0, "Punch", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("elastic", 12.0, "Elastic", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("sync", 16.0, "Style Sync", MarkerType.DROP));

		double[] hits = {2.0, 3.0, 4.0, 5.0};
		for (int i = 0; i < hits.length; i++) {
			addMusicalPulse(timeline, "p-soft-" + i, hits[i] - 0.25, 0.6, 0.25, soft, 0.8f, PulseMotionStyle.SOFT);
		}
		double[] hits2 = {7.0, 8.0, 9.0, 10.0};
		for (int i = 0; i < hits2.length; i++) {
			addMusicalPulse(timeline, "p-punch-" + i, hits2[i] - 0.25, 0.6, 0.25, punch, 0.8f, PulseMotionStyle.PUNCH);
		}
		double[] hits3 = {12.0, 13.0, 14.0, 15.0};
		for (int i = 0; i < hits3.length; i++) {
			addMusicalPulse(timeline, "p-elastic-" + i, hits3[i] - 0.25, 0.6, 0.25, elastic, 0.8f, PulseMotionStyle.ELASTIC);
		}
		// BB-373: same-beat triple comparison — identical Energy/Duration/Anticipation.
		final double syncImpact = 16.0;
		final double syncDur = 0.6;
		final double syncOff = 0.25;
		final float syncEnergy = 0.85f;
		addMusicalPulse(timeline, "p-sync-soft", syncImpact - syncOff, syncDur, syncOff, soft, syncEnergy, PulseMotionStyle.SOFT);
		addMusicalPulse(timeline, "p-sync-punch", syncImpact - syncOff, syncDur, syncOff, punch, syncEnergy, PulseMotionStyle.PUNCH);
		addMusicalPulse(timeline, "p-sync-elastic", syncImpact - syncOff, syncDur, syncOff, elastic, syncEnergy, PulseMotionStyle.ELASTIC);

		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 2.0, 7.0, 12.0, 16.0, duration});
	}

	/** Reference C — Rhythm Dialogue: Drop + Pulse combo, 24s. */
	public static GoldenProjectContext rhythmDialogue() {
		final double duration = 24.0;
		final double bpm = 120.0;
		Timeline timeline = baseTimeline("AE14 Rhythm Dialogue", "ae14-c-rhythm-dialogue", duration, bpm, AUDIO_DIALOGUE);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		addGround(layers);
		List<String> drops = addCubeColumn(layers, "Bass", -2, 65, 0, 4, Blocks.BLUE_CONCRETE.getDefaultState());
		List<String> pulses = addCubeColumn(layers, "Treble", 2, 64, 0, 4, Blocks.YELLOW_CONCRETE.getDefaultState());
		String tuttiSlab = addMultiBlockSlab(layers, "TuttiSlab", -1, 64, -2, 4, 1, Blocks.RED_CONCRETE.getDefaultState());

		timeline.addMarker(new TimelineMarker("bass", 0.0, "Bass Drop", MarkerType.DROP));
		timeline.addMarker(new TimelineMarker("call", 8.0, "Call Response", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("tutti", 16.0, "Tutti", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("close", 22.0, "Close", MarkerType.DROP));

		// Low (bass drop) opening phrase.
		for (int i = 0; i < 6; i++) {
			double impact = 2.0 + i;
			addMusicalDrop(
				timeline, "rd-drop-" + i, impact - 0.55, 1.1, 0.55,
				drops.get(i % drops.size()), 0.9f, 0.2f, 5.0f, 0.12f, 7.0 + i * 0.5);
		}
		// BB-375: integer beats = low/Drop; half-beats = high/Pulse (matches ae14 dialogue WAV).
		for (int i = 0; i < 8; i++) {
			double impact = 8.0 + i * 0.5;
			boolean lowDrop = i % 2 == 0;
			if (lowDrop) {
				addMusicalDrop(
					timeline, "rd-call-" + i, impact - 0.45, 0.9, 0.45,
					drops.get(i % drops.size()), 0.75f, 0.18f, 5.0f, 0.12f, 6.5);
			} else {
				PulseMotionStyle style = switch ((i / 2) % 3) {
					case 0 -> PulseMotionStyle.SOFT;
					case 1 -> PulseMotionStyle.PUNCH;
					default -> PulseMotionStyle.ELASTIC;
				};
				addMusicalPulse(
					timeline, "rd-resp-" + i, impact - 0.2, 0.5, 0.2,
					pulses.get(i % pulses.size()), 0.8f, style);
			}
		}
		// Tutti multi-object climax + light VFX.
		for (int i = 0; i < 4; i++) {
			double impact = 16.0 + i;
			addMusicalDrop(
				timeline, "rd-tutti-d-" + i, impact - 0.5, 1.0, 0.5,
				drops.get(i % drops.size()), 1.0f, 0.25f, 6.0f, 0.15f, 9.0);
			addMusicalPulse(
				timeline, "rd-tutti-p-" + i, impact - 0.2, 0.55, 0.2,
				pulses.get(i % pulses.size()), 0.85f, PulseMotionStyle.PUNCH);
		}
		addMusicalDrop(timeline, "rd-tutti-slab", 18.0 - 0.5, 1.0, 0.5, tuttiSlab, 1.0f, 0.22f, 5.5f, 0.14f, 10.0);
		// Musical close — no dead 4.5s tail.
		addMusicalDrop(timeline, "rd-close-drop", 22.0 - 0.5, 1.0, 0.5, drops.getFirst(), 1.0f, 0.2f, 5.0f, 0.12f, 8.0);
		addMusicalPulse(timeline, "rd-close-pulse", 23.0 - 0.2, 0.55, 0.2, pulses.getFirst(), 0.9f, PulseMotionStyle.PUNCH);

		// BB-385: clear push toward stage (z→0); IGNORE collision so open-air Dolly stays stable.
		CameraTrackFactory.addDollySegment(
			timeline, 0.0, 8.0, 0.0, 70.0, 14.0, 180.0, 8.0,
			com.beatblock.timeline.TimelineEventOrigin.MANUAL,
			Map.of(
				com.beatblock.automap.camera.CameraSegmentSemantics.KEY_COLLISION_POLICY,
				com.beatblock.automap.camera.CameraCollisionPolicy.IGNORE.name()));
		CameraTrackFactory.addOrbitSegment(timeline, 8.0, 8.0, 0.0, 64.0, 0.0, 12.0, 4.0, 0.0, 120.0);
		CameraTrackFactory.addCraneSegment(timeline, 16.0, 8.0, 0.0, 68.0, 10.0, -20.0, -15.0, 4.0);

		var globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		var globalClip = TimelineOperations.addClip(globalTrack, 0.0, duration);
		TimelineOperations.addEvent(globalClip, 8.0, EventType.GLOBAL, Map.of(
			"type", "LIGHTING", "name", "Call Light", "intensity", 0.7,
			"r", 1.0, "g", 0.9, "b", 0.55, "durationSeconds", 4.0));
		TimelineOperations.addEvent(globalClip, 16.0, EventType.GLOBAL, Map.of(
			"type", "screen-flash", "name", "Tutti Flash", "durationSeconds", 0.3,
			"r", 1.0, "g", 1.0, "b", 1.0, "intensity", 0.85));
		TimelineOperations.addEvent(globalClip, 22.0, EventType.GLOBAL, Map.of(
			"type", "screen_tint", "name", "Close Tint", "intensity", 0.3,
			"r", 0.15, "g", 0.35, "b", 0.9, "durationSeconds", 2.0));

		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 8.0, 16.0, 18.0, 22.0, duration});
	}

	public static List<Map.Entry<String, GoldenProjectContext>> all() {
		List<Map.Entry<String, GoldenProjectContext>> list = new ArrayList<>();
		list.add(Map.entry("ae14-a-gravity.osc", gravity()));
		list.add(Map.entry("ae14-b-pulse.osc", pulse()));
		list.add(Map.entry("ae14-c-rhythm-dialogue.osc", rhythmDialogue()));
		return List.copyOf(list);
	}

	private static Timeline baseTimeline(
		String name, String projectId, double durationSeconds, double bpm, String audioPath
	) {
		Timeline timeline = Timeline.createDefault();
		timeline.setName(name);
		timeline.setDurationSeconds(durationSeconds);
		timeline.setMetadata("projectId", projectId);
		timeline.setMetadata("audioPath", audioPath);
		timeline.setMetadata("audioKind", "SYNTHETIC");
		timeline.setMetadata("audioLicense", "SYNTHETIC/MIT");
		timeline.setMetadata("bpm", bpm);
		timeline.setMetadata("ae14ArtisticReference", true);
		// BB-384: formal audio clip so portable / golden OSC compile a non-empty schedule.
		com.beatblock.timeline.rendering.TimelineAudioBindingSupport.ensureLegacyRootAudioClip(
			timeline, null, audioPath, false);
		return timeline;
	}

	private static void addGround(BuildLayerManager layers) {
		List<BlockPos> groundBlocks = new ArrayList<>();
		for (int x = -4; x <= 4; x++) {
			for (int z = -2; z <= 2; z++) {
				groundBlocks.add(new BlockPos(x, 63, z));
			}
		}
		RuntimeStageObject ground = StageObjectSystem.fromBlocks("Ground", "Ground", groundBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-ground", "Ground", ground, LayerVisibilityState.FREE_VISIBLE,
			captured(groundBlocks, Blocks.GRAY_CONCRETE.getDefaultState()), null));
	}

	private static String addCube(
		BuildLayerManager layers, String id, int x, int y, int z, BlockState state
	) {
		List<BlockPos> blocks = List.of(new BlockPos(x, y, z));
		RuntimeStageObject obj = StageObjectSystem.fromBlocks(id, id, blocks);
		layers.registerRestored(new BuildLayer(
			"layer-" + id, id, obj, LayerVisibilityState.FREE_VISIBLE,
			captured(blocks, state), null));
		return id;
	}

	private static List<String> addCubeColumn(
		BuildLayerManager layers, String prefix, int x, int baseY, int z, int count, BlockState state
	) {
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			String id = prefix + "_" + i;
			ids.add(addCube(layers, id, x, baseY + i, z, state));
		}
		return ids;
	}

	/** Multi-block StageObject (BB-373 sync landing / tutti). */
	private static String addMultiBlockSlab(
		BuildLayerManager layers, String id, int x0, int y, int z, int width, int depth, BlockState state
	) {
		List<BlockPos> blocks = new ArrayList<>();
		for (int dx = 0; dx < width; dx++) {
			for (int dz = 0; dz < depth; dz++) {
				blocks.add(new BlockPos(x0 + dx, y, z + dz));
			}
		}
		RuntimeStageObject obj = StageObjectSystem.fromBlocks(id, id, blocks);
		layers.registerRestored(new BuildLayer(
			"layer-" + id, id, obj, LayerVisibilityState.FREE_VISIBLE,
			captured(blocks, state), null));
		return id;
	}

	private static void addMusicalDrop(
		Timeline timeline,
		String id,
		double start,
		double duration,
		double offset,
		String target,
		float energy,
		float bounce,
		float damping,
		float compression,
		double meteorHeight
	) {
		Map<String, Object> base = new HashMap<>();
		base.put("animationType", "RhythmDrop");
		base.put("durationSeconds", duration);
		base.put("targetObject", target);
		base.put("energy", energy);
		base.put("actionMode", "ANIMATE");
		base.put(WeightedDropMotion.KEY_BOUNCE, bounce);
		base.put(WeightedDropMotion.KEY_DAMPING, damping);
		base.put(WeightedDropMotion.KEY_COMPRESSION, compression);
		base.put("meteorHeight", meteorHeight);
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(base, "RhythmDrop", duration, offset);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent(id, start, duration, "RhythmDrop", target, energy, params)
		);
	}

	private static void addMusicalPulse(
		Timeline timeline,
		String id,
		double start,
		double duration,
		double offset,
		String target,
		float energy,
		PulseMotionStyle style
	) {
		Map<String, Object> base = new HashMap<>();
		base.put("animationType", "Pulse");
		base.put("durationSeconds", duration);
		base.put("targetObject", target);
		base.put("energy", energy);
		base.put("actionMode", "ANIMATE");
		base.put(PulseMotionStyle.KEY, style.name());
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(base, "Pulse", duration, offset);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent(id, start, duration, "Pulse", target, energy, params)
		);
	}

	private static Map<BlockPos, BlockState> captured(List<BlockPos> blocks, BlockState state) {
		Map<BlockPos, BlockState> map = new LinkedHashMap<>();
		for (BlockPos pos : blocks) {
			map.put(pos, state);
		}
		return map;
	}
}
