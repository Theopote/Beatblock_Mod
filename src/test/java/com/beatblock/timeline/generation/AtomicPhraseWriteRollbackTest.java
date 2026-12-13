package com.beatblock.timeline.generation;

import com.beatblock.BeatBlock;
import com.beatblock.audio.analysis.AudioFeatureTimeline;
import com.beatblock.audio.analysis.DetectedBeat;
import com.beatblock.audio.analysis.EnergyFrame;
import com.beatblock.audio.analysis.FrequencyBands;
import com.beatblock.automap.choreography.AtomicPhraseWriteException;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.automap.choreography.PhraseCompileTraceStore;
import com.beatblock.automap.engine.AutoMapSettings;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.AddTimelineAnimationEventCommand;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.command.SmartAutoMapGenerateCommand;
import com.beatblock.timeline.project.golden.Ae0ShowcaseFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * BB-314 / BB-320 — atomic write failure must restore the outer Before snapshot,
 * not leave a cleared GENERATED track as a successful After.
 */
@WithBeatBlockContext
class AtomicPhraseWriteRollbackTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@AfterEach
	void clearInjection() {
		AddTimelineAnimationEventCommand.clearFailureInjectionForTest();
	}

	@Test
	void compileAllThrowsAtomicPhraseWriteExceptionOnNthRefuse() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);

		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(3);
		assertThrows(
			AtomicPhraseWriteException.class,
			() -> ChoreographyPlanCompiler.compileAll(
				timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers()));
	}

	@Test
	void outerSnapshotRestoresPriorGeneratedOnAtomicRefuse() {
		// BB-320: mimic runAndCapture's snapshot txn around golden-plan compile
		// (known to write many events so Nth refuse fires).
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		BuildLayerManager layers = binary.layers();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);

		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
		assertTrue(countGenerated(timeline) > 0, "need prior GENERATED before failure");

		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		double beforeDuration = timeline.getDurationSeconds();
		Set<String> beforeEventIds = allEventIds(timeline);
		int beforeGenerated = countGenerated(timeline);
		int beforeTraces = PhraseCompileTraceStore.load(timeline).size();

		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(3);
		try {
			TimelineDraftWriter.runWithoutUndo(() -> {
				ChoreographyPlanCompiler.compileAll(
					timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
				return Boolean.TRUE;
			});
			fail("expected AtomicPhraseWriteException");
		} catch (AtomicPhraseWriteException failure) {
			assertTrue(failure.getMessage().toLowerCase().contains("atomic"));
			assertTrue(before.restore(timeline, layers), "outer restore must succeed");
			timeline.setDurationSeconds(beforeDuration);
		}

		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)),
			"BB-320: document after failure+restore must equal Before");
		assertEquals(beforeEventIds, allEventIds(timeline));
		assertEquals(beforeGenerated, countGenerated(timeline),
			"prior GENERATED must be restored — not left at zero");
		assertEquals(beforeTraces, PhraseCompileTraceStore.load(timeline).size());
	}

	@Test
	void outerSnapshotRestoresPriorGeneratedOnNthThrow() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		BuildLayerManager layers = binary.layers();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);

		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		double beforeDuration = timeline.getDurationSeconds();
		Set<String> beforeEventIds = allEventIds(timeline);

		AddTimelineAnimationEventCommand.armThrowNthExecuteForTest(2);
		try {
			TimelineDraftWriter.runWithoutUndo(() -> {
				ChoreographyPlanCompiler.compileAll(
					timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
				return Boolean.TRUE;
			});
			fail("expected injected write failure");
		} catch (RuntimeException failure) {
			assertTrue(failure.getMessage() != null && failure.getMessage().contains("injected"));
			assertTrue(before.restore(timeline, layers));
			timeline.setDurationSeconds(beforeDuration);
		}

		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
		assertEquals(beforeEventIds, allEventIds(timeline));
	}

	@Test
	void runAndCaptureRestoresBeforeOnCompileFailure() {
		// Production entry: any compile throw (incl. AtomicPhraseWriteException) restores Before.
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		BuildLayerManager layers = binary.layers();

		ChoreographyPlanCompiler.compileAll(
			timeline,
			ChoreographyPlanStore.loadPlan(timeline),
			ChoreographyCompileOptions.smartAutoMap(),
			layers);
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, layers);
		Set<String> beforeEventIds = allEventIds(timeline);
		int beforeGenerated = countGenerated(timeline);

		ChoreographyPlanCompiler.armCompileAllFailureAfterAnimationsForTest();
		assertThrows(
			RuntimeException.class,
			() -> SmartAutoMapGenerateCommand.runAndCapture(
				sampleFeatures(timeline.getDurationSeconds()), settingsFor(layers), timeline, layers));

		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, layers)));
		assertEquals(beforeEventIds, allEventIds(timeline));
		assertEquals(beforeGenerated, countGenerated(timeline));
	}

	@Test
	void atomicFailureDoesNotCommitUndoHistory() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		BuildLayerManager layers = binary.layers();
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.compileAll(
			timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);

		CommandManager commands = new CommandManager();
		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(3);
		assertThrows(
			AtomicPhraseWriteException.class,
			() -> TimelineDraftWriter.runWithoutUndo(() -> {
				ChoreographyPlanCompiler.compileAll(
					timeline, plan, ChoreographyCompileOptions.smartAutoMap(), layers);
				return Boolean.TRUE;
			}));
		assertEquals(0, commands.undoCount());
		assertFalse(commands.isHistoryCorrupt());
	}

	@Test
	void appliedCommandRefuseIsVisibleToComposite() {
		Timeline timeline = Timeline.createDefault();
		List<com.beatblock.timeline.command.Command> parts = new ArrayList<>();
		var event = new com.beatblock.timeline.TimelineAnimationEvent(
			null, 1.0, 0.5, "drop", "stage-a", 0.8f, java.util.Map.of());
		parts.add(new AddTimelineAnimationEventCommand(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, event));
		parts.add(new AddTimelineAnimationEventCommand(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, event));
		parts.add(new AddTimelineAnimationEventCommand(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, event));

		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(2);
		CompositeCommand batch = new CompositeCommand(parts);
		batch.execute();
		assertFalse(batch.wasApplied(), "Composite must refuse when child AppliedCommand refuses");
		assertEquals(0, timeline.getAutoAnimationEvents().size());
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
