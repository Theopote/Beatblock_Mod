package com.beatblock.timeline.project.golden;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.ChoreographyTimingSnap;
import com.beatblock.automap.choreography.ChoreographyVfx;
import com.beatblock.automap.choreography.DensityCurve;
import com.beatblock.automap.choreography.MotifAxis;
import com.beatblock.automap.choreography.SpatialMotifId;
import com.beatblock.automap.choreography.SpatialMotifPhrase;
import com.beatblock.automap.choreography.grammar.ChoreographyPhrase;
import com.beatblock.automap.choreography.grammar.IntensityEnvelope;
import com.beatblock.automap.choreography.grammar.MotionPresetSpec;
import com.beatblock.automap.choreography.grammar.SpatialPatternSpec;
import com.beatblock.automap.choreography.grammar.TargetSet;
import com.beatblock.automap.choreography.grammar.TimingPatternSpec;
import com.beatblock.automap.choreography.grammar.TriggerSpec;
import com.beatblock.automap.choreography.grammar.VariationSpec;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.MarkerType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineMarker;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.layer.BuildLayerTrackSupport;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AE.0 artistic showcase fixtures (Binary / Genesis / Resonance).
 * Uses existing Golden / Showcase production paths only.
 */
public final class Ae0ShowcaseFixtures {

	/** Persisted audioPath embeds SYNTHETIC (OscProjectStore does not round-trip arbitrary metadata). */
	public static final String AUDIO_S01 = "synthetic://ae0/s01.wav";
	public static final String AUDIO_S02 = "synthetic://ae0/s02.wav";
	public static final String AUDIO_S03 = "synthetic://ae0/s03.wav";
	public static final String AUDIO_KIND_SYNTHETIC = "SYNTHETIC";

	private Ae0ShowcaseFixtures() {}

	/**
	 * S01 Binary — minimal geometry, precise rhythm. 32s @ 120 BPM.
	 * <p>
	 * Motif targets stay ≤ {@link com.beatblock.automap.choreography.ChoreographyBudget}
	 * peak {@code maxConcurrentStageObjects} (8 at density 1.0); larger sets are dropped entirely.
	 */
	public static GoldenProjectContext binary() {
		final double duration = 32.0;
		final double bpm = 120.0;
		final double beat = 60.0 / bpm;
		Timeline timeline = baseTimeline("AE0 S01 Binary", "ae0-s01-binary", duration, bpm, AUDIO_S01);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		List<BlockPos> groundBlocks = new ArrayList<>();
		for (int x = -4; x <= 4; x++) {
			for (int z = -4; z <= 4; z++) {
				groundBlocks.add(new BlockPos(x, 63, z));
			}
		}
		RuntimeStageObject ground = StageObjectSystem.fromBlocks("Ground", "Ground", groundBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-ground", "Ground", ground, LayerVisibilityState.FREE_VISIBLE,
			captured(groundBlocks, Blocks.BLACK_CONCRETE.getDefaultState()), null));

