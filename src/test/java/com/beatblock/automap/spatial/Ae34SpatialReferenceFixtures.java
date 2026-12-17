package com.beatblock.automap.spatial;

import com.beatblock.engine.GroupSortingStrategy;
import com.beatblock.engine.GroupSpec;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.payload.SpatialParams;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AE.3.4 portable reference fixtures: Spatial Wave / Radial Resonance /
 * Architectural Field / Spatial Symphony.
 */
public final class Ae34SpatialReferenceFixtures {

		/** Relative pack-local stems only — never synthetic:// (BB-430). */
		public static final String AUDIO_WAVE = "spatial-wave.wav";
		public static final String AUDIO_RADIAL = "radial-resonance.wav";
		public static final String AUDIO_FIELD = "architectural-field.wav";
		public static final String AUDIO_SYMPHONY = "spatial-symphony.wav";

	private Ae34SpatialReferenceFixtures() {}

	/** Pack F — 10×10 grid, ~20s: linear / reverse / Drop+Pulse / FIRST·MID·LAST. */
	public static GoldenProjectContext spatialWave() {
		final double duration = 20.0;
		Timeline timeline = baseTimeline("AE34 Spatial Wave", "ae34-spatial-wave", duration, 120.0, AUDIO_WAVE);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		addGround(layers, -1, 11, -1, 11);
		String grid = addGrid(layers, "WaveGrid", 0, 64, 0, 10, 10, Blocks.LIGHT_BLUE_CONCRETE.getDefaultState());

		timeline.addMarker(new TimelineMarker("intro", 0.0, "Intro", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("wave", 4.0, "Wave", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("reverse", 10.0, "Reverse", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("align", 14.0, "Align Sweep", MarkerType.DROP));

		addSpatial(timeline, "sw-seq", 2.0, 0.45, 0.28, grid, "Pulse", 0.7f,
			SpatialDispatchMode.SEQUENTIAL, false, 1.2, ImpactAlign.FIRST, PulseMotionStyle.SOFT);
		addSpatial(timeline, "sw-drop", 5.0, 0.55, 0.40, grid, "RhythmDrop", 0.85f,
			SpatialDispatchMode.SEQUENTIAL, false, 1.5, ImpactAlign.FIRST, null);
		addSpatial(timeline, "sw-rev", 10.0, 0.45, 0.28, grid, "Pulse", 0.8f,
			SpatialDispatchMode.SEQUENTIAL, true, 1.2, ImpactAlign.LAST, PulseMotionStyle.PUNCH);
		addSpatial(timeline, "sw-mid", 14.0, 0.45, 0.28, grid, "Pulse", 0.9f,
			SpatialDispatchMode.SEQUENTIAL, false, 1.4, ImpactAlign.MID, PulseMotionStyle.PUNCH);
		addSpatial(timeline, "sw-close", 18.0, 0.50, 0.30, grid, "RhythmDrop", 1.0f,
			SpatialDispatchMode.SEQUENTIAL, false, 1.0, ImpactAlign.FIRST, null);

		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 5.0, 10.0, 14.0, 18.0, duration});
	}

	/** Pack G — multi-radius rings, ~20s: out/in radial, tutti, accent. */
	public static GoldenProjectContext radialResonance() {
		final double duration = 20.0;
		Timeline timeline = baseTimeline("AE34 Radial Resonance", "ae34-radial-resonance", duration, 120.0, AUDIO_RADIAL);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
		addGround(layers, -8, 8, -8, 8);
		String rings = addRings(layers, "ResonanceRings", 0, 64, 0,
			new double[] {2.0, 4.0, 6.0}, new int[] {8, 12, 16},
			Blocks.ORANGE_CONCRETE.getDefaultState());

		timeline.addMarker(new TimelineMarker("expand", 0.0, "Expand", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("converge", 8.0, "Converge", MarkerType.SECTION));
		timeline.addMarker(new TimelineMarker("tutti", 14.0, "Tutti", MarkerType.DROP));

		addSpatial(timeline, "rr-out", 2.0, 0.40, 0.25, rings, "Pulse", 0.75f,
			SpatialDispatchMode.RADIAL, false, 1.2, ImpactAlign.FIRST, PulseMotionStyle.PUNCH);
		addSpatial(timeline, "rr-in", 8.0, 0.40, 0.25, rings, "Pulse", 0.8f,
			SpatialDispatchMode.RADIAL, true, 1.0, ImpactAlign.LAST, PulseMotionStyle.SOFT);
		addSpatial(timeline, "rr-accent", 12.0, 0.35, 0.22, rings, "Pulse", 0.95f,
			SpatialDispatchMode.RADIAL, false, 0.8, ImpactAlign.FIRST, PulseMotionStyle.ELASTIC);
		addSpatial(timeline, "rr-tutti", 15.0, 0.55, 0.0, rings, "Pulse", 1.0f,
			SpatialDispatchMode.ALL, false, -1.0, ImpactAlign.FIRST, PulseMotionStyle.PUNCH);
		addSpatial(timeline, "rr-close", 18.0, 0.45, 0.28, rings, "RhythmDrop", 0.9f,
			SpatialDispatchMode.RADIAL, false, 1.0, ImpactAlign.MID, null);

		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 8.0, 12.0, 15.0, 18.0, duration});
	}

