package com.beatblock.timeline.command;

import com.beatblock.client.MutationOutcome;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.client.export.VideoExportSyncFixtures;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.ResolvedStageState;
import com.beatblock.timeline.playback.StageStateResolver;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.3 — BUILD progress semantics (BB-248) and Applied world-write proof (BB-239).
 */
class Phase163CloseoutRegressionTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	@Test
	void laterDissolveDoesNotReuseEarlierBuildOrderWithFinalProgress() {
		CompiledTimelineSnapshot program = compileBuildThenDissolve();
		// Mid-dissolve: progress belongs to dissolve event; required blocks = remaining visible.
		ResolvedStageState midDissolve = StageStateResolver.resolve(program, 12.5);
		BuildProgressDigest progress = midDissolve.buildProgress().get("wall");
		assertNotNull(progress);
		assertEquals("dissolve-wall", progress.eventId());
		assertTrue(progress.completedBlockCount() > 0);
		assertTrue(progress.completedBlockCount() < progress.totalBlockCount());

		int expectedVisible = progress.totalBlockCount() - progress.completedBlockCount();
		assertEquals(expectedVisible, midDissolve.requiredBuildBlockPositions().size(),
			"required blocks must use dissolve remaining, not completed prefix of prior BUILD (BB-248)");

		// Winning digest eventId must not match the earlier BUILD event.
		assertNotEquals("build-wall", progress.eventId());
	}

	@Test
	void dissolveVisibleHashDiffersFromProcessedPrefix() {
		CompiledTimelineSnapshot program = compileBuildThenDissolve();
		PlaybackStateDigest mid = PlaybackStateDigest.reconstructAt(program, 12.5);
		BuildProgressDigest progress = mid.buildProgress().get("wall");
		assertNotNull(progress);

		// Find dissolve compiled order and prove hash is remaining suffix, not processed prefix.
		var dissolveEvent = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "dissolve-wall".equals(c.event().getEventId()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(dissolveEvent);
		String prefixHash = BuildProgressDigest.hashVisiblePrefix(ordered, progress.completedBlockCount());
		String visibleHash = BuildProgressDigest.hashBlocks(
			BuildProgressDigest.visibleBlocks(ordered, progress.completedBlockCount(), true));
		assertEquals(visibleHash, progress.visibleBlockHash());
		assertNotEquals(prefixHash, progress.visibleBlockHash(),
			"dissolve visible hash must not equal processed-prefix hash (BB-248)");
	}

	@Test
	void theorySelfCompareIsNotAppliedBuildProof() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase163-theory.mp4"), 1920, 1080, 60, 0.0, 20.0, false);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);

		ExportStageStateApplier.ApplyVerification labelsOnly =
			ExportStageStateApplier.verifyDigestAlignment(
				program, frame, frame.stageState().stageStates(), 0);
		assertFalse(labelsOnly.aligned(), "Expected BUILD without Applied digests is UNVERIFIED (BB-250)");
		assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, labelsOnly.buildAlignment());
		assertFalse(labelsOnly.buildProgressAppliedVerified());

		MutationReceipt failed = MutationReceipt.fromCounts(3, 0, 0, 0, 3);
		assertEquals(MutationOutcome.FAILED, failed.outcome());
		ExportStageStateApplier.ApplyVerification appliedGate =
			ExportStageStateApplier.verifyDigestAlignment(
				program, frame, frame.stageState().stageStates(), 0, null, failed);
		assertFalse(appliedGate.aligned());
		assertEquals(ExportStageStateApplier.BuildAlignment.MISMATCH, appliedGate.buildAlignment());
		assertFalse(appliedGate.buildProgressAppliedVerified());
	}

	@Test
	void appliedBuildProgressMustMatchExpected() {
		CompiledTimelineSnapshot program = VideoExportSyncFixtures.tenSecondShowcase();
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase163-applied.mp4"), 1920, 1080, 60, 0.0, 20.0, false);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 600);
		Map<String, BuildProgressDigest> expected = frame.stageState().buildProgress();
		assertFalse(expected.isEmpty());

		ExportStageStateApplier.ApplyVerification ok =
			ExportStageStateApplier.verifyDigestAlignment(
				program, frame, frame.stageState().stageStates(), 0, expected, MutationReceipt.noOp());
		assertTrue(ok.aligned());
		assertTrue(ok.buildProgressAppliedVerified());

		Map<String, BuildProgressDigest> wrong = Map.of(
			"stage-main", new BuildProgressDigest("stage-main", "wrong", 0, 1, "00000000"));
		ExportStageStateApplier.ApplyVerification bad =
			ExportStageStateApplier.verifyDigestAlignment(
				program, frame, frame.stageState().stageStates(), 0, wrong, null);
		assertFalse(bad.aligned());
	}

	@Test
	void requiredBlocksOnlyComeFromWinningEvent() {
		CompiledTimelineSnapshot program = compileBuildThenDissolve();
		ResolvedStageState afterBuild = StageStateResolver.resolve(program, 7.0);
		ResolvedStageState afterDissolveDone = StageStateResolver.resolve(program, 14.0);

		assertTrue(afterBuild.requiredBuildBlockPositions().size() > 0);
		assertTrue(afterDissolveDone.buildProgress().containsKey("wall"));
		assertEquals("dissolve-wall", afterDissolveDone.buildProgress().get("wall").eventId());
		assertEquals(0, afterDissolveDone.requiredBuildBlockPositions().size(),
			"fully dissolved target should require no visible build blocks");

		Set<BlockPos> midVisible = new HashSet<>(
			StageStateResolver.resolve(program, 12.5).requiredBuildBlockPositions());
		Set<BlockPos> buildVisible = new HashSet<>(afterBuild.requiredBuildBlockPositions());
		// Mid-dissolve remaining set must not equal the earlier BUILD revealed set blindly.
		assertNotEquals(buildVisible, midVisible);
	}

	private static CompiledTimelineSnapshot compileBuildThenDissolve() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		timeline.setMetadata("bpm", 120.0);

		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			blocks.add(new BlockPos(i, 64, 0));
		}
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("wall", "Wall", blocks));

		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build-wall", 5.0, 2.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"animationType", "Pulse",
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 2.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"dissolve-wall", 12.0, 2.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"animationType", "Pulse",
				"targetObject", "wall",
				"buildMode", "wall",
				"buildDissolve", true,
				"durationSeconds", 2.0)));

		for (double t = 0.0; t <= 20.0; t += 0.5) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}
		return TimelineCompiler.compile(timeline, engine, null);
	}
}
