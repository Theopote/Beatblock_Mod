package com.beatblock.timeline.command;

import com.beatblock.BeatBlock;
import com.beatblock.audio.analysis.AudioAnalysisEngine;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.SectionEditProfile;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.automap.engine.SectionType;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.project.golden.Ae0ShowcaseFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import com.beatblock.ui.presenter.AutoMapSettingsPanelPresenter;
import com.beatblock.ui.presenter.TimelineSectionEditPresenter;
import com.beatblock.ui.presenter.TimelineToolbarActionsPresenter;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-324–327 — all user generation entry points share one document-snapshot contract.
 */
@WithBeatBlockContext
class GenerationEntryPointUnificationTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@AfterEach
	void clearInjection() {
		AddTimelineAnimationEventCommand.clearFailureInjectionForTest();
		DocumentSnapshotCommand.armRestoreFailuresForTest(0);
	}

	@Test
	void smartAutoMapOrdinaryCompileFailureRestoresWithoutCorrupt() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		BuildLayerManager goldenLayers = binary.layers();

		ChoreographyPlanCompiler.compileAll(
			timeline,
			ChoreographyPlanStore.loadPlan(timeline),
			ChoreographyCompileOptions.smartAutoMap(),
			goldenLayers);
		assertTrue(countGenerated(timeline) > 0);

		BlockAnimationEngine engine = new BlockAnimationEngine();
		BuildLayerManager layers = engine.getBuildLayerManager();
		BuildLayer layer = layers.createFromSelection("Reveal", List.of(new BlockPos(0, 64, 0)));
		assertTrue(layer != null);

		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		int undoBefore = commands.undoCount();
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		Set<String> beforeIds = allEventIds(timeline);
		int beforeGenerated = countGenerated(timeline);

		AudioAnalysisEngine analysis = new AudioAnalysisEngine();
		analysis.bindLastFeatureTimeline(sampleFeatures(timeline.getDurationSeconds()));
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.audioAnalysisEngine(analysis)
			.blockAnimationEngine(engine)
			.build();
		BeatBlock.installContext(context);

		AutoMapSettingsPanelPresenter presenter = new AutoMapSettingsPanelPresenter(() -> context);
		ChoreographyPlanCompiler.armCompileAllFailureAfterAnimationsForTest();
		var outcome = presenter.generate(settingsFor(layers));

		assertFalse(outcome.result().ok());
		assertFalse(outcome.result().messageOrEmpty().isBlank());
		assertFalse(commands.isHistoryCorrupt(), "ordinary fail must not corrupt history");
		assertEquals(undoBefore, commands.undoCount());
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
		assertEquals(beforeIds, allEventIds(timeline));
		assertEquals(beforeGenerated, countGenerated(timeline));
	}

	@Test
	void sectionEditCompileFailureRestoresPlanAndEvents() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		BuildLayerManager goldenLayers = binary.layers();

		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), goldenLayers);
		assertTrue(countGenerated(timeline) > 0);

		BlockAnimationEngine engine = new BlockAnimationEngine();
		BuildLayerManager layers = engine.getBuildLayerManager();
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		int undoBefore = commands.undoCount();
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		Object beforePlan = timeline.getMetadata(ChoreographyPlanStore.KEY_PLAN);
		Set<String> beforeIds = allEventIds(timeline);
		int beforeGenerated = countGenerated(timeline);

		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.blockAnimationEngine(engine)
			.build();
		BeatBlock.installContext(context);
		// BB-410: stages must live on the installed engine (register before swap is lost).
		registerStages(goldenLayers);

		TimelineSectionEditPresenter presenter = new TimelineSectionEditPresenter(() -> context);
		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(2);
		var outcome = presenter.applySectionEdit(
			0,
			SectionType.INTRO,
			false,
			SectionEditProfile.defaults(0).withMotionAnimationType("spin")
		);

		assertFalse(outcome.result().ok());
		assertFalse(commands.isHistoryCorrupt());
		assertEquals(undoBefore, commands.undoCount());
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
		assertEquals(beforePlan, timeline.getMetadata(ChoreographyPlanStore.KEY_PLAN));
		assertEquals(beforeIds, allEventIds(timeline));
		assertEquals(beforeGenerated, countGenerated(timeline));
	}

	@Test
	void sectionEditSuccessIsOneUndoStep() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(16);
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(
				new ChoreographyPlan.SectionPlan(0, 8, SectionType.INTRO, "intro"),
				new ChoreographyPlan.SectionPlan(8, 16, SectionType.DROP, "drop")
			),
			List.of(),
			List.of(
				new ChoreographyPlan.MotionPhrase(1.0, "intro", "low", 0.6f, "bounce", 0.5, true, 4f, 0),
				new ChoreographyPlan.MotionPhrase(9.0, "drop", "low", 0.8f, "pulse", 0.5, true, 4f, 1)
			),
			List.of(),
			List.of(),
			com.beatblock.automap.choreography.DensityCurve.uniform(1.0)
		);
		var config = com.beatblock.automap.AutoMapConfig.createDefault();
		ChoreographyPlanStore.save(timeline, plan, config);
		ChoreographyPlanCompiler.compileAll(timeline, plan, ChoreographyCompileOptions.smartAutoMap());
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, null);

		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.build();
		TimelineSectionEditPresenter presenter = new TimelineSectionEditPresenter(() -> context);
		int undoBefore = commands.undoCount();
		var outcome = presenter.applySectionEdit(
			0,
			SectionType.INTRO,
			false,
			SectionEditProfile.defaults(0).withMotionAnimationType("spin")
		);
		assertTrue(outcome.result().ok());
		assertEquals(undoBefore + 1, commands.undoCount());
		assertTrue(commands.canUndo());
		commands.undo();
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, null)));
		commands.redo();
		assertFalse(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, null)));
	}

	@Test
	void toolbarAutoMapOrdinaryFailureRestoresWithoutCorrupt() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(16);
		seedKickFeatures(timeline, 24);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(
			com.beatblock.engine.StageObjectSystem.fromBlocks(
				"stage-a", "Stage A", List.of(new BlockPos(0, 64, 0))));
		BuildLayerManager layers = engine.getBuildLayerManager();
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.blockAnimationEngine(engine)
			.build();
		BeatBlock.installContext(context);

		TimelineToolbarActionsPresenter presenter = new TimelineToolbarActionsPresenter(
			() -> timeline,
			() -> editor,
			() -> Vec3d.ZERO
		);
		var seeded = presenter.runAutoMap();
		assertTrue(seeded.success() && seeded.count() > 0, "fixture must write GENERATED events");
		assertTrue(countGenerated(timeline) > 0);

		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		Set<String> beforeIds = allEventIds(timeline);
		int beforeGenerated = countGenerated(timeline);
		int undoBefore = commands.undoCount();

		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(3);
		var outcome = presenter.runAutoMap();

		assertFalse(outcome.success());
		assertFalse(outcome.message().isBlank());
		assertFalse(commands.isHistoryCorrupt());
		assertEquals(undoBefore, commands.undoCount());
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
		assertEquals(beforeIds, allEventIds(timeline));
		assertEquals(beforeGenerated, countGenerated(timeline));
	}

	@Test
	void toolbarAutoMapSuccessIsOneUndoStep() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(16);
		seedKickFeatures(timeline, 12);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(
			com.beatblock.engine.StageObjectSystem.fromBlocks(
				"stage-a", "Stage A", List.of(new BlockPos(0, 64, 0))));
		BuildLayerManager layers = engine.getBuildLayerManager();
		TimelineEditor editor = new TimelineEditor(timeline);
		CommandManager commands = editor.getCommandManager();
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.blockAnimationEngine(engine)
			.build();
		BeatBlock.installContext(context);

		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		TimelineToolbarActionsPresenter presenter = new TimelineToolbarActionsPresenter(
			() -> timeline,
			() -> editor,
			() -> Vec3d.ZERO
		);
		int undoBefore = commands.undoCount();
		var outcome = presenter.runAutoMap();
		assertTrue(outcome.success());
		assertTrue(outcome.count() > 0);
		assertEquals(undoBefore + 1, commands.undoCount());
		commands.undo();
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
		commands.redo();
		assertFalse(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
	}

	@Test
	void toolbarCommittedEmptyGenerateReportsSuccess() {
		// BB-330: committed generate with count==0 must not be reported as failure.
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(8);
		// Feature present so generate runs, but energy below default rule threshold → 0 events.
		timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(1.0, 0.01f));
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(
			com.beatblock.engine.StageObjectSystem.fromBlocks(
				"stage-a", "Stage A", List.of(new BlockPos(0, 64, 0))));
		TimelineEditor editor = new TimelineEditor(timeline);
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.blockAnimationEngine(engine)
			.build();
		BeatBlock.installContext(context);

		TimelineToolbarActionsPresenter presenter = new TimelineToolbarActionsPresenter(
			() -> timeline,
			() -> editor,
			() -> Vec3d.ZERO
		);
		var outcome = presenter.runAutoMap();
		assertTrue(outcome.success(), "committed empty generate must succeed");
		assertTrue(outcome.count() >= 0);
	}

	@Test
	void sectionEditCompileSectionIncludesBuildWithoutTouchingOtherSection() {
		// BB-329: compileSection with LayerManager rebuilds section BUILD only.
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(16);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		BuildLayerManager layers = engine.getBuildLayerManager();
		BuildLayer layer0 = layers.createFromSelection("S0", List.of(new BlockPos(0, 64, 0)));
		BuildLayer layer1 = layers.createFromSelection("S1", List.of(new BlockPos(2, 64, 0)));
		assertTrue(layer0 != null && layer1 != null);

		var seq0 = new com.beatblock.automap.choreography.BuildSequencePlan(
			layer0.getId(), layer0.getStageObjectId(),
			0.0, 4.0,
			com.beatblock.engine.BuildSequenceMode.WALL,
			com.beatblock.timeline.generation.PacingMode.FIXED_INTERVAL,
			false, null, 0);
		var seq1 = new com.beatblock.automap.choreography.BuildSequencePlan(
			layer1.getId(), layer1.getStageObjectId(),
			8.0, 12.0,
			com.beatblock.engine.BuildSequenceMode.WALL,
			com.beatblock.timeline.generation.PacingMode.FIXED_INTERVAL,
			false, null, 1);
		ChoreographyPlan plan = new ChoreographyPlan(
			List.of(
				new ChoreographyPlan.SectionPlan(0, 8, SectionType.INTRO, "intro"),
				new ChoreographyPlan.SectionPlan(8, 16, SectionType.DROP, "drop")
			),
			List.of(),
			List.of(),
			List.of(),
			List.of(),
			com.beatblock.automap.choreography.DensityCurve.uniform(1.0),
			List.of(),
			ChoreographyPlan.MusicalStructure.empty(),
			List.of(),
			List.of(),
			List.of(seq0, seq1)
		);

		var compiled = ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
		assertTrue(compiled.buildEvents() >= 2);
		String otherClip = layer1.getBoundClipId();
		assertTrue(otherClip != null && !otherClip.isBlank());

		var result = ChoreographyPlanCompiler.compileSection(timeline, plan, 0, layers);
		assertTrue(result.buildEvents() >= 1);
		assertEquals(otherClip, layer1.getBoundClipId(), "other section BUILD bind must survive");
		assertEquals(
			com.beatblock.engine.layer.LayerVisibilityState.BOUND_TO_TRACK,
			layer1.getState());
	}

	private static void seedKickFeatures(Timeline timeline, int count) {
		for (int i = 0; i < count; i++) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(i * 0.5, 0.9f));
		}
	}

	private static AutoMapSettings settingsFor(BuildLayerManager layers) {
		AutoMapSettings settings = new AutoMapSettings();
		settings.setCameraEnabled(true);
		settings.setParticlesEnabled(false);
		if (layers != null) {
			BuildLayer layer = layers.getAll().stream().findFirst().orElse(null);
			if (layer != null) {
				settings.setBuildLayerId(layer.getId());
				settings.setTargetObjectIds(List.of(layer.getStageObjectId()));
			}
		}
		return settings;
	}

	private static Set<String> allEventIds(Timeline timeline) {
		Set<String> ids = new HashSet<>();
		for (var event : timeline.getAutoAnimationEvents()) {
			if (event != null && !event.getEventId().isBlank()) {
				ids.add(event.getEventId());
			}
		}
		return ids;
	}

	private static int countGenerated(Timeline timeline) {
		return (int) timeline.getAutoAnimationEvents().stream()
			.filter(e -> e.getEventOrigin() != null && e.getEventOrigin().isReplaceableByGeneration())
			.count();
	}

	private static AudioFeatureTimeline sampleFeatures(double durationSeconds) {
		double d = Math.max(8.0, durationSeconds);
		return new AudioFeatureTimeline(
			d,
			List.of(
				new DetectedBeat(0.5, 1f),
				new DetectedBeat(1.0, 1f),
				new DetectedBeat(2.0, 0.8f),
				new DetectedBeat(4.0, 1f),
				new DetectedBeat(8.0, 1f)
			),
			List.of(
				new EnergyFrame(0.0, 0.4f),
				new EnergyFrame(4.0, 0.7f),
				new EnergyFrame(8.0, 0.9f)
			),
			List.of(
				new FrequencyBands(0.5, 0.4f, 0.3f, 0.2f),
				new FrequencyBands(1.0, 0.6f, 0.5f, 0.4f)
			),
			new com.beatblock.audio.analysis.WaveformExtractor.WaveformFrame[0],
			120f,
			null
		);
	}

	private static void registerStages(BuildLayerManager layers) {
		if (layers == null || BeatBlock.getContext() == null
			|| BeatBlock.getContext().blockAnimationEngine() == null) {
			return;
		}
		var stages = BeatBlock.getContext().blockAnimationEngine().getStageObjectSystem();
		stages.clear();
		for (BuildLayer layer : layers.getAll()) {
			if (layer != null && layer.getStageObject() != null) {
				stages.register(layer.getStageObject());
			}
		}
	}
}