		// Visual filler matrix as ONE StageObject (not motif-targeted) so the stage still reads 9×9.
		List<BlockPos> matrixBlocks = new ArrayList<>();
		for (int x = -4; x <= 4; x++) {
			for (int z = -4; z <= 4; z++) {
				if (z == 0 && x >= -4 && x <= 3) continue; // leave motif row empty
				matrixBlocks.add(new BlockPos(x, 64, z));
			}
		}
		RuntimeStageObject matrixVisual = StageObjectSystem.fromBlocks("Matrix", "Matrix", matrixBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-matrix", "Matrix", matrixVisual, LayerVisibilityState.FREE_VISIBLE,
			captured(matrixBlocks, Blocks.WHITE_CONCRETE.getDefaultState()), null));

		// ≤8 motif-addressable cubes on the center row (budget peak maxConcurrentStageObjects = 8).
		List<String> cubeIds = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			int x = -4 + i;
			String id = "Cube_" + i;
			cubeIds.add(id);
			List<BlockPos> cubeBlocks = List.of(new BlockPos(x, 64, 0));
			RuntimeStageObject cube = StageObjectSystem.fromBlocks(id, id, cubeBlocks);
			layers.registerRestored(new BuildLayer(
				"layer-" + id.toLowerCase(), id, cube, LayerVisibilityState.FREE_VISIBLE,
				captured(cubeBlocks, Blocks.WHITE_CONCRETE.getDefaultState()), null));
		}
		List<BlockPos> accentBlocks = List.of(new BlockPos(0, 65, 0), new BlockPos(0, 66, 0));
		RuntimeStageObject accent = StageObjectSystem.fromBlocks("Accent", "Accent", accentBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-accent", "Accent", accent, LayerVisibilityState.FREE_VISIBLE,
			captured(accentBlocks, Blocks.YELLOW_CONCRETE.getDefaultState()), null));

		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0, 6, SectionType.INTRO, "Intro"),
			new ChoreographyPlan.SectionPlan(6, 16, SectionType.VERSE, "Development"),
			new ChoreographyPlan.SectionPlan(16, 22, SectionType.BUILD, "Anticipation"),
			new ChoreographyPlan.SectionPlan(22, 28, SectionType.DROP, "Climax"),
			new ChoreographyPlan.SectionPlan(28, 32, SectionType.OUTRO, "Resolution")
		);
		addSectionMarkers(timeline, sections);

		List<Double> beatTimes = beatGrid(duration, beat);
		for (double t : beatTimes) {
			if (t >= duration) break;
			float energy = t >= 22.0 ? 0.95f : (t >= 16.0 ? 0.35f : (t >= 6.0 ? 0.7f : 0.45f));
			timeline.addFeatureEvent("kick", new FeatureEvent(t, energy));
		}

		TargetSet row = TargetSet.of(cubeIds.toArray(String[]::new));
		TargetSet halfA = TargetSet.of(cubeIds.subList(0, 4).toArray(String[]::new));
		TargetSet halfB = TargetSet.of(cubeIds.subList(4, 8).toArray(String[]::new));
		TargetSet accentSet = TargetSet.of("Accent");

		List<ChoreographyPlan.StageRoleAssignment> roles = List.of(
			new ChoreographyPlan.StageRoleAssignment("low", cubeIds.get(0)),
			new ChoreographyPlan.StageRoleAssignment("mid", "Accent"),
			new ChoreographyPlan.StageRoleAssignment("high", cubeIds.get(7))
		);

		List<ChoreographyPlan.MotionPhrase> accents = List.of(
			new ChoreographyPlan.MotionPhrase(2.0, "kick", "low", 0.4f, "pulse", 0.35, true, 2f, 0.25, 0),
			new ChoreographyPlan.MotionPhrase(8.0, "kick", "mid", 0.5f, "pulse", 0.35, true, 2f, 0.2, 1),
			new ChoreographyPlan.MotionPhrase(18.0, "kick", "mid", 0.3f, "pulse", 0.3, true, 1.5f, 0.35, 2),
			new ChoreographyPlan.MotionPhrase(24.0, "kick", "high", 0.95f, "bounce", 0.5, true, 4f, 0.15, 3)
		);

		List<SpatialMotifPhrase> spatial = List.of(
			new SpatialMotifPhrase(4.0, SpatialMotifId.CASCADE, cubeIds, MotifAxis.X, 0.06, "pulse", 0.55f, 0.4, 0),
			new SpatialMotifPhrase(10.0, SpatialMotifId.WAVE, cubeIds, MotifAxis.X, 0.05, "bounce", 0.7f, 0.45, 1),
			new SpatialMotifPhrase(14.0, SpatialMotifId.ALTERNATE, cubeIds, MotifAxis.X, 0.04, "pulse", 0.65f, 0.4, 1),
			new SpatialMotifPhrase(24.0, SpatialMotifId.CASCADE, cubeIds, MotifAxis.X, 0.03, "bounce", 0.95f, 0.55, 3)
		);

		List<ChoreographyPhrase> grammar = new ArrayList<>();
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(4),
			halfA,
			SpatialPatternSpec.of(SpatialMotifId.ALTERNATE, MotifAxis.X),
			MotionPresetSpec.bounce(),
			TimingPatternSpec.stagger(0.05),
			IntensityEnvelope.flat(0.7f),
			VariationSpec.none(),
			1
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(4),
			halfB,
			SpatialPatternSpec.of(SpatialMotifId.WAVE, MotifAxis.X),
			new MotionPresetSpec("pulse", 0.4, true, 2.5f),
			TimingPatternSpec.stagger(0.04),
			IntensityEnvelope.crescendo(0.5f, 0.9f),
			VariationSpec.none(),
			1
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(8),
			accentSet,
			SpatialPatternSpec.of(SpatialMotifId.CASCADE, MotifAxis.X),
			new MotionPresetSpec("pulse", 0.35, true, 2f),
			new TimingPatternSpec.Simultaneous(),
			IntensityEnvelope.flat(0.4f),
			VariationSpec.none(),
			2
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(2),
			row,
			SpatialPatternSpec.of(SpatialMotifId.CASCADE, MotifAxis.X),
			new MotionPresetSpec("bounce", 0.55, true, 4f),
			TimingPatternSpec.stagger(0.03),
			IntensityEnvelope.flat(0.95f),
			VariationSpec.none(),
			3
		));

		List<ChoreographyPlan.CameraPhrase> cameras = List.of(
			new ChoreographyPlan.CameraPhrase(
				0.0, "WIDE", 0, "STAGE_OBJECT", "Accent", duration,
				"WIDE", "STATIC", "SMOOTH", true, ChoreographyTimingSnap.BAR, "CUT")
		);

		DensityCurve density = DensityCurve.ofPoints(List.of(
			new DensityCurve.Point(0, 0.35),
			new DensityCurve.Point(6, 0.70),
			new DensityCurve.Point(16, 0.25),
			new DensityCurve.Point(22, 1.00),
			new DensityCurve.Point(28, 0.35),
			new DensityCurve.Point(32, 0.25)
		));

		ChoreographyPlan plan = new ChoreographyPlan(
			sections, roles, accents, cameras, List.of(), density, List.of(),
			new ChoreographyPlan.MusicalStructure(List.of(), List.of(), List.of(), beatTimes),
			spatial, List.copyOf(grammar)
		);
		persistAndCompile(timeline, layers, plan);
		addManualAccent(timeline, "manual-s01-pulse", 12.0, "Accent");
		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 6.0, 16.0, 22.0, 28.0, 32.0});
	}

	/** S02 Genesis — architecture grows into a city. 64s @ 110 BPM. */
	public static GoldenProjectContext genesis() {
		final double duration = 64.0;
		final double bpm = 110.0;
		final double beat = 60.0 / bpm;
		Timeline timeline = baseTimeline("AE0 S02 Genesis", "ae0-s02-genesis", duration, bpm, AUDIO_S02);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		List<BlockPos> roadBlocks = new ArrayList<>();
		for (int x = -12; x <= 12; x++) {
			roadBlocks.add(new BlockPos(x, 63, 0));
		}
		for (int z = -12; z <= 12; z++) {
			if (z == 0) continue; // center already added on the X axis
			roadBlocks.add(new BlockPos(0, 63, z));
		}
		RuntimeStageObject roads = StageObjectSystem.fromBlocks("Roads", "Roads", roadBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-roads", "Roads / Ground", roads, LayerVisibilityState.FREE_HIDDEN,
			captured(roadBlocks, Blocks.GRAY_CONCRETE.getDefaultState()), null));

		List<BlockPos> heroStructBlocks = column(0, 64, 0, 8);
		RuntimeStageObject heroStruct = StageObjectSystem.fromBlocks(
			"Hero_Structure", "Hero Structure", heroStructBlocks);
		List<BlockPos> heroFacadeBlocks = List.of(
			new BlockPos(-1, 68, -1), new BlockPos(1, 68, -1),
			new BlockPos(-1, 68, 1), new BlockPos(1, 68, 1),
			new BlockPos(0, 72, 0)
		);
		RuntimeStageObject heroFacade = StageObjectSystem.fromBlocks(
			"Hero_Facade", "Hero Facade", heroFacadeBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-hero-structure", "Hero Structure", heroStruct, LayerVisibilityState.FREE_HIDDEN,
			captured(heroStructBlocks, Blocks.STONE_BRICKS.getDefaultState()), null));
		layers.registerRestored(new BuildLayer(
			"layer-hero-facade", "Hero Facade", heroFacade, LayerVisibilityState.FREE_HIDDEN,
			captured(heroFacadeBlocks, Blocks.QUARTZ_BLOCK.getDefaultState()), null));

		String[] supportIds = new String[6];
		int[][] offsets = {{-8, -8}, {-8, 8}, {8, -8}, {8, 8}, {-10, 0}, {10, 0}};
		for (int i = 0; i < supportIds.length; i++) {
			String id = "Support_" + (char) ('A' + i);
			supportIds[i] = id;
			int sx = offsets[i][0];
			int sz = offsets[i][1];
			List<BlockPos> supportBlocks = column(sx, 64, sz, 5);
			RuntimeStageObject support = StageObjectSystem.fromBlocks(id, id, supportBlocks);
			layers.registerRestored(new BuildLayer(
				"layer-" + id.toLowerCase(), id + " Structure", support,
				LayerVisibilityState.FREE_HIDDEN,
				captured(supportBlocks, Blocks.SMOOTH_STONE.getDefaultState()), null));
		}

		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0, 12, SectionType.INTRO, "Awakening"),
			new ChoreographyPlan.SectionPlan(12, 28, SectionType.VERSE, "Foundation"),
			new ChoreographyPlan.SectionPlan(28, 48, SectionType.BUILD, "Ascension"),
			new ChoreographyPlan.SectionPlan(48, 64, SectionType.DROP, "Genesis")
		);
		addSectionMarkers(timeline, sections);

		List<Double> beatTimes = beatGrid(duration, beat);
		for (double t : beatTimes) {
			if (t >= duration) break;
			float energy = t >= 48.0 ? 0.95f : (t >= 28.0 ? 0.75f : (t >= 12.0 ? 0.55f : 0.35f));
			timeline.addFeatureEvent("kick", new FeatureEvent(t, energy));
		}

		// Reveal sequencing via BUILD clips (manual architectural order).
		bindBuildClip(timeline, layers, "layer-roads", "Roads", "clip-roads", "evt-roads", 2.0, 12.0);
		bindBuildClip(timeline, layers, "layer-hero-structure", "Hero_Structure",
			"clip-hero-struct", "evt-hero-struct", 12.0, 28.0);
		for (int i = 0; i < supportIds.length; i++) {
			double start = 14.0 + i * 2.0;
			bindBuildClip(timeline, layers,
				"layer-" + supportIds[i].toLowerCase(), supportIds[i],
				"clip-" + supportIds[i].toLowerCase(), "evt-" + supportIds[i].toLowerCase(),
				start, Math.min(duration, start + 10.0));
		}
		bindBuildClip(timeline, layers, "layer-hero-facade", "Hero_Facade",
			"clip-hero-facade", "evt-hero-facade", 36.0, 52.0);

		TargetSet supports = TargetSet.of(supportIds);
		TargetSet hero = TargetSet.of("Hero_Structure", "Hero_Facade");

		List<ChoreographyPlan.StageRoleAssignment> roles = List.of(
			new ChoreographyPlan.StageRoleAssignment("low", "Roads"),
			new ChoreographyPlan.StageRoleAssignment("mid", supportIds[0]),
			new ChoreographyPlan.StageRoleAssignment("high", "Hero_Structure")
		);

		List<ChoreographyPlan.MotionPhrase> accents = List.of(
			new ChoreographyPlan.MotionPhrase(8.0, "kick", "low", 0.4f, "pulse", 0.4, true, 2f, 0.3, 0),
			new ChoreographyPlan.MotionPhrase(20.0, "kick", "mid", 0.55f, "pulse", 0.4, true, 2.5f, 0.25, 1),
			new ChoreographyPlan.MotionPhrase(40.0, "kick", "high", 0.7f, "bounce", 0.5, true, 3f, 0.2, 2),
			new ChoreographyPlan.MotionPhrase(52.0, "kick", "high", 0.95f, "bounce", 0.6, true, 4f, 0.15, 3)
		);

		List<ChoreographyPhrase> grammar = new ArrayList<>();
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(4),
			supports,
			SpatialPatternSpec.of(SpatialMotifId.CASCADE, MotifAxis.X),
			MotionPresetSpec.bounce(),
			TimingPatternSpec.stagger(0.08),
			IntensityEnvelope.flat(0.65f),
			VariationSpec.none(),
			1
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(4),
			supports,
			SpatialPatternSpec.of(SpatialMotifId.WAVE, MotifAxis.Z),
			new MotionPresetSpec("pulse", 0.45, true, 3f),
			TimingPatternSpec.stagger(0.06),
			IntensityEnvelope.crescendo(0.5f, 0.9f),
			VariationSpec.none(),
			2
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(2),
			hero,
			SpatialPatternSpec.of(SpatialMotifId.CASCADE, MotifAxis.X),
			new MotionPresetSpec("bounce", 0.55, true, 4f),
			new TimingPatternSpec.Simultaneous(),
			IntensityEnvelope.flat(0.9f),
			VariationSpec.none(),
			3
		));

		List<ChoreographyPlan.CameraPhrase> cameras = List.of(
			new ChoreographyPlan.CameraPhrase(
				0.0, "WIDE", 0, "STAGE_OBJECT", "Hero_Structure", 12.0,
				"WIDE", "STATIC", "SMOOTH", true, ChoreographyTimingSnap.BAR, "CUT"),
			new ChoreographyPlan.CameraPhrase(
				12.0, "ORBIT", 1, "STAGE_OBJECT", "Hero_Structure", 16.0,
				"MEDIUM", "ORBIT", "SMOOTH", true, ChoreographyTimingSnap.BAR, "SMOOTH_MOVE"),
			new ChoreographyPlan.CameraPhrase(
				28.0, "PUSH", 2, "STAGE_OBJECT", "Hero_Structure", 20.0,
				"CLOSE", "DOLLY_IN", "EASE_OUT", true, ChoreographyTimingSnap.BEAT, "CUT"),
			new ChoreographyPlan.CameraPhrase(
				48.0, "HERO", 3, "STAGE_OBJECT", "Hero_Structure", 16.0,
				"WIDE", "ORBIT", "SMOOTH", true, ChoreographyTimingSnap.BAR, "DISSOLVE")
		);

		List<ChoreographyVfx> vfx = List.of(
			new ChoreographyVfx.ScreenTint(48.5, "Genesis Tint", 0.25, 0.55f, 0.7f, 1f, 6.0, 3),
			new ChoreographyVfx.ParticleBurst(
				50.0, "Genesis Spark", "minecraft:firework",
				com.beatblock.automap.camera.CameraSubject.stageObject("Hero_Facade"),
				20, 0.7, 0.05, 3)
		);

		DensityCurve density = DensityCurve.ofPoints(List.of(
			new DensityCurve.Point(0, 0.15),
			new DensityCurve.Point(12, 0.40),
			new DensityCurve.Point(28, 0.70),
			new DensityCurve.Point(48, 1.00),
			new DensityCurve.Point(64, 0.55)
		));

		ChoreographyPlan plan = new ChoreographyPlan(
			sections, roles, accents, cameras, vfx, density, List.of(),
			new ChoreographyPlan.MusicalStructure(List.of(), List.of(), List.of(), beatTimes),
			List.of(), List.copyOf(grammar)
		);
		persistAndCompile(timeline, layers, plan);
		addManualAccent(timeline, "manual-s02-hero", 30.0, "Hero_Structure");
		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 12.0, 28.0, 48.0, 64.0});
	}

	/**
	 * S03 Resonance — visible musical wave through space. 48s @ 128 BPM.
	 * Motif participants capped at 8 (peak {@code maxConcurrentStageObjects}).
	 */
	public static GoldenProjectContext resonance() {
		final double duration = 48.0;
		final double bpm = 128.0;
		final double beat = 60.0 / bpm;
		Timeline timeline = baseTimeline("AE0 S03 Resonance", "ae0-s03-resonance", duration, bpm, AUDIO_S03);
		BuildLayerManager layers = new BuildLayerManager(new StageObjectSystem());

		// Background field as a single StageObject (visual only).
		List<BlockPos> fieldBlocks = new ArrayList<>();
		for (int x = -6; x <= 6; x += 2) {
			for (int z = -4; z <= 4; z += 2) {
				if (z == 0 && x >= -4 && x <= 3) continue;
				fieldBlocks.addAll(column(x, 64, z, 3));
			}
		}
		RuntimeStageObject field = StageObjectSystem.fromBlocks("Field", "Field", fieldBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-field", "Field", field, LayerVisibilityState.FREE_VISIBLE,
			captured(fieldBlocks, Blocks.QUARTZ_BLOCK.getDefaultState()), null));

		List<String> pillarIds = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			int x = -4 + i;
			String id = "Pillar_" + i;
			pillarIds.add(id);
			List<BlockPos> pillarBlocks = column(x, 64, 0, 4);
			RuntimeStageObject pillar = StageObjectSystem.fromBlocks(id, id, pillarBlocks);
			layers.registerRestored(new BuildLayer(
				"layer-" + id.toLowerCase(), id, pillar, LayerVisibilityState.FREE_VISIBLE,
				captured(pillarBlocks, Blocks.LIGHT_GRAY_CONCRETE.getDefaultState()), null));
		}
		List<BlockPos> sourceBlocks = List.of(new BlockPos(-5, 65, 0), new BlockPos(-5, 66, 0));
		RuntimeStageObject source = StageObjectSystem.fromBlocks("WaveSource", "Wave Source", sourceBlocks);
		layers.registerRestored(new BuildLayer(
			"layer-wavesource", "Wave Source", source, LayerVisibilityState.FREE_VISIBLE,
			captured(sourceBlocks, Blocks.CYAN_CONCRETE.getDefaultState()), null));

		List<ChoreographyPlan.SectionPlan> sections = List.of(
			new ChoreographyPlan.SectionPlan(0, 8, SectionType.INTRO, "Seed"),
			new ChoreographyPlan.SectionPlan(8, 24, SectionType.VERSE, "Propagation"),
			new ChoreographyPlan.SectionPlan(24, 36, SectionType.CHORUS, "Interference"),
			new ChoreographyPlan.SectionPlan(36, 48, SectionType.OUTRO, "Decay")
		);
		addSectionMarkers(timeline, sections);

		List<Double> beatTimes = beatGrid(duration, beat);
		for (double t : beatTimes) {
			if (t >= duration) break;
			float energy = t >= 24.0 && t < 36.0 ? 0.9f : 0.55f;
			timeline.addFeatureEvent("kick", new FeatureEvent(t, energy));
		}

		TargetSet pillars = TargetSet.of(pillarIds.toArray(String[]::new));
		TargetSet near = TargetSet.of(pillarIds.subList(0, 4).toArray(String[]::new));
		TargetSet far = TargetSet.of(pillarIds.subList(4, 8).toArray(String[]::new));

		List<ChoreographyPlan.StageRoleAssignment> roles = List.of(
			new ChoreographyPlan.StageRoleAssignment("low", "WaveSource"),
			new ChoreographyPlan.StageRoleAssignment("mid", pillarIds.get(3)),
			new ChoreographyPlan.StageRoleAssignment("high", pillarIds.get(0))
		);

		List<ChoreographyPlan.MotionPhrase> accents = List.of(
			new ChoreographyPlan.MotionPhrase(2.0, "kick", "low", 0.5f, "pulse", 0.4, true, 2f, 0.25, 0),
			new ChoreographyPlan.MotionPhrase(12.0, "kick", "mid", 0.6f, "pulse", 0.4, true, 2.5f, 0.2, 1),
			new ChoreographyPlan.MotionPhrase(28.0, "kick", "high", 0.85f, "bounce", 0.5, true, 3.5f, 0.15, 2)
		);

		List<SpatialMotifPhrase> spatial = List.of(
			new SpatialMotifPhrase(4.0, SpatialMotifId.RIPPLE, pillarIds, MotifAxis.RADIAL,
				0.08, "pulse", 0.6f, 0.5, 0),
			new SpatialMotifPhrase(10.0, SpatialMotifId.WAVE, pillarIds, MotifAxis.X,
				0.06, "bounce", 0.7f, 0.55, 1),
			new SpatialMotifPhrase(18.0, SpatialMotifId.SWEEP, pillarIds, MotifAxis.X,
				0.07, "pulse", 0.75f, 0.5, 1),
			new SpatialMotifPhrase(26.0, SpatialMotifId.CASCADE, pillarIds, MotifAxis.X,
				0.05, "bounce", 0.9f, 0.6, 2),
			new SpatialMotifPhrase(38.0, SpatialMotifId.RIPPLE, pillarIds, MotifAxis.RADIAL,
				0.10, "pulse", 0.45f, 0.5, 3)
		);

		List<ChoreographyPhrase> grammar = new ArrayList<>();
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(4),
			near,
			SpatialPatternSpec.of(SpatialMotifId.WAVE, MotifAxis.X),
			MotionPresetSpec.bounce(),
			TimingPatternSpec.stagger(0.06),
			IntensityEnvelope.crescendo(0.55f, 0.95f),
			VariationSpec.none(),
			1
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(4),
			far,
			SpatialPatternSpec.of(SpatialMotifId.SWEEP, MotifAxis.X),
			new MotionPresetSpec("pulse", 0.45, true, 3f),
			TimingPatternSpec.stagger(0.05),
			IntensityEnvelope.flat(0.85f),
			VariationSpec.none(),
			2
		));
		grammar.add(new ChoreographyPhrase(
			new TriggerSpec.EveryNBeats(8),
			pillars,
			SpatialPatternSpec.of(SpatialMotifId.CASCADE, MotifAxis.X),
			new MotionPresetSpec("pulse", 0.4, true, 2f),
			TimingPatternSpec.stagger(0.08),
			IntensityEnvelope.flat(0.5f),
			VariationSpec.none(),
			3
		));

		List<ChoreographyPlan.CameraPhrase> cameras = List.of(
			new ChoreographyPlan.CameraPhrase(
				0.0, "WIDE", 0, "STAGE_OBJECT", "WaveSource", 24.0,
				"WIDE", "STATIC", "SMOOTH", true, ChoreographyTimingSnap.BAR, "CUT"),
			new ChoreographyPlan.CameraPhrase(
				24.0, "ORBIT", 2, "STAGE_OBJECT", "WaveSource", 24.0,
				"MEDIUM", "ORBIT", "SMOOTH", true, ChoreographyTimingSnap.BAR, "SMOOTH_MOVE")
		);

		DensityCurve density = DensityCurve.ofPoints(List.of(
			new DensityCurve.Point(0, 0.40),
			new DensityCurve.Point(8, 0.70),
			new DensityCurve.Point(24, 1.00),
			new DensityCurve.Point(36, 0.45),
			new DensityCurve.Point(48, 0.30)
		));

		ChoreographyPlan plan = new ChoreographyPlan(
			sections, roles, accents, cameras, List.of(), density, List.of(),
			new ChoreographyPlan.MusicalStructure(List.of(), List.of(), List.of(), beatTimes),
			spatial, List.copyOf(grammar)
		);
		persistAndCompile(timeline, layers, plan);
		addManualAccent(timeline, "manual-s03-source", 20.0, "WaveSource");
		return new GoldenProjectContext(timeline, layers, new double[] {0.0, 8.0, 24.0, 36.0, 48.0});
	}

	private static Timeline baseTimeline(
		String name, String projectId, double durationSeconds, double bpm, String audioPath
	) {
		Timeline timeline = Timeline.createDefault();
		timeline.setName(name);
		timeline.setDurationSeconds(durationSeconds);
		timeline.setMetadata("projectId", projectId);
		timeline.setMetadata("audioPath", audioPath);
		timeline.setMetadata("audioKind", AUDIO_KIND_SYNTHETIC);
		timeline.setMetadata("audioLicense", "SYNTHETIC/MIT");
		timeline.setMetadata("bpm", bpm);
		timeline.setMetadata("ae0Showcase", true);
		return timeline;
	}

	private static List<Double> beatGrid(double duration, double beat) {
		List<Double> beatTimes = new ArrayList<>();
		for (double t = 0.0; t <= duration + 1e-6; t += beat) {
			beatTimes.add(Math.round(t * 1000.0) / 1000.0);
		}
		return beatTimes;
	}

	private static void addSectionMarkers(Timeline timeline, List<ChoreographyPlan.SectionPlan> sections) {
		for (ChoreographyPlan.SectionPlan section : sections) {
			MarkerType markerType = section.sectionType() == SectionType.DROP ? MarkerType.DROP : MarkerType.SECTION;
			timeline.addMarker(new TimelineMarker(
				"sec-" + section.label().toLowerCase().replace(' ', '-'),
				section.startSeconds(),
				section.label(),
				markerType));
		}
	}

	private static List<BlockPos> column(int x, int baseY, int z, int height) {
		List<BlockPos> blocks = new ArrayList<>(height);
		for (int y = 0; y < height; y++) {
			blocks.add(new BlockPos(x, baseY + y, z));
		}
		return blocks;
	}

	private static Map<BlockPos, BlockState> captured(List<BlockPos> blocks, BlockState state) {
		Map<BlockPos, BlockState> map = new LinkedHashMap<>();
		for (BlockPos pos : blocks) {
			map.put(pos, state);
		}
		return map;
	}

	private static void persistAndCompile(Timeline timeline, BuildLayerManager layers, ChoreographyPlan plan) {
		ChoreographyPlanStore.save(timeline, plan, null);
		registerStages(layers);
		ChoreographyPlanCompiler.compileAll(timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
	}

	private static void registerStages(BuildLayerManager layers) {
		if (layers == null || BeatBlock.getContext() == null
			|| BeatBlock.getContext().blockAnimationEngine() == null) {
			return;
		}
		StageObjectSystem stages = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		stages.clear();
		for (BuildLayer layer : layers.getAll()) {
			if (layer != null && layer.getStageObject() != null) {
				stages.register(layer.getStageObject());
			}
		}
	}

	private static void addManualAccent(Timeline timeline, String id, double time, String target) {
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			id, time, 0.5, "Pulse", target, 0.55f,
			Map.of(
				"animationType", "Pulse",
				"targetObject", target,
				"durationSeconds", 0.5,
				"actionMode", "ANIMATE",
				"playbackSemantics", "TRANSIENT",
				"eventOrigin", TimelineEventOrigin.MANUAL.name(),
				"energy", 0.55f
			)
		));
	}

	private static void bindBuildClip(
		Timeline timeline,
		BuildLayerManager layers,
		String layerId,
		String stageId,
		String clipId,
		String eventId,
		double clipStart,
		double clipEnd
	) {
		Track buildTrack = BuildLayerTrackSupport.ensureDefaultTrack(timeline);
		Clip clip = new Clip(clipId, clipStart, clipEnd);
		buildTrack.addClip(clip);
		clip.addEvent(new TimelineEvent(eventId, clipStart, EventType.ANIMATION, Map.of(
			"actionMode", "BUILD",
			"animationType", "Pulse",
			"targetObject", stageId,
			"layerId", layerId,
			"durationSeconds", clipEnd - clipStart,
			"energy", 1.0,
			"eventOrigin", TimelineEventOrigin.MANUAL.name(),
			"buildMode", "WALL",
			"buildDissolve", "false",
			"layerBound", "true")));
		BuildLayer layer = layers.get(layerId);
		if (layer != null) {
			layers.bindToClip(layer, clipId);
		}
		timeline.markAnimationEventsDirty(buildTrack.getId());
	}
}