		/** Pack H — 12×8 vertical facade, ~24s: horizontal / mirror / alternate / intensity. */
		public static GoldenProjectContext architecturalField() {
			final double duration = 24.0;
			Timeline timeline = baseTimeline("AE34 Architectural Field", "ae34-architectural-field", duration, 120.0, AUDIO_FIELD);
			BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
			addGround(layers, -1, 13, -1, 3);
			// BB-431: true vertical facade (X×Y at fixed Z), not a flat XZ slab.
			String facade = addVerticalFacade(layers, "Facade", 0, 64, 0, 12, 8, Blocks.STONE_BRICKS.getDefaultState());

			timeline.addMarker(new TimelineMarker("horiz", 0.0, "Horizontal", MarkerType.SECTION));
			timeline.addMarker(new TimelineMarker("mirror", 8.0, "Mirror", MarkerType.SECTION));
			timeline.addMarker(new TimelineMarker("alt", 14.0, "Alternate", MarkerType.SECTION));
			timeline.addMarker(new TimelineMarker("climax", 20.0, "Climax", MarkerType.DROP));

			addSpatial(timeline, "af-seq", 2.0, 0.45, 0.28, facade, "Pulse", 0.7f,
				SpatialDispatchMode.SEQUENTIAL, false, 1.6, ImpactAlign.FIRST, PulseMotionStyle.SOFT, "X");
			addSpatial(timeline, "af-mirror", 8.0, 0.45, 0.28, facade, "Pulse", 0.85f,
				SpatialDispatchMode.MIRROR, false, 1.2, ImpactAlign.MID, PulseMotionStyle.ELASTIC, "X");
			addSpatial(timeline, "af-alt", 14.0, 0.50, 0.35, facade, "RhythmDrop", 0.9f,
				SpatialDispatchMode.ALTERNATE, false, 1.0, ImpactAlign.FIRST, null, "X");
			addSpatialLegacy(timeline, "af-spiral", 18.0, 0.55, facade, "SpiralLift", 0.8f,
				SpatialDispatchMode.SPIRAL, false, 1.4, ImpactAlign.FIRST);
			addSpatial(timeline, "af-climax", 21.0, 0.55, 0.0, facade, "Pulse", 1.0f,
				SpatialDispatchMode.ALL, false, -1.0, ImpactAlign.FIRST, PulseMotionStyle.PUNCH, null);

			return new GoldenProjectContext(timeline, layers, new double[] {0.0, 8.0, 14.0, 18.0, 21.0, duration});
		}

		/** Pack I — 5×5 center + 8 pillars, ~30s: build/develop/climax/release + camera/VFX. */
		public static GoldenProjectContext spatialSymphony() {
			final double duration = 30.0;
			Timeline timeline = baseTimeline("AE34 Spatial Symphony", "ae34-spatial-symphony", duration, 120.0, AUDIO_SYMPHONY);
			BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());
			addGround(layers, -6, 10, -6, 10);
			String center = addGrid(layers, "CenterPad", 2, 64, 2, 5, 5, Blocks.CYAN_CONCRETE.getDefaultState());
			List<String> pillars = new ArrayList<>();
			int[][] pillarXZ = {
				{-4, -4}, {8, -4}, {-4, 8}, {8, 8},
				{-4, 2}, {8, 2}, {2, -4}, {2, 8}
			};
			for (int i = 0; i < pillarXZ.length; i++) {
				pillars.add(addPillar(layers, "Pillar_" + i, pillarXZ[i][0], 64, pillarXZ[i][1], 4,
					Blocks.PURPLE_CONCRETE.getDefaultState()));
			}

