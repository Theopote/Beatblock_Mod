package com.beatblock.phase166;

import com.beatblock.audio.StemMixer;
import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.LayerVisibilityState;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.BuildOpKind;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.BuildWorldProgressSampler;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.6 Wave A regressions for BB-285～BB-289.
 */
class Phase166WaveARegressionTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	// --- BB-285 ---

	@Test
	void noAudioMixDoesNotCaptureOrOverwriteUserMasterGain() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.8f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 1.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.8f, mixer.masterGain(), 1e-6,
			"no AudioMix must not re-apply a captured baseline over user volume (BB-285)");
	}

	@Test
	void releasingAudioMixRestoresOnlyOwnedChannelsToBaseline() {
		StemMixer mixer = new StemMixer();
		assertTrue(mixer.applyResolvedGains(0.8f, Map.of()));
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.3f, 0));
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(List.of(master), 2.0);
		presentation.applyResolved(active, 2.0, PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.3f, mixer.masterGain(), 1e-6);

		presentation.applyResolved(ActiveGlobalEffectState.empty(), 3.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.8f, mixer.masterGain(), 1e-6,
			"dropping AudioMix ownership must restore session baseline master (BB-285)");
	}

	// --- BB-288 ---

	@Test
	void layerRevealUnfinishedCellsExpectBaselineNotCaptured() {
		CompiledTimelineSnapshot program = compileLayerReveal();
		double mid = 6.0; // reveal 5..7 → ~50%
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, mid);
		assertFalse(expected.isEmpty());
		BuildProgressDigest dig = expected.values().iterator().next();
		int done = dig.completedBlockCount();
		assertTrue(done > 0 && done < dig.totalBlockCount(),
			"need partial reveal, got " + done + "/" + dig.totalBlockCount());

		CompiledStageEvent compiled = BuildWorldProgressSampler.findCompiledByEventId(program, dig.eventId());
		assertNotNull(compiled);
		assertEquals(BuildOpKind.LAYER_REVEAL, BuildOpKind.resolve(compiled));
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		Map<BlockPos, BlockState> captured = compiled.buildLayer().capturedStates();

		Map<BlockPos, BlockState> baseline = new HashMap<>();
		Map<BlockPos, BlockState> correctWorld = new HashMap<>();
		Map<BlockPos, BlockState> wrongWorld = new HashMap<>();
		for (int i = 0; i < ordered.size(); i++) {
			BlockPos pos = ordered.get(i);
			baseline.put(pos, Blocks.AIR.getDefaultState());
			BlockState revealed = captured.get(pos);
			correctWorld.put(pos, i < done ? revealed : Blocks.AIR.getDefaultState());
			// Wrong: unfinished also looks like captured material
			wrongWorld.put(pos, revealed);
		}

		assertTrue(BuildWorldProgressSampler.verifyFullRegion(
			program, mid, correctWorld::get, baseline).verified());
		assertEquals(
			BuildWorldProgressSampler.RegionAlignment.MISMATCH,
			BuildWorldProgressSampler.verifyFullRegion(program, mid, wrongWorld::get, baseline).alignment(),
			"unfinished LAYER_REVEAL must not require captured material (BB-288)");
	}

	@Test
	void layerRevealMissingBaselineIsUnverified() {
		CompiledTimelineSnapshot program = compileLayerReveal();
		double mid = 6.0;
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, mid);
		BuildProgressDigest dig = expected.values().iterator().next();
		CompiledStageEvent compiled = BuildWorldProgressSampler.findCompiledByEventId(program, dig.eventId());
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		int done = dig.completedBlockCount();
		Map<BlockPos, BlockState> world = new HashMap<>();
		Map<BlockPos, BlockState> captured = compiled.buildLayer().capturedStates();
		for (int i = 0; i < ordered.size(); i++) {
			world.put(ordered.get(i), i < done ? captured.get(ordered.get(i)) : Blocks.AIR.getDefaultState());
		}
		assertEquals(
			BuildWorldProgressSampler.RegionAlignment.UNVERIFIED,
			BuildWorldProgressSampler.verifyFullRegion(program, mid, world::get, Map.of()).alignment());
	}

	// --- BB-289 ---

	@Test
	void structuralFailuresAreTypedNotStringMatched() {
		CompiledTimelineSnapshot program = ReferenceShowV1.compileProgram();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 15.0);
		MutationReceipt bad = MutationReceipt.fromCounts(4, 1, 0, 0, 3);
		ExportStageStateApplier.ApplyVerification verification =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				10,
				null,
				bad);
		assertTrue(verification.isStructuralFailure());
		assertEquals(ExportStageStateApplier.VerificationFailure.MUTATION_FAILED, verification.failure());
		assertFalse(verification.aligned());
	}

	@Test
	void prefixDigestMismatchIsNotStructural() {
		CompiledTimelineSnapshot program = compileTenBlockPlace();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 5.8);
		Map<String, BuildProgressDigest> expected =
			frame.stageState() != null ? frame.stageState().buildProgress() : Map.of();
		Map<String, BuildProgressDigest> drifted = new LinkedHashMap<>(expected);
		if (!drifted.isEmpty()) {
			BuildProgressDigest first = drifted.values().iterator().next();
			drifted.put(drifted.keySet().iterator().next(),
				new BuildProgressDigest(first.targetId(), first.eventId(), 0, first.totalBlockCount(), "deadbeef"));
		}
		ExportStageStateApplier.ApplyVerification verification =
			ExportStageStateApplier.verifyDigestAlignment(
				program,
				frame,
				frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				10,
				drifted,
				MutationReceipt.noOp());
		assertFalse(verification.isStructuralFailure());
		assertEquals(ExportStageStateApplier.VerificationFailure.PREFIX_DIGEST_MISMATCH, verification.failure());
	}

	private static CompiledTimelineSnapshot compileLayerReveal() {
		List<BlockPos> blocks = new ArrayList<>();
		Map<BlockPos, BlockState> captured = new LinkedHashMap<>();
		for (int i = 0; i < 10; i++) {
			BlockPos pos = new BlockPos(i, 80, 0);
			blocks.add(pos);
			captured.put(pos, Blocks.GOLD_BLOCK.getDefaultState());
		}
		BlockAnimationEngine engine = new BlockAnimationEngine();
		var stage = StageObjectSystem.fromBlocks("reveal-wall", "Reveal", blocks);
		engine.getStageObjectSystem().register(stage);
		BuildLayerManager layers = engine.getBuildLayerManager();
		layers.registerRestored(new BuildLayer(
			"reveal-layer", "Reveal", stage, LayerVisibilityState.FREE_HIDDEN, captured, null));

		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		timeline.setMetadata("bpm", 120.0);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"reveal-wall", 5.0, 2.0, "Pulse", "reveal-wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
				"targetObject", "reveal-wall",
				"layerId", "reveal-layer",
				"buildMode", "wall",
				"durationSeconds", 2.0)));
		for (double t = 0.0; t <= 20.0; t += 0.5) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}
		return TimelineCompiler.compile(timeline, engine, layers);
	}

	private static CompiledTimelineSnapshot compileTenBlockPlace() {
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
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 2.0)));
		for (double t = 0.0; t <= 20.0; t += 0.5) {
			timeline.addFeatureEvent("kick", new com.beatblock.timeline.FeatureEvent(t, 1f));
		}
		return TimelineCompiler.compile(timeline, engine, null);
	}
}
