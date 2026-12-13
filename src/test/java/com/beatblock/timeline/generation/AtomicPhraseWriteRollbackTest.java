package com.beatblock.timeline.generation;

import com.beatblock.BeatBlock;
import com.beatblock.automap.choreography.ChoreographyCompileOptions;
import com.beatblock.automap.choreography.ChoreographyPlan;
import com.beatblock.automap.choreography.ChoreographyPlanCompiler;
import com.beatblock.automap.choreography.ChoreographyPlanStore;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.command.AddTimelineAnimationEventCommand;
import com.beatblock.timeline.command.CompositeCommand;
import com.beatblock.timeline.project.golden.Ae0ShowcaseFixtures;
import com.beatblock.timeline.project.golden.GoldenProjectContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-314 — atomic / mid-batch write refuse must not leave partial events;
 * compileAll must not continue Camera/VFX/BUILD after atomic write failure.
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
	void nthRefuseRollsBackPriorAddsViaComposite() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		long manuals = countManual(timeline);
		assertTrue(manuals >= 1);

		AddTimelineAnimationEventCommand.armRefuseNthExecuteForTest(3);
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		ChoreographyPlanCompiler.SmartAutoMapCompileResult result =
			ChoreographyPlanCompiler.compileAll(
				timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());

		assertEquals(
			ChoreographyPlanCompiler.AnimationCompileStatus.ATOMIC_WRITE_FAILED,
			result.animationStatus(),
			"mid-batch refuse must surface ATOMIC_WRITE_FAILED");
		assertEquals(0, result.cameraEvents(), "must not continue Camera after atomic failure");
		assertEquals(0, result.vfxEvents(), "must not continue VFX after atomic failure");
		assertEquals(0, result.buildEvents(), "must not continue BUILD after atomic failure");
		// ReplaceGenerated clears prior GENERATED, then Composite refuse rolls back the insert batch.
		assertEquals(0, countGenerated(timeline),
			"Composite refuse must leave no partial GENERATED events from this insert");
		assertEquals(manuals, countManual(timeline), "MANUAL events must survive");
	}

	@Test
	void nthThrowRollsBackPriorAdds() {
		GoldenProjectContext binary = Ae0ShowcaseFixtures.binary();
		registerStages(binary.layers());
		Timeline timeline = binary.timeline();
		long manuals = countManual(timeline);

		AddTimelineAnimationEventCommand.armThrowNthExecuteForTest(2);
		ChoreographyPlan plan = ChoreographyPlanStore.loadPlan(timeline);
		boolean threw = false;
		try {
			ChoreographyPlanCompiler.compileAll(
				timeline, plan, ChoreographyCompileOptions.smartAutoMap(), binary.layers());
		} catch (RuntimeException ex) {
			threw = true;
			assertTrue(ex.getMessage() != null && ex.getMessage().contains("injected"));
		}
		assertTrue(threw, "Nth throw must propagate from insert batch");
		assertEquals(0, countGenerated(timeline),
			"exception path must reverse-undo prior successful adds after ReplaceGenerated clear");
		assertEquals(manuals, countManual(timeline), "MANUAL events must survive throw rollback");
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

	private static int countGenerated(Timeline timeline) {
		return (int) timeline.getAutoAnimationEvents().stream()
			.filter(e -> e.getEventOrigin() != null && e.getEventOrigin().isReplaceableByGeneration())
			.count();
	}

	private static long countManual(Timeline timeline) {
		return timeline.getAutoAnimationEvents().stream()
			.filter(e -> e.getEventOrigin() == com.beatblock.timeline.TimelineEventOrigin.MANUAL
				|| "MANUAL".equals(String.valueOf(e.getParameters().get("eventOrigin"))))
			.count();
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
