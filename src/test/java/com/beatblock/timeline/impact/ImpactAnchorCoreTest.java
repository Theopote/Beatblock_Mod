package com.beatblock.timeline.impact;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.BlockInfluenceOrchestrator;
import com.beatblock.engine.influence.BlockInfluencePresets;
import com.beatblock.engine.influence.ImpactVfxTracker;
import com.beatblock.engine.influence.InfluenceFrame;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.payload.StageEventPayloadCodec;
import com.beatblock.timeline.project.TimelineAnimationPersistence;
import com.google.gson.JsonArray;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.1 Impact Anchor Core — production-path coverage (cases A–N).
 */
class ImpactAnchorCoreTest {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void missingFieldsKeepLegacyBehavior() {
		// A: missing keys ⇒ LEGACY_START identity remap + 0.92 VFX threshold
		assertEquals(ImpactAnchorMode.LEGACY_START, ImpactAnchorTiming.modeOf(Map.of()));
		assertEquals(0.4f, ImpactPhaseMapper.remapAuthoredPhase(0.4f, "Pulse", Map.of(), 1.0), 1e-6f);

		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = rhythmDropPlayer(0.0, 1.0, Map.of());
		assertEquals(1, tickSequenceCountingVfx(orch, player, 30, 0.0, 1.0));
	}

