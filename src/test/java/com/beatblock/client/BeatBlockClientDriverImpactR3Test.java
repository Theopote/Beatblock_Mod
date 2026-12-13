package com.beatblock.client;

import com.beatblock.audio.MusicPlayer;
import com.beatblock.client.export.ExportPresentationSnapshot;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DocumentSnapshotCommand;
import com.beatblock.timeline.generation.GenerationDocumentSnapshot;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.impact.ImpactAnchorTiming;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.1 R3 — Driver-path Seek/Loop/Legacy sampling (BB-341 / BB-342).
 * Does not hand-feed {@link InfluenceSamplingIntent#SEEK_POSE} as proof of intent wiring.
 */
class BeatBlockClientDriverImpactR3Test {

	private Timeline timeline;
	private TimelineEditor editor;
	private MusicPlayer musicPlayer;
	private BlockAnimationEngine engine;
	private BeatBlockContext context;

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(90.0);
		musicPlayer = new MusicPlayer();
		editor = new TimelineEditor(timeline, musicPlayer);
		engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(
			StageObjectSystem.fromBlocks("stage", "Stage", List.of(new BlockPos(0, 64, 0))));
		context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.musicPlayer(musicPlayer)
			.blockAnimationEngine(engine)
			.build();
		BeatBlockClientDriver.install(() -> context);
	}

	@AfterEach
	void tearDown() {
		BeatBlockClientDriver.stopDriving();
		BeatBlockClientDriver.resetForTests();
	}

	@Test
	void A_formalSeekOntoImpactPoseOnlyZeroVfx() {
		addMusicalDrop("drop-a", 0.0, 1.0, 0.4);
		BeatBlockClientDriver.startDriving();
		editor.getPlaybackSession().seek(0.4);
		BeatBlockClientDriver.sampleInfluenceForTests(0.4, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
		assertTrue(
			engine.getAnimationPlayer().hasActiveInstances()
				|| !engine.getLastInfluenceFrame().getAnimatedBlocks().isEmpty(),
			"SEEK_POSE must restore active pose (instances or animated blocks)");
	}

	@Test
	void B_seekBeforeImpactThenContinuousFiresOnce() {
		addMusicalDrop("drop-b", 0.0, 1.0, 0.4);
		BeatBlockClientDriver.startDriving();
		editor.getPlaybackSession().seek(0.39);
		BeatBlockClientDriver.sampleInfluenceForTests(0.39, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());

		int fires = 0;
		for (double t = 0.40; t <= 0.42 + 1e-12; t += 0.01) {
			BeatBlockClientDriver.sampleInfluenceForTests(t, PlaybackExecutionMode.REALTIME_PLAYBACK);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires);
	}

	@Test
	void C_seekLatchHeldAcrossSyncThenConsumedOnSample() {
		addMusicalDrop("drop-c", 0.0, 1.0, 0.4);
		BeatBlockClientDriver.startDriving();
		editor.getPlaybackSession().seek(0.4);
		// Reconstruct + latch without consuming (BB-341 order split).
		BeatBlockClientDriver.syncStageEventsForTests(0.4, false);
		assertEquals(InfluenceSamplingIntent.SEEK_POSE, BeatBlockClientDriver.latchedSamplingIntentForTests());
		assertTrue(engine.getAnimationPlayer().hasActiveInstances(), "active ANIMATE restored for pose");

		// Gated realtime tick must not consume latch (BB-341).
		BeatBlockClientDriver.forceWorldRestorePhaseForTests(WorldRestorePhase.RESTORING);
		InfluenceSamplingIntent held = BeatBlockClientDriver.latchedSamplingIntentForTests();
		BeatBlockClientDriver.sampleInfluenceForTests(0.4, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(held, BeatBlockClientDriver.latchedSamplingIntentForTests(),
			"RESTORING realtime gate must not drop one-shot latch");

		BeatBlockClientDriver.forceWorldRestorePhaseForTests(WorldRestorePhase.CONFIRMED);
		BeatBlockClientDriver.sampleInfluenceForTests(0.4, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
		assertNull(BeatBlockClientDriver.latchedSamplingIntentForTests());

		// After SEEK_POSE settle, continuous advance must not reopen as INITIAL_PLAY spam.
		int fires = 0;
		for (double t = 0.41; t <= 0.45; t += 0.01) {
			BeatBlockClientDriver.sampleInfluenceForTests(t, PlaybackExecutionMode.REALTIME_PLAYBACK);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(0, fires, "impact already armed by SEEK_POSE; continuous must not re-fire");
	}

	@Test
	void D_loopRestartFirstEffectiveTickConsumesOnce() {
		addMusicalDrop("drop-d", 0.0, 1.0, 0.0);
		BeatBlockClientDriver.startDriving();
		assertFalse(
			BeatBlockClientDriver.compiledPlaybackForTests().compiledStageEvents().isEmpty(),
			"formal program must contain RhythmDrop");
		BeatBlockClientDriver.sampleInfluenceForTests(0.0, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertTrue(engine.getAnimationPlayer().hasActiveInstances(),
			"reconstruct must schedule animate instances");
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"Zero Anticipation INITIAL_PLAY at t=0");

		TimelineToolbarState toolbar = editor.getToolbarState();
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(0.0);
		toolbar.setLoopOutSeconds(2.0);
		editor.getPlaybackSession().seekForLoop(0.0);
		BeatBlockClientDriver.syncStageEventsForTests(0.0, false);
		assertEquals(InfluenceSamplingIntent.LOOP_RESTART, BeatBlockClientDriver.latchedSamplingIntentForTests());

		BeatBlockClientDriver.sampleInfluenceForTests(0.0, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
		assertNull(BeatBlockClientDriver.latchedSamplingIntentForTests());

		BeatBlockClientDriver.sampleInfluenceForTests(0.05, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void E_nonZeroLoopInDoesNotFireHistoricalImpact() {
		addMusicalDrop("hist", 0.0, 1.0, 0.4);
		addMusicalDrop("at-in", 5.0, 6.0, 0.0);
		BeatBlockClientDriver.startDriving();
		editor.getPlaybackSession().seekForLoop(5.0);
		BeatBlockClientDriver.sampleInfluenceForTests(5.0, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void F_exportNonZeroStartDoesNotReissuePriorLegacyImpact() {
		// Legacy threshold 0.92 on [28, 30.1) ⇒ ~29.932s; export start 30 must not spawn.
		Map<String, Object> legacy = legacyDropParams(2.1);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"leg-pre", 28.0, 2.1, "RhythmDrop", "stage", 1f, legacy));
		BeatBlockClientDriver.startDriving();
		BeatBlockClientDriver.stopPlaybackForExport();
		ExportPresentationSnapshot ignored = BeatBlockClientDriver.beginExportPresentation();
		BeatBlockClientDriver.seedExportRangeStart(30.0);

		engine.clear();
		engine.beginExportFrame(30.0 - 1e-9);
		engine.getAnimationPlayer().addInstance(
			new com.beatblock.engine.EngineAnimationInstance(
				new com.beatblock.engine.AnimationDefinition(
					com.beatblock.engine.influence.BlockInfluencePresets.get("RhythmDrop")),
				engine.getStageObjectSystem().get("stage"),
				28.0, 30.1, 1f, legacy, "leg-pre"));
		engine.tick(30.0, null, com.beatblock.engine.WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());
		BeatBlockClientDriver.endExportPresentation(ignored);
	}

	@Test
	void G_legacyContinuousAcrossThresholdFiresOnce() {
		Map<String, Object> legacy = legacyDropParams(1.0);
		engine.getAnimationPlayer().addInstance(
			new com.beatblock.engine.EngineAnimationInstance(
				new com.beatblock.engine.AnimationDefinition(
					com.beatblock.engine.influence.BlockInfluencePresets.get("RhythmDrop")),
				engine.getStageObjectSystem().get("stage"),
				0.0, 1.0, 1f, legacy, "leg-cont"));
		int fires = 0;
		for (double t = 0.0; t <= 1.0 + 1e-12; t += 1.0 / 60) {
			engine.tick(t, null, com.beatblock.engine.WorldMutationSink.NO_OP,
				InfluenceSamplingIntent.CONTINUOUS_PLAY);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires);
	}

	@Test
	void H_musicalRegressionStillFiresOnContinuous() {
		addMusicalDrop("mus-h", 0.0, 1.0, 0.4);
		BeatBlockClientDriver.startDriving();
		int fires = 0;
		for (double t = 0.0; t <= 0.5; t += 1.0 / 60) {
			BeatBlockClientDriver.sampleInfluenceForTests(t, PlaybackExecutionMode.REALTIME_PLAYBACK);
			fires += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, fires);
	}

	@Test
	void copyPasteUndoPreservesImpactFields() {
		Map<String, Object> params = musicalParams("Pulse", 0.8, 0.2);
		params.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"cp1", 1.0, 0.8, "Pulse", "stage", 1f, params));
		var encoded = StageEventPayloadCodec.encode(StageEventPayloadCodec.decode(params));
		assertEquals(0.2, ((Number) encoded.get(ImpactAnchorTiming.KEY_OFFSET)).doubleValue(), 1e-9);

		CommandManager commands = new CommandManager();
		GenerationDocumentSnapshot before = GenerationDocumentSnapshot.capture(timeline, null);
		var cmd = DocumentSnapshotCommand.runAndCapture(timeline, null, () -> {
			timeline.clearAnimationTrack(Timeline.TRACK_ID_ANIMATION_AUTO);
			Map<String, Object> edited = musicalParams("Pulse", 0.8, 0.35);
			edited.put("eventOrigin", TimelineEventOrigin.USER_EDITED.name());
			timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
				"cp1", 1.0, 0.8, "Pulse", "stage", 1f, edited));
			return "edit";
		});
		assertTrue(commands.execute(cmd));
		commands.undo();
		assertTrue(before.sameDocumentContent(GenerationDocumentSnapshot.capture(timeline, null)));
		assertEquals(0.2,
			ImpactAnchorTiming.rawOffsetSeconds(timeline.getAutoAnimationEvents().getFirst().getParameters()),
			1e-9);
	}

	@Test
	void exportFramePulseScaleMatchesPreviewPath() {
		Map<String, Object> params = musicalParams("Pulse", 1.0, 0.3);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"pulse-x", 0.0, 1.0, "Pulse", "stage", 1f, params));
		BeatBlockClientDriver.startDriving();
		for (double t = 0; t <= 0.3; t += 1.0 / 60) {
			BeatBlockClientDriver.sampleInfluenceForTests(t, PlaybackExecutionMode.REALTIME_PLAYBACK);
		}
		assertFalse(engine.getLastInfluenceFrame().getAnimatedBlocks().isEmpty());
		float previewScale = engine.getLastInfluenceFrame().getAnimatedBlocks()
			.values().iterator().next().getScale();

		engine.clear();
		engine.beginExportFrame(0.3 - 1.0 / 60);
		engine.getAnimationPlayer().addInstance(
			new com.beatblock.engine.EngineAnimationInstance(
				new com.beatblock.engine.AnimationDefinition(
					com.beatblock.engine.influence.BlockInfluencePresets.get("Pulse")),
				engine.getStageObjectSystem().get("stage"),
				0.0, 1.0, 1f, params, "pulse-x"));
		engine.tick(0.3, null, com.beatblock.engine.WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.EXPORT_FRAME);
		float exportScale = engine.getLastInfluenceFrame().getAnimatedBlocks()
			.values().iterator().next().getScale();
		assertEquals(previewScale, exportScale, 1e-4f);
	}

	private void addMusicalDrop(String id, double start, double duration, double offset) {
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			id, start, duration, "RhythmDrop", "stage", 1f,
			musicalParams("RhythmDrop", duration, offset)));
	}

	private static Map<String, Object> musicalParams(String type, double duration, double offset) {
		Map<String, Object> map = new HashMap<>();
		map.put("actionMode", "ANIMATE");
		map.put("animationType", type);
		map.put("targetObject", "stage");
		map.put("energy", 1f);
		map.put("durationSeconds", duration);
		map.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		map.put("impactVfxKind", "rhythm_impact");
		return ImpactAnchorConfig.withMusicalImpact(map, type, duration, offset);
	}

	private static Map<String, Object> legacyDropParams(double duration) {
		Map<String, Object> map = new HashMap<>();
		map.put("actionMode", "ANIMATE");
		map.put("animationType", "RhythmDrop");
		map.put("targetObject", "stage");
		map.put("energy", 1f);
		map.put("durationSeconds", duration);
		map.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		map.put("impactVfxKind", "rhythm_impact");
		map.put("impactThreshold", 0.92);
		return map;
	}
}
