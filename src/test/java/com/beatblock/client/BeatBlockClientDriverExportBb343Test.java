package com.beatblock.client;

import com.beatblock.audio.MusicPlayer;
import com.beatblock.client.export.ExportPresentationSnapshot;
import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.impact.ImpactAnchorConfig;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AE.1.2 R1 BB-343 — real export path cross-frame Impact.
 * {@code VideoExportFrameSampler → prepareExportFrameFromState → Influence}.
 */
class BeatBlockClientDriverExportBb343Test {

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
		timeline.setDurationSeconds(4.0);
		timeline.setMetadata("audioPath", "x.wav");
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
	void exportCrossFrameShortImpactFiresOnceViaPrepareExportFrameFromState() {
		// Start 0.97, duration 0.025 → End 0.995; Impact offset 0.02 → Impact 0.99
		Map<String, Object> params = musical("RhythmDrop", 0.025, 0.02);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"cross-frame", 0.97, 0.025, "RhythmDrop", "stage", 1f, params));

		CompiledTimelineSnapshot frozen = TimelineCompiler.compile(timeline, engine, null);
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/ae12-r1-bb343.mp4"), 640, 360, 30, 0.0, 2.0, false);

		ExportPresentationSnapshot snap = BeatBlockClientDriver.beginExportPresentation();
		BeatBlockClientDriver.seedExportRangeStart(0.0);

		// Frame 29 @ 30fps ≈ 0.9667 — before Impact; establishes previous sample.
		var prevFrame = VideoExportFrameSampler.sample(frozen, settings, 29);
		assertEquals(29.0 / 30.0, prevFrame.timelineTimeSeconds(), 1e-9);
		BeatBlockClientDriver.prepareExportFrameFromState(frozen, prevFrame);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"pre-Impact export frame must not fire");

		// Frame 30 @ 30fps = 1.0 — after End; EXPORT_RECONSTRUCT must still schedule.
		var currFrame = VideoExportFrameSampler.sample(frozen, settings, 30);
		assertEquals(1.0, currFrame.timelineTimeSeconds(), 1e-9);
		BeatBlockClientDriver.prepareExportFrameFromState(frozen, currFrame);
		assertEquals(1, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"cross-frame Impact must fire exactly once");
		assertTrue(engine.getLastInfluenceFrame().getAnimatedBlocks().isEmpty()
				|| !engine.getAnimationPlayer().hasActiveInstances(),
			"ended continuous pose must not remain active after End");

		// Next export frame must not re-fire.
		var nextFrame = VideoExportFrameSampler.sample(frozen, settings, 31);
		BeatBlockClientDriver.prepareExportFrameFromState(frozen, nextFrame);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"next export frame must not reissue Impact");

		BeatBlockClientDriver.endExportPresentation(snap);

		// Ordinary Seek must not reissue historical Impact.
		engine.clear();
		BeatBlockClientDriver.startDriving();
		editor.getPlaybackSession().seek(1.0);
		BeatBlockClientDriver.sampleInfluenceForTests(1.0, PlaybackExecutionMode.REALTIME_PLAYBACK);
		assertEquals(0, engine.getLastInfluenceFrame().getVfxTriggers().size(),
			"Seek must not reissue historical Impact");
	}

	private static Map<String, Object> musical(String type, double duration, double offset) {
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
}
