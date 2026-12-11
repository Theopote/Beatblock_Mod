package com.beatblock.timeline.command;

import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.client.MutationOutcome;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1.6.5 closeout regressions for BB-272～BB-284 (Final Closeout).
 */
class Phase165PresentationCloseoutRegressionTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	// --- BB-272: full-region BUILD verify ---

	@Test
	void residueAfterCorrectPrefixFailsFullRegionVerify() {
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		double time = 5.8;
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, time);
		assertFalse(expected.isEmpty());
		BuildProgressDigest exp = expected.values().iterator().next();
		int done = exp.completedBlockCount();
		assertTrue(done > 0 && done < exp.totalBlockCount(),
			"need partial progress for residue case, got " + done + "/" + exp.totalBlockCount());

		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);

		Map<BlockPos, BlockState> baseline = new HashMap<>();
		Map<BlockPos, BlockState> world = new HashMap<>();
		for (BlockPos pos : ordered) {
			baseline.put(pos, Blocks.AIR.getDefaultState());
			world.put(pos, Blocks.AIR.getDefaultState());
		}
		for (int i = 0; i < done; i++) {
			world.put(ordered.get(i), Blocks.DIAMOND_BLOCK.getDefaultState());
		}
		// Residue past the Expected prefix — prefix digest still matches Expected.
		int residueIndex = Math.min(ordered.size() - 1, done + 2);
		world.put(ordered.get(residueIndex), Blocks.STONE.getDefaultState());
		if (residueIndex + 1 < ordered.size()) {
			world.put(ordered.get(residueIndex + 1), Blocks.STONE.getDefaultState());
		}

		Map<String, BuildProgressDigest> applied = BuildWorldProgressSampler.sample(
			program, time, world::get);
		assertEquals(expected, applied, "prefix digest still matches Expected");

		BuildWorldProgressSampler.RegionVerification region =
			BuildWorldProgressSampler.verifyFullRegion(program, time, world::get, baseline);
		assertEquals(BuildWorldProgressSampler.RegionAlignment.MISMATCH, region.alignment());
		assertFalse(region.verified());
		assertNotNull(region.detail());
		assertTrue(region.detail().contains("baseline") || region.detail().contains("unfinished"));
	}

	@Test
	void unfinishedWrongBlockStateFailsFullRegionVerify() {
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, 5.8);
		int done = expected.values().iterator().next().completedBlockCount();

		Map<BlockPos, BlockState> baseline = new HashMap<>();
		Map<BlockPos, BlockState> world = new HashMap<>();
		for (BlockPos pos : ordered) {
			baseline.put(pos, Blocks.DIRT.getDefaultState());
			world.put(pos, Blocks.DIRT.getDefaultState());
		}
		for (int i = 0; i < done; i++) {
			world.put(ordered.get(i), Blocks.DIAMOND_BLOCK.getDefaultState());
		}
		world.put(ordered.get(done), Blocks.COBBLESTONE.getDefaultState());

		BuildWorldProgressSampler.RegionVerification region =
			BuildWorldProgressSampler.verifyFullRegion(program, 5.8, world::get, baseline);
		assertEquals(BuildWorldProgressSampler.RegionAlignment.MISMATCH, region.alignment());
	}

	@Test
	void missingBaselineYieldsUnverified() {
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		double time = 5.8;
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, time);
		int done = expected.values().iterator().next().completedBlockCount();
		assertTrue(done < 10, "need unfinished cells to require baseline");
		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		Map<BlockPos, BlockState> world = new HashMap<>();
		for (int i = 0; i < ordered.size(); i++) {
			world.put(ordered.get(i),
				i < done ? Blocks.DIAMOND_BLOCK.getDefaultState() : Blocks.AIR.getDefaultState());
		}
		// Prefix matches Desired but unfinished cells have no baseline entries.
		BuildWorldProgressSampler.RegionVerification region =
			BuildWorldProgressSampler.verifyFullRegion(program, time, world::get, Map.of());
		assertEquals(BuildWorldProgressSampler.RegionAlignment.UNVERIFIED, region.alignment());
	}

	@Test
	void fullRegionVerifiedWhenPrefixAndBaselineMatch() {
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, 5.8);
		int done = expected.values().iterator().next().completedBlockCount();
		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);

		Map<BlockPos, BlockState> baseline = new HashMap<>();
		Map<BlockPos, BlockState> world = new HashMap<>();
		for (BlockPos pos : ordered) {
			baseline.put(pos, Blocks.AIR.getDefaultState());
			world.put(pos, Blocks.AIR.getDefaultState());
		}
		for (int i = 0; i < done; i++) {
			world.put(ordered.get(i), Blocks.DIAMOND_BLOCK.getDefaultState());
		}
		assertTrue(BuildWorldProgressSampler.verifyFullRegion(
			program, 5.8, world::get, baseline).verified());
	}

	// --- BB-273: multi-channel AudioMix ---

	@Test
	void multiChannelAudioMixAllActiveOnSeek() {
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 2.0, new GlobalEventPayload.AudioMix("Master", "Master", 0.8f, 0));
		CompiledGlobalEvent bass = new CompiledGlobalEvent(
			"b", 4.0, new GlobalEventPayload.AudioMix("Bass", "Bass", 0.3f, 0));
		CompiledGlobalEvent high = new CompiledGlobalEvent(
			"h", 6.0, new GlobalEventPayload.AudioMix("High", "High", 0.6f, 0));
		ActiveGlobalEffectState at8 = ActiveGlobalEffectState.resolve(List.of(master, bass, high), 8.0);
		assertEquals(3, at8.audioMixByChannel().size());
		assertTrue(at8.audioMixByChannel().containsKey("master"));
		assertTrue(at8.audioMixByChannel().containsKey("bass"));
		assertTrue(at8.audioMixByChannel().containsKey("high"));
		assertEquals(0.8f,
			((GlobalEventPayload.AudioMix) at8.audioMixByChannel().get("master").payload()).volume(), 1e-6);
		assertEquals(0.3f,
			((GlobalEventPayload.AudioMix) at8.audioMixByChannel().get("bass").payload()).volume(), 1e-6);

		ActiveGlobalEffectState before = ActiveGlobalEffectState.resolve(List.of(master, bass, high), 1.0);
		assertTrue(before.audioMixByChannel().isEmpty());

		ExportVfxState vfx = ExportVfxState.resolve(List.of(master, bass, high), 8.0);
		assertEquals(3, vfx.activeAudioMixByChannel().size());
		String fp = vfx.fingerprint();
		assertTrue(fp.contains("bass="));
		assertTrue(fp.contains("high="));
		assertTrue(fp.contains("master="));
		// Stable channel sort in fingerprint.
		assertTrue(fp.indexOf("bass=") < fp.indexOf("high="));
		assertTrue(fp.indexOf("high=") < fp.indexOf("master=")
			|| fp.contains("audio=bass=") && fp.contains("|high=") && fp.contains("|master="));
	}

	@Test
	void environmentResetClearsAllAudioChannels() {
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.5f, 0));
		CompiledGlobalEvent bass = new CompiledGlobalEvent(
			"b", 2.0, new GlobalEventPayload.AudioMix("Bass", "bass", 0.2f, 0));
		CompiledGlobalEvent reset = new CompiledGlobalEvent(
			"r", 5.0, new GlobalEventPayload.EnvironmentReset("Reset"));
		ActiveGlobalEffectState after = ActiveGlobalEffectState.resolve(List.of(master, bass, reset), 6.0);
		assertTrue(after.audioMixByChannel().isEmpty());
		assertNull(after.weather());
		assertNull(after.environmentLighting());
	}

	// --- BB-275: weather ownership (no forced clear when inactive) ---

	@Test
	void syncStatefulWithoutWeatherDoesNotForceClear() {
		AtomicBoolean isolated = new AtomicBoolean(false);
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().build(),
			isolated::get
		);
		// No Minecraft world in unit tests — applyResolved must not throw when weather inactive.
		CompiledTimelineSnapshot emptyGlobals = TimelineCompiler.compile(Timeline.createDefault());
		presentation.syncStateful(emptyGlobals, 0.0);
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 0.0,
			PresentationStateCoordinator.ApplyScope.FULL);
	}

	@Test
	void legacyLightingHandledOnApplyResolved() {
		CompiledGlobalEvent legacy = new CompiledGlobalEvent(
			"L", 1.0, new GlobalEventPayload.Lighting("Warm", 1.2, 1f, 0.8f, 0.5f, 0));
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(List.of(legacy), 2.0);
		assertNotNull(active.environmentLighting());
		ExportVfxState export = ExportVfxState.resolve(List.of(legacy), 2.0);
		assertNotNull(export.activeEnvironmentLighting());
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().build(),
			() -> false
		);
		presentation.applyResolved(active, 2.0, PresentationStateCoordinator.ApplyScope.OVERLAYS_ONLY);
		presentation.restoreExportVfxOverlays(export, 2.0);
	}

	// --- BB-277: MutationReceipt contract ---

	@Test
	void illegalNoOpFailsStrictSuccess() {
		MutationReceipt illegal = new MutationReceipt(MutationOutcome.NO_OP, 100, 0, 0, 0, 0);
		assertFalse(illegal.hasConservedCounts());
		assertFalse(illegal.isStrictSuccess());
		assertTrue(illegal.hasUnresolvedWork());
	}

	@Test
	void fromCountsZeroRequestedWithLeftoversIsPartial() {
		MutationReceipt partial = MutationReceipt.fromCounts(0, 1, 0, 0, 0);
		assertEquals(MutationOutcome.PARTIAL, partial.outcome());
		assertFalse(partial.isStrictSuccess());
	}

	@Test
	void mergeDoesNotDropIllegalNoOpCounts() {
		MutationReceipt illegal = new MutationReceipt(MutationOutcome.NO_OP, 5, 2, 0, 0, 0);
		MutationReceipt applied = MutationReceipt.fromCounts(3, 3, 0, 0, 0);
		MutationReceipt merged = MutationReceipt.merge(illegal, applied);
		assertEquals(8, merged.requested());
		assertEquals(5, merged.applied());
		assertNotEquals(MutationOutcome.NO_OP, merged.outcome());
	}

	@Test
	void cleanNoOpStillMergesAway() {
		MutationReceipt merged = MutationReceipt.merge(
			MutationReceipt.noOp(), MutationReceipt.fromCounts(2, 2, 0, 0, 0));
		assertTrue(merged.isStrictSuccess());
		assertEquals(2, merged.requested());
	}

	// --- BB-278: Submitted naming ---

	@Test
	void submittedProgressApiExistsWithoutAppliedAlias() throws Exception {
		var method = com.beatblock.engine.BuildSequencer.class.getMethod("snapshotSubmittedProgress");
		assertNotNull(method);
		assertThrowsNoSuchMethod(
			com.beatblock.engine.BuildSequencer.class, "snapshotAppliedProgress");
		assertThrowsNoSuchMethod(
			com.beatblock.client.export.ExportPlaybackBridge.Host.class, "lastAppliedBuildProgress");
		assertNotNull(
			com.beatblock.client.export.ExportPlaybackBridge.Host.class
				.getMethod("lastSubmittedBuildProgress"));
	}

	// --- BB-279: Expected eventId lookup + unified progressKey ---

	@Test
	void progressKeyFallsBackToEventStableSequenceWhenTargetBlank() {
		assertEquals("event:42", BuildProgressDigest.progressKey("", 42L));
		assertEquals("event:7", BuildProgressDigest.progressKey(null, 7L));
		assertEquals("wall", BuildProgressDigest.progressKey("wall", 99L));

		CompiledTimelineSnapshot program = compileTenBlockBuild();
		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		assertEquals("wall", BuildProgressDigest.progressKey(compiled));
		BuildProgressDigest digest = BuildProgressDigest.fromProgram(program, 5.8).get("wall");
		assertNotNull(digest);
		assertEquals(compiled,
			BuildWorldProgressSampler.findCompiledByEventId(program, digest.eventId()));
		assertNull(BuildWorldProgressSampler.findCompiledByEventId(program, "missing-id"));
	}

	@Test
	void expectedAndAppliedShareProgressKeyViaEventId() {
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		double time = 5.8;
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, time);
		assertEquals(1, expected.size());
		String key = expected.keySet().iterator().next();
		assertEquals("wall", key);

		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		int done = expected.get(key).completedBlockCount();
		Map<BlockPos, BlockState> world = new HashMap<>();
		for (int i = 0; i < ordered.size(); i++) {
			world.put(ordered.get(i),
				i < done ? Blocks.DIAMOND_BLOCK.getDefaultState() : Blocks.AIR.getDefaultState());
		}
		Map<String, BuildProgressDigest> applied =
			BuildWorldProgressSampler.sample(program, time, world::get);
		assertEquals(expected.keySet(), applied.keySet());
		assertEquals(expected.get(key).eventId(), applied.get(key).eventId());
	}

	// --- BB-280: DISSOLVE unfinished cells use prior PLACE_BUILD material ---

	@Test
	void dissolveUnfinishedExpectsPriorPlaceMaterialNotSessionBaselineAlone() {
		CompiledTimelineSnapshot program = compileBuildThenDissolve();
		double midDissolve = 13.0;
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, midDissolve);
		BuildProgressDigest dig = expected.get("wall");
		assertNotNull(dig);
		assertEquals("dissolve-wall", dig.eventId());
		int done = dig.completedBlockCount();
		assertTrue(done > 0 && done < dig.totalBlockCount(),
			"need partial dissolve, got " + done + "/" + dig.totalBlockCount());

		CompiledStageEvent dissolve = BuildWorldProgressSampler.findCompiledByEventId(program, "dissolve-wall");
		assertNotNull(dissolve);
		assertEquals(com.beatblock.timeline.playback.BuildOpKind.DISSOLVE,
			com.beatblock.timeline.playback.BuildOpKind.resolve(dissolve));
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(dissolve);

		// Session baseline is AIR (wrong for unfinished dissolve after prior PLACE).
		Map<BlockPos, BlockState> baseline = new HashMap<>();
		Map<BlockPos, BlockState> wrongWorld = new HashMap<>();
		Map<BlockPos, BlockState> correctWorld = new HashMap<>();
		for (int i = 0; i < ordered.size(); i++) {
			BlockPos pos = ordered.get(i);
			baseline.put(pos, Blocks.AIR.getDefaultState());
			// Completed dissolve prefix → AIR; unfinished → must still be prior PLACE material.
			wrongWorld.put(pos, Blocks.AIR.getDefaultState());
			correctWorld.put(pos, i < done
				? Blocks.AIR.getDefaultState()
				: Blocks.DIAMOND_BLOCK.getDefaultState());
		}

		BuildWorldProgressSampler.RegionVerification wrong =
			BuildWorldProgressSampler.verifyFullRegion(program, midDissolve, wrongWorld::get, baseline);
		assertEquals(BuildWorldProgressSampler.RegionAlignment.MISMATCH, wrong.alignment(),
			"AIR unfinished must fail when prior PLACE material is expected");

		assertTrue(BuildWorldProgressSampler.verifyFullRegion(
			program, midDissolve, correctWorld::get, baseline).verified());
	}

	// --- BB-281/282: masterGain × stem + one-shot apply ---

	@Test
	void stemMixerMasterGainIsBusMultiplierInSnapshotAndApply() {
		com.beatblock.audio.StemMixer mixer = new com.beatblock.audio.StemMixer();
		assertEquals(1.0f, mixer.masterGain(), 1e-6);
		assertTrue(mixer.applyResolvedGains(0.5f, Map.of()));
		assertEquals(0.5f, mixer.masterGain(), 1e-6);
		assertEquals(0.5f, mixer.snapshotStemGains().get("master"), 1e-6);

		assertTrue(mixer.setStemVolume("master", 0.25f));
		assertEquals(0.25f, mixer.masterGain(), 1e-6);

		// Restore path consumes master key without treating it as a stem overwrite.
		mixer.restoreStemGains(Map.of("master", 0.8f));
		assertEquals(0.8f, mixer.masterGain(), 1e-6);
	}

	@Test
	void presentationAppliesAudioMixOnceViaResolvedGains() {
		com.beatblock.audio.StemMixer mixer = new com.beatblock.audio.StemMixer();
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		CompiledGlobalEvent master = new CompiledGlobalEvent(
			"m", 1.0, new GlobalEventPayload.AudioMix("Master", "master", 0.4f, 0));
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(List.of(master), 2.0);
		presentation.applyResolved(active, 2.0, PresentationStateCoordinator.ApplyScope.FULL);
		assertEquals(0.4f, mixer.masterGain(), 1e-6);
	}

	// --- BB-283: Baseline mixer generation / release ---

	@Test
	void stemGenerationBumpsOnClearAndDiscardBaselineIsSafe() {
		com.beatblock.audio.StemMixer mixer = new com.beatblock.audio.StemMixer();
		long gen0 = mixer.stemGeneration();
		mixer.clearStems();
		assertTrue(mixer.stemGeneration() > gen0);

		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().stemMixer(mixer).build(),
			() -> false
		);
		presentation.applyResolved(ActiveGlobalEffectState.empty(), 0.0,
			PresentationStateCoordinator.ApplyScope.FULL);
		presentation.discardBaseline();
		presentation.clearAfterIsolationReleased();
	}

	// --- BB-284: region + receipt authority; prefix digests diagnostic ---

	@Test
	void prefixDigestMatchAloneIsNotAuthorityWhenRegionMismatches() {
		// Already covered by residueAfterCorrectPrefixFailsFullRegionVerify; assert API contract:
		// digest equality ≠ region VERIFIED.
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		double time = 5.8;
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, time);
		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		int done = expected.values().iterator().next().completedBlockCount();
		Map<BlockPos, BlockState> baseline = new HashMap<>();
		Map<BlockPos, BlockState> world = new HashMap<>();
		for (BlockPos pos : ordered) {
			baseline.put(pos, Blocks.AIR.getDefaultState());
			world.put(pos, Blocks.AIR.getDefaultState());
		}
		for (int i = 0; i < done; i++) {
			world.put(ordered.get(i), Blocks.DIAMOND_BLOCK.getDefaultState());
		}
		world.put(ordered.get(Math.min(ordered.size() - 1, done + 1)), Blocks.STONE.getDefaultState());

		assertEquals(expected, BuildWorldProgressSampler.sample(program, time, world::get));
		assertFalse(BuildWorldProgressSampler.verifyFullRegion(program, time, world::get, baseline).verified());
	}

	@Test
	void receiptFailureStillBlocksDigestVerification() {
		CompiledTimelineSnapshot program = compileTenBlockBuild();
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, 5.8);
		MutationReceipt bad = MutationReceipt.fromCounts(4, 1, 0, 0, 3);
		assertFalse(bad.isStrictSuccess());
		ExportStageStateApplier.ApplyVerification verification =
			ExportStageStateApplier.verifyDigestAlignment(
				program, frame, frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
				10, frame.stageState() != null ? frame.stageState().buildProgress() : Map.of(), bad);
		assertFalse(verification.aligned());
		assertEquals(ExportStageStateApplier.BuildAlignment.MISMATCH, verification.buildAlignment());
	}

	private static void assertThrowsNoSuchMethod(Class<?> type, String name) {
		try {
			type.getMethod(name);
			throw new AssertionError("expected no method " + name + " on " + type.getSimpleName());
		} catch (NoSuchMethodException expected) {
			// ok
		}
	}

	private static CompiledTimelineSnapshot compileTenBlockBuild() {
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
				"targetObject", "wall",
				"buildMode", "wall",
				"durationSeconds", 2.0)));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"dissolve-wall", 12.0, 2.0, "Pulse", "wall", 1f,
			Map.of(
				"actionMode", "BUILD",
				"playbackSemantics", "STATEFUL",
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
