package com.beatblock.timeline.impact;

import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.SeekMode;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.2 Phase A — BB-343 export cross-frame TRANSIENT Impact scheduling.
 */
class ImpactExportReconstructAe12Test {

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void exportReconstructSchedulesShortImpactEndedBeforeCurrentSample() {
		CompiledTimelineSnapshot program = compiledShortDrop("cross-frame", 0.97, 0.025, 0.02);

		PlaybackEngine reconstruct = new PlaybackEngine();
		reconstruct.load(program);
		List<String> reconstructIds = new ArrayList<>();
		reconstruct.seek(1.0, SeekMode.RECONSTRUCT_STATE,
			(c, e) -> reconstructIds.add(e.getEventId()), null);
		assertTrue(reconstructIds.isEmpty(), "ended TRANSIENT must not schedule under RECONSTRUCT_STATE");

		PlaybackEngine export = new PlaybackEngine();
		export.load(program);
		List<String> exportIds = new ArrayList<>();
		export.seek(1.0, SeekMode.EXPORT_RECONSTRUCT, 0.9667,
			(c, e) -> exportIds.add(e.getEventId()), null);
		assertEquals(List.of("cross-frame"), exportIds);
	}

	@Test
	void videoExportFrameSamplerPathKeepsShortEventDigestStable() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"tower", "Tower", List.of(new BlockPos(0, 64, 0))));
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(2.0);
		timeline.setMetadata("audioPath", "x.wav");
		Map<String, Object> params = musical("RhythmDrop", 0.025, 0.02);
		params.put("targetObject", "tower");
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"sampler-cross", 0.97, 0.025, "RhythmDrop", "tower", 1f, params));
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		assertFalse(program.compiledStageEvents().isEmpty());

		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/ae12-bb343.mp4"), 640, 360, 30, 0.0, 2.0, false);
		// Frame at t≈1.0 (index 30 @ 30fps) — event already ended at 0.995.
		var frame = VideoExportFrameSampler.sample(program, settings, 30);
		assertEquals(1.0, frame.timelineTimeSeconds(), 1e-9);

		PlaybackEngine pe = new PlaybackEngine();
		pe.load(program);
		List<String> ids = new ArrayList<>();
		double previous = 1.0 - (1.0 / 30.0);
		pe.seek(frame.timelineTimeSeconds(), SeekMode.EXPORT_RECONSTRUCT, previous,
			(c, e) -> ids.add(e.getEventId()), null);
		assertEquals(List.of("sampler-cross"), ids,
			"sampler frame time + previous dt must still schedule ended short Impact");
	}

	@Test
	void exportFrameInfluenceFiresOnceWhenInstanceScheduledAcrossEnd() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		Map<String, Object> params = musical("RhythmDrop", 0.025, 0.02);
		var instance = new com.beatblock.engine.EngineAnimationInstance(
			new com.beatblock.engine.AnimationDefinition(
				com.beatblock.engine.influence.BlockInfluencePresets.get("RhythmDrop")),
			StageObjectSystem.fromBlocks("t1", "T", List.of(new BlockPos(0, 64, 0))),
			0.97, 0.995, 1f, params, "inf-cross");

		engine.beginExportFrame(0.9667);
		engine.getAnimationPlayer().addInstance(instance);
		engine.tick(1.0, null, WorldMutationSink.NO_OP, InfluenceSamplingIntent.EXPORT_FRAME);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"once instance is scheduled, EXPORT_FRAME must still fire the crossed Impact");
	}

	private static CompiledTimelineSnapshot compiledShortDrop(
		String id, double start, double duration, double offset
	) {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"tower", "Tower", List.of(new BlockPos(0, 64, 0))));
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(2.0);
		timeline.setMetadata("audioPath", "x.wav");
		Map<String, Object> params = musical("RhythmDrop", duration, offset);
		params.put("targetObject", "tower");
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			id, start, duration, "RhythmDrop", "tower", 1f, params));
		return TimelineCompiler.compile(timeline, engine, null);
	}

	private static Map<String, Object> musical(String type, double duration, double offset) {
		Map<String, Object> map = new HashMap<>();
		map.put("actionMode", "ANIMATE");
		map.put("animationType", type);
		map.put("targetObject", "tower");
		map.put("energy", 1f);
		map.put("durationSeconds", duration);
		map.put("eventOrigin", TimelineEventOrigin.MANUAL.name());
		map.put("impactVfxKind", "rhythm_impact");
		return ImpactAnchorConfig.withMusicalImpact(map, type, duration, offset);
	}
}
