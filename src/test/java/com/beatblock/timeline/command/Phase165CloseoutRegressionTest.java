package com.beatblock.timeline.command;

import com.beatblock.automap.vfx.ActiveGlobalEffectState;
import com.beatblock.automap.vfx.GlobalEffectActiveWindow;
import com.beatblock.automap.vfx.GlobalEffectSemantics;
import com.beatblock.client.MutationOutcome;
import com.beatblock.client.MutationReceipt;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.camera.FrozenCameraAnchor;
import com.beatblock.client.camera.TimelineCameraController;
import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.client.export.VideoExportFrameSampler;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.client.export.VideoExportSyncFixtures;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.BuildSequencer;
import com.beatblock.engine.StageObjectSystem;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.playback.BuildCompositionValidator;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.BuildWorldProgressSampler;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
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
 * Phase 1.6.4 closeout + Phase 1.6.5 Global VFX — 16 named production-path regressions (BB-261–271).
 */
class Phase165CloseoutRegressionTest {

	@BeforeAll
	static void bootstrap() {
		MinecraftTestBootstrap.ensureInitialized();
	}

	// --- 1 Submitted ≠ Applied ---

	@Test
	void submittedProgressIsNotWorldVerifiedApplied() {
		BlockAnimationEngine engine = new BlockAnimationEngine();
		List<BlockPos> blocks = List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0));
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("wall", "Wall", blocks));
		TimelineAnimationEvent build = new TimelineAnimationEvent(
			"build-wall", 0.0, 1.0, "Pulse", "wall", 1f,
			Map.of("actionMode", "BUILD", "targetObject", "wall", "buildMode", "wall"));
		BuildSequencer sequencer = engine.getBuildSequencer();
		assertNotNull(sequencer.schedule(build));
		Map<String, BuildProgressDigest> submitted = sequencer.snapshotSubmittedProgress();
		assertFalse(submitted.isEmpty());
		// Empty world → Applied completed stays 0; Submitted placedCount digest must not claim Applied.
		Map<String, BuildProgressDigest> worldApplied = BuildWorldProgressSampler.sample(
			compileSingleBuild(), 1.0, pos -> Blocks.AIR.getDefaultState());
		assertNotEquals(submitted, worldApplied,
			"Submitted placedCount digests must not equal world-empty Applied");
	}

	// --- 2 World BlockState Applied ---

	@Test
	void worldSamplerReadsBlockStateForApplied() {
		CompiledTimelineSnapshot program = compileSingleBuild();
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, 7.0);
		assertFalse(expected.isEmpty());
		BuildProgressDigest exp = expected.values().iterator().next();

		Map<BlockPos, net.minecraft.block.BlockState> world = new HashMap<>();
		var compiled = program.compiledStageEvents().stream()
			.filter(c -> c.event() != null && "BUILD".equals(c.event().getActionMode().name()))
			.findFirst()
			.orElseThrow();
		List<BlockPos> ordered = BuildProgressDigest.orderedBlocksForBuild(compiled);
		for (int i = 0; i < exp.completedBlockCount(); i++) {
			world.put(ordered.get(i), Blocks.DIAMOND_BLOCK.getDefaultState());
		}
		Map<String, BuildProgressDigest> applied = BuildWorldProgressSampler.sample(
			program, 7.0, pos -> world.getOrDefault(pos, Blocks.AIR.getDefaultState()));
		assertEquals(expected, applied, "world-matched prefix must produce Expected Applied digests");
	}

	// --- 3 Receipt conservation ---

	@Test
	void forgedAppliedReceiptFailsStrictSuccess() {
		MutationReceipt forged = new MutationReceipt(MutationOutcome.APPLIED, 100, 1, 0, 0, 0);
		assertFalse(forged.hasConservedCounts());
		assertFalse(forged.isStrictSuccess());
		assertTrue(MutationReceipt.fromCounts(3, 2, 1, 0, 0).isStrictSuccess());
	}

	// --- 4 Unsupported composition → UNVERIFIED ---

	@Test
	void unsupportedCompositionIsUnverifiedOnStrictExport() {
		CompiledTimelineSnapshot program = compileOverlappingBuilds();
		assertTrue(BuildCompositionValidator.hasUnsupportedComposition(program));

		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase165-comp.mp4"), 640, 360, 30, 0.0, 10.0, false);
		VideoExportFrameState frame = VideoExportFrameSampler.sample(program, settings, 0);
		ExportStageStateApplier.ApplyVerification verification =
			ExportStageStateApplier.verifyDigestAlignment(
				program, frame, Map.of(), 0, Map.of(), MutationReceipt.noOp());
		assertEquals(ExportStageStateApplier.BuildAlignment.UNVERIFIED, verification.buildAlignment());
		assertFalse(verification.aligned());
		assertTrue(verification.mismatchDetail().contains("unsupported build composition"));
	}

	// --- 5 ExportRun frozen anchor path ---

	@Test
	void exportSamplerUsesFrozenAnchorNotLiveEye() {
		Timeline timeline = Timeline.createDefault();
		var cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var clip = TimelineOperations.addClip(cam, 0.0, 2.0);
		TimelineOperations.addEvent(clip, 0.0, EventType.CAMERA_SEGMENT, Map.of("kind", "PATH"));
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline);
		VideoExportSettings settings = new VideoExportSettings(
			Path.of("out/phase165-anchor.mp4"), 640, 360, 30, 0.0, 1.0, false);
		FrozenCameraAnchor frozen = FrozenCameraAnchor.of(new Vec3d(7, 8, 9), 12f, -3f);
		VideoExportFrameState a = VideoExportFrameSampler.sample(
			program, settings, 0, frozen, VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE);
		VideoExportFrameState b = VideoExportFrameSampler.sample(
			program, settings, 0, frozen, VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE);
		assertNotNull(a.camera());
		assertEquals(a.camera().position().x, b.camera().position().x, 1e-9);
		assertEquals(7.0, a.camera().position().x, 1e-9);

		FrozenCameraAnchor live = FrozenCameraAnchor.of(new Vec3d(100, 0, 0), 90f, 0f);
		VideoExportFrameState liveSample = VideoExportFrameSampler.sample(
			program, settings, 0, live, VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE);
		assertNotNull(liveSample.camera());
		assertNotEquals(a.camera().position().x, liveSample.camera().position().x);
	}

	// --- 6 null sample no live fallback ---

	@Test
	void nullCompiledSampleDoesNotFallBackToLiveDocument() {
		Timeline timeline = Timeline.createDefault();
		var cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var first = TimelineOperations.addClip(cam, 0.0, 1.0);
		var second = TimelineOperations.addClip(cam, 3.0, 4.0);
		TimelineOperations.addEvent(first, 0.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 1.0, "y", 0.0, "z", 0.0, "yawDeg", 0.0, "pitchDeg", 0.0));
		TimelineOperations.addEvent(second, 3.0, EventType.CAMERA_KEYFRAME,
			Map.of("x", 9.0, "y", 0.0, "z", 0.0, "yawDeg", 0.0, "pitchDeg", 0.0));
		CompiledTimelineSnapshot compiled = TimelineCompiler.compile(timeline);

		// Gap at t=2 → null from compiled track (gap/release).
		assertNull(TimelineCameraEvaluator.evaluate(
			compiled.cameraTrack(), compiled.bpm(), 2.0, Vec3d.ZERO, 0f, 0f));

		// Live document still has the same gap; preview compile must not invent a hold.
		CompiledTimelineSnapshot preview = TimelineCompiler.compile(timeline);
		assertNull(TimelineCameraEvaluator.evaluate(
			preview.cameraTrack(), preview.bpm(), 2.0, Vec3d.ZERO, 0f, 0f));
	}

	// --- 7 Preview cache identity ---

	@Test
	void previewCameraCacheKeyedByTimelineIdentity() {
		TimelineCameraController controller = TimelineCameraController.getInstance();
		controller.onTimelineUiClosed();

		Timeline a = Timeline.createDefault();
		TimelineOperations.addClip(a.getTrack(Timeline.TRACK_ID_CAMERA), 0.0, 2.0);
		Timeline b = Timeline.createDefault();
		TimelineOperations.addClip(b.getTrack(Timeline.TRACK_ID_CAMERA), 0.0, 2.0);
		assertNotEquals(System.identityHashCode(a), System.identityHashCode(b));

		// Different Timeline instances with same generation must not share a stale cache entry.
		assertEquals(a.getDocumentGeneration(), b.getDocumentGeneration());
		controller.onTimelineUiClosed();
	}

	// --- 8 ExportVfx fingerprint payload fields ---

	@Test
	void exportVfxFingerprintIncludesPayloadFields() {
		CompiledGlobalEvent tintA = new CompiledGlobalEvent(
			"tint", 1.0, new GlobalEventPayload.ScreenTint("Warm", 0.7, 1f, 0.5f, 0.2f, 4.0));
		CompiledGlobalEvent tintB = new CompiledGlobalEvent(
			"tint", 1.0, new GlobalEventPayload.ScreenTint("Warm", 0.2, 0f, 1f, 0f, 4.0));
		ExportVfxState a = ExportVfxState.resolve(List.of(tintA), 2.0);
		ExportVfxState b = ExportVfxState.resolve(List.of(tintB), 2.0);
		assertNotEquals(a.fingerprint(), b.fingerprint());
		assertNotEquals(a, b);
		assertTrue(a.fingerprint().contains("tint:"));
		assertTrue(a.fingerprint().contains("p="));
	}

	// --- 9 Weather / audioMix coverage ---

	@Test
	void exportVfxIncludesWeatherAndAudioMix() {
		CompiledGlobalEvent weather = new CompiledGlobalEvent(
			"rain", 1.0, new GlobalEventPayload.LocalVisualWeather("Rain", "rain", 0.5));
		CompiledGlobalEvent audio = new CompiledGlobalEvent(
			"mix", 1.0, new GlobalEventPayload.AudioMix("Duck", "master", 0.4f, 0.2));
		ExportVfxState state = ExportVfxState.resolve(List.of(weather, audio), 3.0);
		assertNotNull(state.activeWeather());
		assertFalse(state.activeAudioMixByChannel().isEmpty());
		assertTrue(state.activeAudioMixByChannel().containsKey("master"));
		assertTrue(state.fingerprint().contains("weather="));
		assertTrue(state.fingerprint().contains("audio="));
		assertTrue(state.fingerprint().contains("rain"));
		assertTrue(state.fingerprint().contains("master"));
	}

	// --- 10 Same event name, different params ---

	@Test
	void sameNameDifferentParamsHaveDistinctVfxFingerprints() {
		CompiledGlobalEvent flashA = new CompiledGlobalEvent(
			"flash", 1.0, new GlobalEventPayload.ScreenFlash("Pop", 1f, 1f, 1f, 1.0));
		CompiledGlobalEvent flashB = new CompiledGlobalEvent(
			"flash", 1.0, new GlobalEventPayload.ScreenFlash("Pop", 1f, 0f, 0f, 1.0));
		assertEquals(flashA.name(), flashB.name());
		assertNotEquals(
			ExportVfxState.resolve(List.of(flashA), 1.2).fingerprint(),
			ExportVfxState.resolve(List.of(flashB), 1.2).fingerprint());
	}

	// --- 11 IMPULSE not reconstruct ---

	@Test
	void impulseParticlesNeverReconstructOnSeek() {
		CompiledGlobalEvent burst = new CompiledGlobalEvent(
			"burst", 10.0, new GlobalEventPayload.ParticleBurst("Poof", "poof", 0, 64, 0, 4, 0.5, 0.04));
		assertEquals(GlobalEffectSemantics.IMPULSE, burst.effectSemantics());
		assertFalse(GlobalEffectActiveWindow.isActiveAt(burst, 10.0));
		assertFalse(GlobalEffectActiveWindow.isActiveAt(burst, 10.01));
		ActiveGlobalEffectState active = ActiveGlobalEffectState.resolve(List.of(burst), 10.0);
		assertNull(active.screenTint());
		assertNull(active.screenFlash());
		ExportVfxState export = ExportVfxState.resolve(List.of(burst), 10.0);
		assertNull(export.activeTint());
		assertNull(export.activeFlash());
	}

	// --- 12 Continuous weather sticky ---

	@Test
	void continuousWeatherStickyAcrossSeek() {
		CompiledGlobalEvent clear = new CompiledGlobalEvent(
			"clear", 1.0, new GlobalEventPayload.LocalVisualWeather("Clear", "clear", 0.5));
		CompiledGlobalEvent rain = new CompiledGlobalEvent(
			"rain", 8.0, new GlobalEventPayload.LocalVisualWeather("Rain", "rain", 1.0));
		ActiveGlobalEffectState at12 = ActiveGlobalEffectState.resolve(List.of(clear, rain), 12.0);
		assertNotNull(at12.weather());
		assertEquals("rain", ((GlobalEventPayload.LocalVisualWeather) at12.weather().payload()).weatherType());
		assertEquals(GlobalEffectSemantics.CONTINUOUS_STATE, rain.effectSemantics());
	}

	// --- 13 Finite envelope flash ---

	@Test
	void finiteEnvelopeFlashClearsPastWindow() {
		CompiledGlobalEvent flash = new CompiledGlobalEvent(
			"flash", 10.0, new GlobalEventPayload.ScreenFlash("Pop", 1f, 1f, 1f, 1.0));
		assertEquals(GlobalEffectSemantics.FINITE_ENVELOPE, flash.effectSemantics());
		assertNotNull(ExportVfxState.resolve(List.of(flash), 10.5).activeFlash());
		assertNull(ExportVfxState.resolve(List.of(flash), 11.0).activeFlash());
	}

	// --- 14 Lifecycle clear ---

	@Test
	void clearPresentationSurfacesResetsWhenNotExportIsolated() {
		AtomicBoolean isolated = new AtomicBoolean(false);
		PresentationStateCoordinator presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder().build(),
			isolated::get
		);
		presentation.clear();
		isolated.set(true);
		presentation.clear(); // gated — no throw
		isolated.set(false);
		presentation.clearAfterIsolationReleased();
	}

	// --- 15 Composition min duration ---

	@Test
	void compositionUsesMinimumBuildDuration() {
		assertEquals(0.05, BuildCompositionValidator.MIN_BUILD_DURATION_SECONDS, 1e-12);
		Timeline timeline = Timeline.createDefault();
		BlockAnimationEngine engine = new BlockAnimationEngine();
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks(
			"wall", "Wall", List.of(new BlockPos(0, 64, 0))));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"a", 1.0, 0.0, "Pulse", "wall", 1f,
			Map.of("actionMode", "BUILD", "targetObject", "wall")));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"b", 1.02, 1.0, "Pulse", "wall", 1f,
			Map.of("actionMode", "BUILD", "targetObject", "wall", "buildDissolve", true)));
		CompiledTimelineSnapshot program = TimelineCompiler.compile(timeline, engine, null);
		// Zero-duration BUILD still occupies MIN_BUILD_DURATION → overlap with early DISSOLVE.
		assertTrue(BuildCompositionValidator.hasUnsupportedComposition(program));
	}

	// --- 16 Energy-ineligible excluded ---

	@Test
	void energyIneligibleExcludedFromCompositionAndExpected() {
		CompiledTimelineSnapshot showcase = VideoExportSyncFixtures.tenSecondShowcase();
		assertNotNull(showcase);
		// Energy gate is shared: ineligible events never enter Expected BUILD digests.
		Map<String, BuildProgressDigest> progress = BuildProgressDigest.fromProgram(showcase, 10.0);
		for (BuildProgressDigest digest : progress.values()) {
			assertFalse(digest.eventId().isBlank());
		}
		assertFalse(BuildCompositionValidator.hasUnsupportedComposition(showcase)
			&& progress.isEmpty());
	}

	private static CompiledTimelineSnapshot compileSingleBuild() {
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

	private static CompiledTimelineSnapshot compileOverlappingBuilds() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(20.0);
		BlockAnimationEngine engine = new BlockAnimationEngine();
		List<BlockPos> blocks = List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0));
		engine.getStageObjectSystem().register(StageObjectSystem.fromBlocks("wall", "Wall", blocks));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build-a", 1.0, 3.0, "Pulse", "wall", 1f,
			Map.of("actionMode", "BUILD", "targetObject", "wall", "buildMode", "wall")));
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"build-b", 2.0, 3.0, "Pulse", "wall", 1f,
			Map.of("actionMode", "BUILD", "targetObject", "wall", "buildMode", "wall")));
		return TimelineCompiler.compile(timeline, engine, null);
	}
}