			timeline.addMarker(new TimelineMarker("build", 0.0, "Build", MarkerType.SECTION));
			timeline.addMarker(new TimelineMarker("develop", 8.0, "Develop", MarkerType.SECTION));
			timeline.addMarker(new TimelineMarker("climax", 16.0, "Climax", MarkerType.DROP));
			timeline.addMarker(new TimelineMarker("release", 22.0, "Release", MarkerType.SECTION));
			timeline.addMarker(new TimelineMarker("rest", 26.0, "Rest", MarkerType.SECTION));

			addSpatial(timeline, "ss-build", 2.0, 0.45, 0.28, center, "Pulse", 0.65f,
				SpatialDispatchMode.RADIAL, false, 1.4, ImpactAlign.FIRST, PulseMotionStyle.SOFT, null);
			for (int i = 0; i < pillars.size(); i++) {
				// BB-431: Y-axis SEQUENTIAL so blocks along a pillar stagger vertically.
				addSpatial(timeline, "ss-dev-" + i, 8.0 + i * 0.35, 0.40, 0.25, pillars.get(i), "Pulse", 0.75f,
					SpatialDispatchMode.SEQUENTIAL, false, 0.6, ImpactAlign.FIRST, PulseMotionStyle.PUNCH, "Y");
			}
			addSpatial(timeline, "ss-climax-c", 16.0, 0.55, 0.0, center, "Pulse", 1.0f,
				SpatialDispatchMode.ALL, false, -1.0, ImpactAlign.FIRST, PulseMotionStyle.PUNCH, null);
			addSpatial(timeline, "ss-climax-p", 16.5, 0.50, 0.30, pillars.get(0), "RhythmDrop", 1.0f,
				SpatialDispatchMode.SEQUENTIAL, false, 0.8, ImpactAlign.MID, null, "Y");
			addSpatial(timeline, "ss-release", 22.0, 0.45, 0.28, center, "Pulse", 0.7f,
				SpatialDispatchMode.RADIAL, true, 1.0, ImpactAlign.LAST, PulseMotionStyle.SOFT, null);
		// REST 26–30: intentionally blank

		CameraTrackFactory.addDollySegment(timeline, 0.0, 8.0, 2.0, 72.0, 16.0, 180.0, 10.0);
		CameraTrackFactory.addOrbitSegment(timeline, 8.0, 8.0, 4.0, 66.0, 4.0, 14.0, 5.0, 0.0, 140.0);
		CameraTrackFactory.addCraneSegment(timeline, 16.0, 8.0, 4.0, 70.0, 8.0, -15.0, -10.0, 5.0);

