package com.beatblock.timeline.impact;

import com.beatblock.engine.AnimationDefinition;
import com.beatblock.engine.AnimationPlayer;
import com.beatblock.engine.EngineAnimationInstance;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.BlockInfluenceOrchestrator;
import com.beatblock.engine.influence.BlockInfluencePresets;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.engine.influence.PulseMotionStyle;
import com.beatblock.timeline.TimelineEventOrigin;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.2 Drop & Pulse motion quality forced matrix (orchestrator path).
 */
class ImpactMotionQualityAe12Test {

	@Test
	void musicalDropContactIsBaselineAndDoesNotPenetrate() {
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = dropPlayer(0.0, 1.0, params, 1f);

		orch.tick(0.4, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		var atImpact = orch.getLastFrame().getAnimatedBlocks().values().iterator().next();
		assertEquals(64.0, atImpact.getPosition().y, 1e-4);
		assertEquals(1f, atImpact.getScale(), 1e-4f);

		for (double t = 0.0; t < 1.0 - 1e-9; t += 1.0 / 60) {
			orch.tick(t, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			var blocks = orch.getLastFrame().getAnimatedBlocks();
			if (blocks.isEmpty()) {
				continue;
			}
			var block = blocks.values().iterator().next();
			// Rendered bottom = position.y + 0.5*(1-scale) under center-scale + bottom-anchor.
			double renderedBottom = block.getPosition().y + 0.5 * (1.0 - block.getScale());
			assertTrue(renderedBottom >= 64.0 - 1e-4, "no penetrate at t=" + t);
		}

		orch.tick(0.999, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		var atEnd = orch.getLastFrame().getAnimatedBlocks().values().iterator().next();
		assertEquals(64.0, atEnd.getPosition().y, 1e-3);
		assertEquals(1f, atEnd.getScale(), 2e-2f);
	}

	@Test
	void zeroAnticipationDropStartsAtContact() {
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.0);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = dropPlayer(0.0, 1.0, params, 1f);
		orch.tick(0.0, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		var block = orch.getLastFrame().getAnimatedBlocks().values().iterator().next();
		assertEquals(64.0, block.getPosition().y, 1e-4);
		assertEquals(1f, block.getScale(), 1e-4f);
	}

	@Test
	void musicalPulseStylesPeakAtImpactAndSettle() {
		for (PulseMotionStyle style : PulseMotionStyle.values()) {
			Map<String, Object> params = musical("Pulse", 1.0, 0.3);
			params.put(PulseMotionStyle.KEY, style.name());
			BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
			AnimationPlayer player = pulsePlayer(0.0, 1.0, params, 1f);

			orch.tick(0.15, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			float before = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
			orch.tick(0.3, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			float at = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
			orch.tick(0.999, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
			float end = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();

			assertTrue(at > before, style + " peaks at impact");
			assertEquals(1.3f, at, 1e-3f, style + " peak scale");
			assertEquals(1f, end, 2e-2f, style + " settles");
		}
	}

	@Test
	void energyScalesAmplitudeNotImpactTime() {
		Map<String, Object> lowParams = musical("Pulse", 1.0, 0.4);
		Map<String, Object> highParams = musical("Pulse", 1.0, 0.4);
		BlockInfluenceOrchestrator orchLow = new BlockInfluenceOrchestrator();
		BlockInfluenceOrchestrator orchHigh = new BlockInfluenceOrchestrator();
		orchLow.tick(0.4, pulsePlayer(0.0, 1.0, lowParams, 0.5f), null, null, WorldMutationSink.NO_OP);
		orchHigh.tick(0.4, pulsePlayer(0.0, 1.0, highParams, 1f), null, null, WorldMutationSink.NO_OP);
		float low = orchLow.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		float high = orchHigh.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		assertTrue(high > low);

		BlockInfluenceOrchestrator orchDrop = new BlockInfluenceOrchestrator();
		orchDrop.tick(0.4, dropPlayer(0.0, 1.0, musical("RhythmDrop", 1.0, 0.4), 0.5f),
			null, null, WorldMutationSink.NO_OP);
		assertEquals(64.0,
			orchDrop.getLastFrame().getAnimatedBlocks().values().iterator().next().getPosition().y,
			1e-4);
	}

	@Test
	void sameDocumentTimeIsDeterministicAt30_60_120() {
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.37);
		double sample = 0.55;
		double y30 = sampleAtFps(params, sample, 30);
		double y60 = sampleAtFps(params, sample, 60);
		double y120 = sampleAtFps(params, sample, 120);
		assertEquals(y60, y30, 1e-5);
		assertEquals(y60, y120, 1e-5);
	}

	@Test
	void seekPreviewExportSameDocumentTimePose() {
		Map<String, Object> params = musical("Pulse", 1.0, 0.25);
		params.put(PulseMotionStyle.KEY, PulseMotionStyle.SOFT.name());
		double t = 0.25;

		BlockInfluenceOrchestrator seek = new BlockInfluenceOrchestrator();
		seek.resetPlayRound(t);
		seek.tick(t, pulsePlayer(0.0, 1.0, params, 1f), null, null, WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.SEEK_POSE);
		float seekScale = seek.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();

		BlockInfluenceOrchestrator play = new BlockInfluenceOrchestrator();
		play.tick(t, pulsePlayer(0.0, 1.0, params, 1f), null, null, WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.CONTINUOUS_PLAY);
		float playScale = play.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();

		BlockInfluenceOrchestrator export = new BlockInfluenceOrchestrator();
		export.beginExportFrame(t - 1e-9);
		export.tick(t, pulsePlayer(0.0, 1.0, params, 1f), null, null, WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.EXPORT_FRAME);
		float exportScale = export.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();

		assertEquals(seekScale, playScale, 1e-5f);
		assertEquals(playScale, exportScale, 1e-5f);
	}

	@Test
	void shortReleaseRemainsStable() {
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.99);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = dropPlayer(0.0, 1.0, params, 1f);
		orch.tick(0.995, player, null, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.CONTINUOUS_PLAY);
		double y = orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getPosition().y;
		assertTrue(y >= 64.0 - 1e-4);
		assertTrue(Double.isFinite(y));
	}

	@Test
	void legacyDropAndPulseUnchangedByMusicalCurves() {
		Map<String, Object> legacyDrop = base("RhythmDrop");
		Map<String, Object> legacyPulse = base("Pulse");
		BlockInfluenceOrchestrator dropOrch = new BlockInfluenceOrchestrator();
		dropOrch.tick(0.5, dropPlayer(0.0, 1.0, legacyDrop, 1f), null, null, WorldMutationSink.NO_OP);
		double dropY = dropOrch.getLastFrame().getAnimatedBlocks().values().iterator().next().getPosition().y;
		assertTrue(dropY > 64.0, "Legacy RhythmDrop still uses gravity remaining height");

		BlockInfluenceOrchestrator pulseOrch = new BlockInfluenceOrchestrator();
		pulseOrch.tick(0.5, pulsePlayer(0.0, 1.0, legacyPulse, 1f), null, null, WorldMutationSink.NO_OP);
		float scale = pulseOrch.getLastFrame().getAnimatedBlocks().values().iterator().next().getScale();
		assertEquals(1.3f, scale, 1e-3f, "Legacy Pulse still peaks mid-window via SINE_BUMP");
	}

	@Test
	void seekDoesNotSpawnHistoricalImpactVfx() {
		Map<String, Object> params = musical("RhythmDrop", 1.0, 0.4);
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		orch.resetPlayRound(0.7);
		orch.tick(0.7, dropPlayer(0.0, 1.0, params, 1f), null, null, WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.SEEK_POSE);
		assertEquals(0, orch.getLastFrame().getVfxTriggers().size());
	}

	private static double sampleAtFps(Map<String, Object> params, double sampleTime, int fps) {
		BlockInfluenceOrchestrator orch = new BlockInfluenceOrchestrator();
		AnimationPlayer player = dropPlayer(0.0, 1.0, params, 1f);
		double dt = 1.0 / fps;
		for (double t = 0.0; t < sampleTime; t += dt) {
			orch.tick(t, player, null, null, WorldMutationSink.NO_OP,
				InfluenceSamplingIntent.CONTINUOUS_PLAY);
		}
		orch.tick(sampleTime, player, null, null, WorldMutationSink.NO_OP,
			InfluenceSamplingIntent.CONTINUOUS_PLAY);
		return orch.getLastFrame().getAnimatedBlocks().values().iterator().next().getPosition().y;
	}

	private static AnimationPlayer dropPlayer(
		double start, double end, Map<String, Object> params, float energy
	) {
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("RhythmDrop")),
			StageObjectSystem.fromBlocks("d1", "Drop", List.of(new BlockPos(0, 64, 0))),
			start, end, energy, params));
		return player;
	}

	private static AnimationPlayer pulsePlayer(
		double start, double end, Map<String, Object> params, float energy
	) {
		AnimationPlayer player = new AnimationPlayer();
		player.addInstance(new EngineAnimationInstance(
			new AnimationDefinition(BlockInfluencePresets.get("Pulse")),
			StageObjectSystem.fromBlocks("p1", "Pulse", List.of(new BlockPos(1, 64, 1))),
			start, end, energy, params));
		return player;
	}

	private static Map<String, Object> musical(String type, double duration, double offset) {
		return ImpactAnchorConfig.withMusicalImpact(base(type), type, duration, offset);
	}

	private static Map<String, Object> base(String animationType) {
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
}