	@Test
	void musicalImpactFieldsSurviveCodecAndPersistence() {
		// B: save / load + codec round-trip
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("Pulse"), "Pulse", 1.0, 0.4);
		var encoded = StageEventPayloadCodec.encode(StageEventPayloadCodec.decode(params));
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT.name(), encoded.get(ImpactAnchorTiming.KEY_MODE));
		assertEquals(0.4, ((Number) encoded.get(ImpactAnchorTiming.KEY_OFFSET)).doubleValue(), 1e-9);

		Timeline timeline = Timeline.createDefault();
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"e1", 2.0, 1.0, "Pulse", "obj", 1f, params));
		JsonArray json = TimelineAnimationPersistence.toJson(timeline);
		Timeline loaded = Timeline.createDefault();
		TimelineAnimationPersistence.loadInto(loaded, json);
		TimelineAnimationEvent restored = loaded.getAutoAnimationEvents().getFirst();
		assertEquals(
			ImpactAnchorMode.MUSICAL_IMPACT,
			ImpactAnchorTiming.modeOf(restored.getParameters()));
		assertEquals(
			0.4,
			ImpactAnchorTiming.rawOffsetSeconds(restored.getParameters()),
			1e-9);
	}

	@Test
	void interiorImpactRemapsPulsePeakAndRhythmDropContact() {
		// C / F / G
		Map<String, Object> pulseParams = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("Pulse"), "Pulse", 1.0, 0.25);
		assertEquals(
			0.5f,
			ImpactPhaseMapper.remapAuthoredPhase(0.25f, "Pulse", pulseParams, 1.0),
			1e-5f,
			"Pulse authored peak phase at impact");

		Map<String, Object> dropParams = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("RhythmDrop"), "RhythmDrop", 1.0, 0.7);
		assertEquals(
			1.0f,
			ImpactPhaseMapper.remapAuthoredPhase(0.7f, "RhythmDrop", dropParams, 1.0),
			1e-5f,
			"RhythmDrop contact phase at impact");

		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = pulsePlayer(0.0, 1.0, pulseParams);
		tickSequenceCountingVfx(orch, player, 60, 0.0, 0.25);
		float scaleAtImpact = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		orch.tick(0.05, player, null, null, WorldMutationSink.NO_OP); // seek before impact
		float scaleBefore = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		assertTrue(scaleAtImpact > scaleBefore, "Pulse scale peaks at musical impact");
	}

	@Test
	void zeroAnticipationUsesContactPoseAtStart() {
		// D
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("Pulse"), "Pulse", 1.0, 0.0);
		assertEquals(
			0.5f,
			ImpactPhaseMapper.remapAuthoredPhase(0.0f, "Pulse", params, 1.0),
			1e-5f);

		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = pulsePlayer(0.0, 1.0, params);
		orch.tick(0.0, player, null, null, WorldMutationSink.NO_OP);
		float scale = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		assertTrue(scale > 1.2f, "Zero Anticipation start is peak pose");
	}

	@Test
	void trueZeroReleaseRejectedForDropAndPulse() {
		// E
		assertThrows(IllegalArgumentException.class, () ->
			ImpactAnchorTiming.validateAndNormalize("Pulse", 1.0, ImpactAnchorMode.MUSICAL_IMPACT, 1.0));
		assertThrows(IllegalArgumentException.class, () ->
			ImpactAnchorTiming.validateAndNormalize("RhythmDrop", 0.8, ImpactAnchorMode.MUSICAL_IMPACT, 0.8));
	}

	@Test
	void discreteCrossingFiresOnceAt30_60_120Fps() {
		// H
		for (int fps : List.of(30, 60, 120)) {
			Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
				baseAnimateParams("RhythmDrop"), "RhythmDrop", 1.0, 0.4);
			BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
			AnimationPlayer player = rhythmDropPlayer(0.0, 1.0, params);
			assertEquals(1, tickSequenceCountingVfx(orch, player, fps, 0.0, 1.0), "fps=" + fps);
		}
	}

	@Test
	void firstPlayFromZeroFiresZeroAnticipationImpact() {
		// I
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("RhythmDrop"), "RhythmDrop", 1.0, 0.0);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = rhythmDropPlayer(0.0, 1.0, params);
		assertEquals(1, tickSequenceCountingVfx(orch, player, 60, 0.0, 0.05));
	}

	@Test
	void seekDoesNotReplayHistoricalImpact() {
		// J
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("RhythmDrop"), "RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = rhythmDropPlayer(0.0, 1.0, params);

		assertEquals(1, tickSequenceCountingVfx(orch, player, 60, 0.0, 0.5));

		AtomicInteger seekSpawns = new AtomicInteger();
		orch.tick(0.1, player, null, null, WorldMutationSink.NO_OP);
		seekSpawns.addAndGet(orch.getLastFrame().getVfxTriggers().size());
		assertEquals(0, seekSpawns.get(), "seek reconstruct must not spawn");

		assertEquals(1, tickSequenceCountingVfx(orch, player, 60, 0.1, 0.5),
			"re-crossing after rewind re-arms and fires once");
	}

	@Test
	void loopRearmsImpactAfterInstanceCleared() {
		// K
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("RhythmDrop"), "RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = rhythmDropPlayer(0.0, 1.0, params);
		assertEquals(1, tickSequenceCountingVfx(orch, player, 60, 0.0, 1.05));
		assertTrue(player.getActiveInstances().isEmpty());

		player.addInstance(new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("RhythmDrop")),
			StageObjectSystem.fromBlocks("t1", "T", List.of(new BlockPos(0, 64, 0))),
			0.0, 1.0, 1f, params));
		assertEquals(1, tickSequenceCountingVfx(orch, player, 60, 0.0, 0.5),
			"new playthrough must re-arm");
	}

	@Test
	void sameDocumentTimeContinuousSampleIsDeterministic() {
		// L
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("Pulse"), "Pulse", 1.0, 0.3);
		BlockInfluenceOrchestrator a = new BlockInfluenceOrchestrator();
		BlockInfluenceOrchestrator b = new BlockInfluenceOrchestrator();
		AnimationPlayer pa = pulsePlayer(0.0, 1.0, params);
		AnimationPlayer pb = pulsePlayer(0.0, 1.0, params);
		tickSequenceCountingVfx(a, pa, 60, 0.0, 0.3);
		tickSequenceCountingVfx(b, pb, 60, 0.0, 0.3);
		float scaleA = a.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		float scaleB = b.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		assertEquals(scaleA, scaleB, 1e-5f);
	}

	@Test
	void manualAndLockedOriginPreserveImpactFields() {
		// M
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			baseAnimateParams("Pulse"), "Pulse", 0.8, 0.2);
		params.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		TimelineAnimationEvent manual = new TimelineAnimationEvent(
			"m1", 1.0, 0.8, "Pulse", "obj", 1f, params);
		assertEquals(ImpactAnchorMode.MUSICAL_IMPACT, ImpactAnchorTiming.modeOf(manual.getParameters()));

		Map<String, Object> lockedParams = new HashMap<>(params);
		lockedParams.put("eventOrigin", TimelineEventOrigin.USER_EDITED.name());
		var roundTrip = StageEventPayloadCodec.encode(StageEventPayloadCodec.decode(lockedParams));
		assertEquals(0.2, ((Number) roundTrip.get(ImpactAnchorTiming.KEY_OFFSET)).doubleValue(), 1e-9);
		assertEquals(TimelineEventOrigin.USER_EDITED.name(), String.valueOf(roundTrip.get("eventOrigin")));
	}

	@Test
	void unsupportedPresetDoesNotReceiveMusicalSemantics() {
		Map<String, Object> attempted = Map.of(
			ImpactAnchorTiming.KEY_MODE, ImpactAnchorMode.MUSICAL_IMPACT.name(),
			ImpactAnchorTiming.KEY_OFFSET, 0.3
		);
		assertFalse(ImpactAnchorTiming.usesMusicalImpact("BlockDrop", attempted));
		assertEquals(
			0.3f,
			ImpactPhaseMapper.remapAuthoredPhase(0.3f, "BlockDrop", attempted, 1.0),
			1e-6f);
		assertThrows(IllegalArgumentException.class, () ->
			ImpactAnchorTiming.validateAndNormalize("BlockDrop", 1.0, ImpactAnchorMode.MUSICAL_IMPACT, 0.3));
	}

	@Test
	void impactVfxTrackerMusicalCrossingUsesDocumentTime() {
		Map<String, Object> params = ImpactAnchorConfig.withMusicalImpact(
			Map.of("impactVfxKind", "rhythm_impact"), "RhythmDrop", 1.0, 0.4);
		var preset = BlockInfluencePresets.get("RhythmDrop");
		var target = StageObjectSystem.fromBlocks("t1", "T", List.of(new BlockPos(0, 64, 0)));
		var instance = new EngineAnimationInstance(
			new AnimationDefinition(preset), target, 0.0, 1.0, 1f, params);
		var ctx = new com.beatblock.engine.EffectContext(Vec3d.ZERO, params);
		ImpactVfxTracker tracker = new ImpactVfxTracker();

		InfluenceFrame frame = new InfluenceFrame();
		tracker.contribute("k", instance, preset, frame, 0.3f, 0.2f, 0.3, 0.2, ctx);
		assertTrue(frame.getVfxTriggers().isEmpty());

		frame = new InfluenceFrame();
		tracker.contribute("k", instance, preset, frame, 0.45f, 0.3f, 0.45, 0.3, ctx);
		assertEquals(1, frame.getVfxTriggers().size());
		assertEquals(0.4, frame.getVfxTriggers().getFirst().timeSeconds(), 1e-9);

		tracker.syncSeek("k", instance, preset, 0.1, ctx);
		assertFalse(tracker.hasFired("k"));
		tracker.syncSeek("k", instance, preset, 0.5, ctx);
		assertTrue(tracker.hasFired("k"));
		frame = new InfluenceFrame();
		tracker.contribute("k", instance, preset, frame, 0.55f, 0.5f, 0.55, 0.5, ctx);
		assertTrue(frame.getVfxTriggers().isEmpty(), "armed seek must not spawn");
	}

	private static Map<String, Object> baseAnimateParams(String animationType) {
		Map<String, Object> map = new HashMap<>();
		map.put("actionMode", "ANIMATE");
		map.put("animationType", animationType);
		map.put("targetObject", "obj");
		map.put("energy", 1f);
		map.put("durationSeconds", 1.0);
		map.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		map.put("impactVfxKind", "rhythm_impact");
		return map;
	}

	private static AnimationPlayer pulsePlayer(double start, double end, Map<String, Object> params) {
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("Pulse")),
			StageObjectSystem.fromBlocks("p1", "Pulse", List.of(new BlockPos(1, 64, 1))),
			start, end, 1f, params));
		return player;
	}

	private static AnimationPlayer rhythmDropPlayer(double start, double end, Map<String, Object> params) {
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("RhythmDrop")),
			StageObjectSystem.fromBlocks("d1", "Drop", List.of(new BlockPos(0, 64, 0))),
			start, end, 1f, params));
		return player;
	}

	private static int tickSequenceCountingVfx(
		BlockInfluenceOrchestrator orch,
		AnimationPlayer player,
		int fps,
		double fromInclusive,
		double toInclusive
	) {
		double dt = 1.0 / fps;
		int total = 0;
		for (double t = fromInclusive; t <= toInclusive + 1e-12; t += dt) {
			orch.tick(Math.min(t, toInclusive), player, null, null, WorldMutationSink.NO_OP);
			total += orch.getLastFrame().getVfxTriggers().size();
		}
		return total;
	}
}
