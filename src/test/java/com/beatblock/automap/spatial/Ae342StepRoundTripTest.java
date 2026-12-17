package com.beatblock.automap.spatial;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.binding.SpatialDispatchMode;
import com.beatblock.timeline.editing.AnimationEventFormInput;
import com.beatblock.timeline.editing.AnimationEventPropertiesEditor;
import com.beatblock.timeline.generation.StepBurstEventFactory;
import com.beatblock.timeline.payload.StageEventPayload;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.project.OscProjectStore;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * AE.3.4.2 BB-443: real BURST → STEP → save → load → BURST spatial-mode intent.
 */
@WithBeatBlockContext
class Ae342StepRoundTripTest {

	@TempDir
	Path tempDir;

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void burstAlternateSurvivesStepSaveLoadAndReturnToBurst() throws Exception {
		roundTripPreferredMode("ALTERNATE");
	}

	@Test
	void burstMirrorSurvivesStepSaveLoadAndReturnToBurst() throws Exception {
		roundTripPreferredMode("MIRROR");
	}

	@Test
	void userExplicitStepModeOverwriteReplacesPreferred() {
		AnimationEventFormInput stepSequential = form("SEQUENTIAL", true);
		var result = AnimationEventPropertiesEditor.buildUpdatedSnapshot(
			stepSequential, Map.of(), id -> true, blockId -> true);
		assertInstanceOf(AnimationEventPropertiesEditor.Result.Ok.class, result);
		Map<String, Object> params = ((AnimationEventPropertiesEditor.Result.Ok) result).snapshot().parameters();
		assertEquals("STEP", String.valueOf(params.get("dispatchModel")));
		assertEquals("SEQUENTIAL", String.valueOf(params.get("spatialMode")));
	}

	@Test
	void stepExpandCoercesAlternateToAll() {
		RuntimeStageObject target = StageObjectSystem.fromBlocks(
			"line", "Line",
			List.of(new BlockPos(0, 64, 0), new BlockPos(2, 64, 0), new BlockPos(4, 64, 0)));

		Map<String, Object> params = snapshotParams(form("ALTERNATE", true));
		TimelineAnimationEvent stepEvent = new TimelineAnimationEvent(
			"step-alt", 1.0, 0.4, "Pulse", "line", 1f, params);
		List<TimelineAnimationEvent> expanded = StepBurstEventFactory.expand(
			stepEvent, target, new double[] {0.0, 0.5, 1.0, 1.5}, 120.0, null);
		assertFalse(expanded.isEmpty());
		assertEquals(SpatialDispatchMode.ALL, SpatialDispatchMode.coerceForStep(SpatialDispatchMode.ALTERNATE));
		assertEquals(3, expanded.size());
	}

	private void roundTripPreferredMode(String preferredMode) throws Exception {
		AnimationEventFormInput burst = form(preferredMode, false);
		Map<String, Object> burstParams = snapshotParams(burst);
		assertEquals("BURST", String.valueOf(burstParams.get("dispatchModel")));
		assertEquals(preferredMode, String.valueOf(burstParams.get("spatialMode")));

		// Auto-compat: switch to STEP without changing preferred spatialMode.
		AnimationEventFormInput step = form(preferredMode, true);
		Map<String, Object> stepParams = snapshotParams(step, burstParams);
		assertEquals("STEP", String.valueOf(stepParams.get("dispatchModel")));
		assertEquals(preferredMode, String.valueOf(stepParams.get("spatialMode")),
			"auto STEP must keep authored preferred mode");

		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"e1", 1.0, 0.4, "Pulse", "target-1", 1f, stepParams));
		Path osc = tempDir.resolve("step-roundtrip-" + preferredMode + ".osc");
		OscProjectStore.save(osc, timeline);

		Timeline loaded = Timeline.createDefault();
		OscProjectStore.load(osc, null, loaded);
		List<TimelineAnimationEvent> events = loaded.getAutoAnimationEvents();
		assertFalse(events.isEmpty());
		Map<String, Object> loadedParams = events.getFirst().getParameters();
		assertEquals("STEP", String.valueOf(loadedParams.get("dispatchModel")));
		assertEquals(preferredMode, String.valueOf(loadedParams.get("spatialMode")));

		// Return to BURST with same preferred mode.
		Map<String, Object> backParams = snapshotParams(form(preferredMode, false), loadedParams);
		assertEquals("BURST", String.valueOf(backParams.get("dispatchModel")));
		assertEquals(preferredMode, String.valueOf(backParams.get("spatialMode")));

		StageEventPayload payload = StageEventPayloadCodec.decode(backParams);
		assertInstanceOf(StageEventPayload.Animate.class, payload);
		assertEquals(
			SpatialDispatchMode.valueOf(preferredMode),
			((StageEventPayload.Animate) payload).spatial().mode());
	}

	private static Map<String, Object> snapshotParams(AnimationEventFormInput input) {
		return snapshotParams(input, Map.of());
	}

	private static Map<String, Object> snapshotParams(
		AnimationEventFormInput input,
		Map<String, Object> existing
	) {
		var result = AnimationEventPropertiesEditor.buildUpdatedSnapshot(
			input, existing, id -> true, blockId -> true);
		assertInstanceOf(AnimationEventPropertiesEditor.Result.Ok.class, result);
		return ((AnimationEventPropertiesEditor.Result.Ok) result).snapshot().parameters();
	}

	private static AnimationEventFormInput form(String spatialMode, boolean step) {
		return new AnimationEventFormInput(
			1.0, 0.4, 1f, 0.2f,
			"ANIMATE", "Pulse", "target-1",
			false, spatialMode, 0.0,
			step, "NEXT_BEAT", "KEEP", "BEAT_GRID",
			1, 0.5, 0.1,
			false, false, 0.0,
			false, 20, 60, 20,
			8, 48, 0.6, 1.5,
			"", "", true,
			false, 1.0, "FIRST"
		);
	}
}