		var globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		var globalClip = TimelineOperations.addClip(globalTrack, 0.0, duration);
		TimelineOperations.addEvent(globalClip, 16.0, EventType.GLOBAL, Map.of(
			"type", "screen-flash", "name", "Symphony Flash", "durationSeconds", 0.35,
			"r", 1.0, "g", 1.0, "b", 1.0, "intensity", 0.9));
		TimelineOperations.addEvent(globalClip, 22.0, EventType.GLOBAL, Map.of(
			"type", "screen_tint", "name", "Release Tint", "intensity", 0.25,
			"r", 0.2, "g", 0.4, "b", 0.85, "durationSeconds", 3.0));

		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 8.0, 16.0, 22.0, 26.0, duration});
	}

	public static List<Map.Entry<String, GoldenProjectContext>> all() {
		return List.of(
			Map.entry("AE34-Spatial-Wave", spatialWave()),
			Map.entry("AE34-Radial-Resonance", radialResonance()),
			Map.entry("AE34-Architectural-Field", architecturalField()),
			Map.entry("AE34-Spatial-Symphony", spatialSymphony())
		);
	}

	public static String oscStem(String packDir) {
		return switch (packDir) {
			case "AE34-Spatial-Wave" -> "spatial-wave";
			case "AE34-Radial-Resonance" -> "radial-resonance";
			case "AE34-Architectural-Field" -> "architectural-field";
			case "AE34-Spatial-Symphony" -> "spatial-symphony";
			default -> packDir.toLowerCase().replace('_', '-');
		};
	}

	/** Prefer AE14 wav asset mapped per pack (portable audio reuse). */
	public static String ae14AudioStem(String packDir) {
		return switch (packDir) {
			case "AE34-Spatial-Wave", "AE34-Spatial-Symphony" -> "pulse";
			case "AE34-Radial-Resonance" -> "gravity";
			case "AE34-Architectural-Field" -> "rhythm-dialogue";
			default -> "pulse";
		};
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
		timeline.setMetadata("ae34SpatialReference", true);
		com.beatblock.timeline.rendering.TimelineAudioBindingSupport.ensureLegacyRootAudioClip(
			timeline, null, audioPath, false);
		return timeline;
	}

	private static void addSpatial(
		Timeline timeline,
		String id,
		double impactTime,
		double motion,
		double anticipation,
		String target,
		String animation,
		float energy,
		SpatialDispatchMode mode,
		boolean reverse,
		double span,
		ImpactAlign align,
		PulseMotionStyle pulseStyle
	) {
		addSpatial(timeline, id, impactTime, motion, anticipation, target, animation, energy,
			mode, reverse, span, align, pulseStyle, null);
	}

	private static void addSpatial(
		Timeline timeline,
		String id,
		double impactTime,
		double motion,
		double anticipation,
		String target,
		String animation,
		float energy,
		SpatialDispatchMode mode,
		boolean reverse,
		double span,
		ImpactAlign align,
		PulseMotionStyle pulseStyle,
		@Nullable String spatialAxis
	) {
		double start = Math.max(0.0, impactTime - anticipation);
		Map<String, Object> base = spatialBase(animation, motion, target, energy, mode, reverse, span, align, pulseStyle);
		if (spatialAxis != null && !spatialAxis.isBlank()) {
			base.put("spatialAxis", spatialAxis.trim().toUpperCase());
		}
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(base, animation, motion, anticipation);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent(id, start, motion, animation, target, energy, params)
		);
	}

	/** SpiralLift / non-Pulse-Drop: LEGACY_START only (AE.1.1 musical gate). */
	private static void addSpatialLegacy(
		Timeline timeline,
		String id,
		double start,
		double motion,
		String target,
		String animation,
		float energy,
		SpatialDispatchMode mode,
		boolean reverse,
		double span,
		ImpactAlign align
	) {
		Map<String, Object> params = spatialBase(animation, motion, target, energy, mode, reverse, span, align, null);
		timeline.addAnimationEvent(
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			new TimelineAnimationEvent(id, start, motion, animation, target, energy, params)
		);
	}

	private static Map<String, Object> spatialBase(
		String animation,
		double motion,
		String target,
		float energy,
		SpatialDispatchMode mode,
		boolean reverse,
		double span,
		ImpactAlign align,
		PulseMotionStyle pulseStyle
	) {
		Map<String, Object> base = new HashMap<>();
		base.put("animationType", animation);
		base.put("durationSeconds", motion);
		base.put("targetObject", target);
		base.put("energy", energy);
		base.put("actionMode", TimelineAnimationActionMode.ANIMATE.name());
		base.put("dispatchModel", "BURST");
		SpatialParams spatial = new SpatialParams(false, mode, -1.0, reverse, span, align);
		spatial.writeInto(base);
		if (reverse) {
			base.put("spatialReverse", true);
		}
		if (pulseStyle != null) {
			base.put(PulseMotionStyle.KEY, pulseStyle.name());
		}
		return base;
	}

	private static void addGround(BuildLayerManager layers, int x0, int x1, int z0, int z1) {
		List<BlockPos> groundBlocks = new ArrayList<>();
		for (int x = x0; x <= x1; x++) {
			for (int z = z0; z <= z1; z++) {
				groundBlocks.add(new BlockPos(x, 63, z));
			}
		}
		RuntimeStageObject ground = StageObjectSystem.fromBlocks("Ground", "Ground", groundBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-ground", "Ground", ground, LayerVisibilityState.FREE_VISIBLE,
			captured(groundBlocks, Blocks.GRAY_CONCRETE.getDefaultState()), null));
	}

		private static String addGrid(
			BuildLayerManager layers,
			String id,
			int x0,
			int y,
			int z0,
			int cols,
			int rows,
			BlockState state
		) {
			List<BlockPos> blocks = new ArrayList<>(cols * rows);
			for (int x = 0; x < cols; x++) {
				for (int z = 0; z < rows; z++) {
					blocks.add(new BlockPos(x0 + x, y, z0 + z));
				}
			}
			RuntimeStageObject obj = StageObjectSystem.fromBlocks(
				id, id, blocks, GroupSpec.fromSelectionSnapshot(blocks, GroupSortingStrategy.SEQUENTIAL, 0.05));
			layers.registerRestored(new BuildLayer(
				"layer-" + id, id, obj, LayerVisibilityState.FREE_VISIBLE,
				captured(blocks, state), null));
			return id;
		}

		/** Vertical X×height facade at fixed Z (BB-431 Architectural Field). */
		private static String addVerticalFacade(
			BuildLayerManager layers,
			String id,
			int x0,
			int y0,
			int z,
			int cols,
			int height,
			BlockState state
		) {
			List<BlockPos> blocks = new ArrayList<>(cols * height);
			for (int x = 0; x < cols; x++) {
				for (int y = 0; y < height; y++) {
					blocks.add(new BlockPos(x0 + x, y0 + y, z));
				}
			}
			RuntimeStageObject obj = StageObjectSystem.fromBlocks(
				id, id, blocks, GroupSpec.fromSelectionSnapshot(blocks, GroupSortingStrategy.SEQUENTIAL, 0.05));
			layers.registerRestored(new BuildLayer(
				"layer-" + id, id, obj, LayerVisibilityState.FREE_VISIBLE,
				captured(blocks, state), null));
			return id;
		}

	private static String addRings(
		BuildLayerManager layers,
		String id,
		int cx,
		int y,
		int cz,
		double[] radii,
		int[] counts,
		BlockState state
	) {
		List<BlockPos> blocks = new ArrayList<>();
		for (int r = 0; r < radii.length; r++) {
			int n = counts[r];
			double radius = radii[r];
			for (int i = 0; i < n; i++) {
				double a = (Math.PI * 2.0 * i) / n;
				int x = cx + (int) Math.round(Math.cos(a) * radius);
				int z = cz + (int) Math.round(Math.sin(a) * radius);
				blocks.add(new BlockPos(x, y, z));
			}
		}
		RuntimeStageObject obj = StageObjectSystem.fromBlocks(
			id, id, blocks, GroupSpec.fromSelectionSnapshot(blocks, GroupSortingStrategy.RADIAL, 0.04));
		layers.registerRestored(new BuildLayer(
			"layer-" + id, id, obj, LayerVisibilityState.FREE_VISIBLE,
			captured(blocks, state), null));
		return id;
	}

	private static String addPillar(
		BuildLayerManager layers, String id, int x, int baseY, int z, int height, BlockState state
	) {
		List<BlockPos> blocks = new ArrayList<>(height);
		for (int i = 0; i < height; i++) {
			blocks.add(new BlockPos(x, baseY + i, z));
		}
		RuntimeStageObject obj = StageObjectSystem.fromBlocks(
			id, id, blocks, GroupSpec.fromSelectionSnapshot(blocks, GroupSortingStrategy.SEQUENTIAL, 0.03));
		layers.registerRestored(new BuildLayer(
			"layer-" + id, id, obj, LayerVisibilityState.FREE_VISIBLE,
			captured(blocks, state), null));
		return id;
	}

	private static Map<BlockPos, BlockState> captured(List<BlockPos> blocks, BlockState state) {
		Map<BlockPos, BlockState> map = new HashMap<>(blocks.size());
		for (BlockPos pos : blocks) {
			map.put(pos, state);
		}
		return map;
	}
}
