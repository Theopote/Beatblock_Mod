package com.beatblock.timeline.impact;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.BlockInfluenceOrchestrator;
import com.beatblock.engine.influence.BlockInfluencePresets;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.project.TimelineAnimationPersistence;
import com.google.gson.JsonArray;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.1 R1 — Impact playback contract (BB-332 … BB-336).
 */
class ImpactPlaybackContractR1Test {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void blankGapThenZeroAnticipationFires() {
		// 1: multi-second blank before Zero Anticipation
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.0);
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 1.0);
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 2.5);
		assertEquals(2.5, orch.lastTickTimelineSeconds(), 1e-9);

		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.0);
		player.addInstance(dropInstance("e-blank", 3.0, 4.0, params));
		int fires = 0;
		fires += tickCountVfx(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 3.0);
		assertEquals(1, fires, "Zero Anticipation after blank must fire");
	}

	@Test
	void stutterOverPointOneSecondsStillFiresImpact() {
		// 2: continuous play stutter > 0.1s is not Seek
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(dropInstance("e-stutter", 0.0, 1.0, params));
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.0);
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.2);
		// Jump 0.25s (> 0.1) across impact at 0.4
		int fires = tickCountVfx(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.45);
		assertEquals(1, fires);
	}

	@Test
	void forwardSeekAcrossImpactDoesNotSpawn() {
		// 3
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(dropInstance("e-seek", 0.0, 1.0, params));
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.35);
		assertEquals(0, tickCountVfx(orch, player, InfluenceSamplingIntent.SEEK_POSE, 0.38));
		assertEquals(0, tickCountVfx(orch, player, InfluenceSamplingIntent.SEEK_POSE, 0.42));
	}

	@Test
	void crossingPastEndStillFiresOnceAndPoseInactive() {
		// 4: prev 0.97 / impact 0.99 / end 1.0 / curr 1.01
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.99);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(dropInstance("e-end", 0.0, 1.0, params));
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.97);
		int fires = tickCountVfx(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 1.01);
		assertEquals(1, fires);
		assertTrue(player.getActiveInstances().isEmpty(), "pose lifetime ended");
		assertTrue(orch.getLastFrame().getAnimatedBlocks().isEmpty(),
			"pose must be inactive after end cleanup");
	}

	@Test
	void shortEventFullyBetweenSamplesFires() {
		// 5
		Map<String, Object> params = musical("RhythmDrop", 0.05, 0.02);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(dropInstance("e-short", 1.00, 1.05, params));
		tick(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 0.90);
		int fires = tickCountVfx(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, 1.10);
		assertEquals(1, fires);
	}

	@Test
	void offGridImpactFiresOnceAt30_60_120() {
		// 6
		for (int fps : List.of(30, 60, 120)) {
			Map<String, Object> params = musical("RhythmDrop", 1.0, 0.37);
			BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
			AnimationPlayer player = new AnimationPlayer();
			player.addInstance(dropInstance("e-fps-" + fps, 0.0, 1.0, params));
			int fires = 0;
			double dt = 1.0 / fps;
			for (double t = 0.0; t <= 1.0 + 1e-12; t += dt) {
				fires += tickCountVfx(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, Math.min(t, 1.0));
			}
			assertEquals(1, fires, "fps=" + fps);
		}
	}

	@Test
	void stopReplayRearmsImpact() {
		// 7
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(dropInstance("e-replay", 0.0, 1.0, params));
		int first = 0;
		for (double t = 0; t <= 0.5; t += 1.0 / 60) {
			engine.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			first += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, first);
		engine.resetPlayRound();
		engine.getAnimationPlayer().addInstance(dropInstance("e-replay", 0.0, 1.0, params));
		int second = 0;
		for (double t = 0; t <= 0.5; t += 1.0 / 60) {
			engine.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			second += engine.getLastInfluenceFrame().getVfxTriggers().size();
		}
		assertEquals(1, second);
	}

	@Test
	void loopRestartZeroAnticipationAtZero() {
		// 8
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getAnimationPlayer().addInstance(dropInstance("e-loop", 0.0, 1.0, params));
		engine.tick(0.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
		engine.resetPlayRound();
		engine.markLoopRestart();
		engine.getAnimationPlayer().addInstance(dropInstance("e-loop", 0.0, 1.0, params));
		engine.tick(0.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());
	}

	@Test
	void distinctEventIdsDoNotSwallowEachOther() {
		// 9
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(dropInstance("event-a", 0.0, 1.0, params));
		player.addInstance(dropInstance("event-b", 0.0, 1.0, params));
		int fires = 0;
		for (double t = 0; t <= 0.5; t += 1.0 / 60) {
			fires += tickCountVfx(orch, player, InfluenceSamplingIntent.CONTINUOUS_PLAY, t);
		}
		assertEquals(2, fires);
	}

	@Test
	void orderedExportFrameRebuildDoesNotRetrigger() {
		// 10
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.beginExportFrame(Double.NaN);
		engine.getAnimationPlayer().addInstance(dropInstance("e-exp", 0.0, 1.0, params));
		engine.tick(0.35, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size());

		engine.clear();
		engine.beginExportFrame(0.35);
		engine.getAnimationPlayer().addInstance(dropInstance("e-exp", 0.0, 1.0, params));
		engine.tick(0.45, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size());

		engine.clear();
		engine.beginExportFrame(0.45);
		engine.getAnimationPlayer().addInstance(dropInstance("e-exp", 0.0, 1.0, params));
		engine.tick(0.55, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"must not re-arm Impact across export frame rebuild");
	}

	@Test
	void previewAndExportFrameSameDocumentTimePose() {
		// 11: shared engine path with preview vs export intents
		Map<String, Object> params = musical("Pulse", 1.0, 0.3);
		BlockAnimationEngine preview = new BlockAnimationEngine();
		BlockAnimationEngine export = new BlockAnimationEngine();
		preview.getAnimationPlayer().addInstance(pulseInstance("p1", 0.0, 1.0, params));
		export.getAnimationPlayer().addInstance(pulseInstance("p1", 0.0, 1.0, params));
		for (double t = 0; t <= 0.3; t += 1.0 / 60) {
			preview.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		}
		export.beginExportFrame(Double.NaN);
		double prev = Double.NaN;
		for (double t = 0; t <= 0.3; t += 1.0 / 60) {
			export.clear();
			export.beginExportFrame(prev);
			export.getAnimationPlayer().addInstance(pulseInstance("p1", 0.0, 1.0, params));
			export.tick(t, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
			prev = t;
		}
		float scalePreview = preview.getLastInfluenceFrame().getAnimatedBlocks()
			.values().iterator().next().getScale();
		float scaleExport = export.getLastInfluenceFrame().getAnimatedBlocks()
			.values().iterator().next().getScale();
		assertEquals(scalePreview, scaleExport, 1e-4f);
	}

	@Test
	void legacyMissingFieldsUnchangedAndIllegalOffsetNotNextDown() {
		// 12 + BB-336
		assertEquals(ImpactAnchorMode.LEGACY_START, ImpactAnchorTiming.modeOf(Map.of()));
		assertEquals(0.4f, ImpactPhaseMapper.remapAuthoredPhase(0.4f, "Pulse", Map.of(), 1.0), 1e-6f);
		Map<String, Object> bad = Map.of(
			ImpactAnchorTiming.KEY_MODE, ImpactAnchorMode.MUSICAL_IMPACT.name(),
			ImpactAnchorTiming.KEY_OFFSET, 1.0
		);
		assertEquals(0.0, ImpactAnchorTiming.normalizedOffsetSeconds(bad, 1.0), 1e-12,
			"illegal offset must not become nextDown(duration)");
		assertThrows(IllegalArgumentException.class, () ->
			ImpactAnchorTiming.validateAndNormalize("Pulse", 1.0, ImpactAnchorMode.MUSICAL_IMPACT, 1.0));
	}

	@Test
	void saveLoadCopyPastePreserveImpactFields() {
		Map<String, Object> params = musical("Pulse", 0.8, 0.2);
		params.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"m1", 1.0, 0.8, "Pulse", "obj", 1f, params));
		JsonArray json = TimelineAnimationPersistence.toJson(timeline);
		Timeline loaded = Timeline.createDefault();
		TimelineAnimationPersistence.loadInto(loaded, json);
		assertEquals(0.2,
			ImpactAnchorTiming.rawOffsetSeconds(loaded.getAutoAnimationEvents().getFirst().getParameters()),
			1e-9);

		var encoded = StageEventPayloadCodec.encode(StageEventPayloadCodec.decode(params));
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT.name(), encoded.get(ImpactAnchorTiming.KEY_MODE));

		// round-trip via codec is the production parameter path for paste
		assertEquals(0.2, ((Number) encoded.get(ImpactAnchorTiming.KEY_OFFSET)).doubleValue(), 1e-9);
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT.name(),
			String.valueOf(encoded.get(ImpactAnchorTiming.KEY_MODE)));
		assertEquals(TimelineEventOrigin.MANUAL.name(),
			String.valueOf(encoded.get("eventOrigin")));
		Map<String, Object> userEdited = new HashMap<>(encoded);
		userEdited.put("eventOrigin", TimelineEventOrigin.USER_EDITED.name());
		var lockedRoundTrip = StageEventPayloadCodec.encode(StageEventPayloadCodec.decode(userEdited));
		assertEquals(0.2, ((Number) lockedRoundTrip.get(ImpactAnchorTiming.KEY_OFFSET)).doubleValue(), 1e-9);
		assertEquals(TimelineEventOrigin.USER_EDITED.name(),
			String.valueOf(lockedRoundTrip.get("eventOrigin")));
	}

	private static Map<String, Object> musical(String type, double duration, double offset) {
		return ImpactAnchorConfig.withMusicalImpact(base(type, duration), type, duration, offset);
	}

	private static Map<String, Object> base(String type, double duration) {
		Map<String, Object> map = new HashMap<>();
		map.put("actionMode", "ANIMATE");
		map.put("animationType", type);
		map.put("targetObject", "obj");
		map.put("energy", 1f);
		map.put("durationSeconds", duration);
		map.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		map.put("impactVfxKind", "rhythm_impact");
		return map;
	}

	private static EngineAnimationInstance dropInstance(
		String eventId, double start, double end, Map<String, Object> params
	) {
		return new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("RhythmDrop")),
			StageObjectSystem.fromBlocks("t1", "T", List.of(new BlockPos(0, 64, 0))),
			start, end, 1f, params, eventId);
	}

	private static EngineAnimationInstance pulseInstance(
		String eventId, double start, double end, Map<String, Object> params
	) {
		return new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("Pulse")),
			StageObjectSystem.fromBlocks("p1", "P", List.of(new BlockPos(1, 64, 1))),
			start, end, 1f, params, eventId);
	}

	private static void tick(
		BlockInfluenceOrchestrator orch,
		AnimationPlayer player,
		InfluenceSamplingIntent intent,
		double t
	) {
		orch.tick(t, player, null, null, WorldMutationSink.NO_OP, intent);
	}

	private static int tickCountVfx(
		BlockInfluenceOrchestrator orch,
		AnimationPlayer player,
		InfluenceSamplingIntent intent,
		double t
	) {
		orch.tick(t, player, null, null, WorldMutationSink.NO_OP, intent);
		return orch.getLastFrame().getVfxTriggers().size();
	}
}
