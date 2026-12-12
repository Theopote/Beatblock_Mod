package com.beatblock.phase166.execution;

import com.beatblock.audio.StemMixer;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.camera.TimelineCameraEvaluator;
import com.beatblock.client.export.ExportStageStateApplier;
import com.beatblock.client.export.ExportVfxState;
import com.beatblock.client.export.VideoExportFrameState;
import com.beatblock.engine.BuildExecutionPolicy;
import com.beatblock.engine.BuildSequencer;
import com.beatblock.engine.influence.InfluenceFrame;
import com.beatblock.phase166.ReferenceShowV1;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.BuildProgressDigest;
import com.beatblock.timeline.playback.BuildWorldProgressSampler;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.GlobalEventPayload;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.SeekMode;
import com.beatblock.timeline.playback.StageStateResolver;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * In-memory production-path harness for Reference Show (Wave B class B).
 * Reuses {@link PlaybackEngine}, {@link BuildSequencer}, {@link PresentationStateCoordinator},
 * and export sampler/verify APIs — never forges Actual world from Expected digests.
 */
public final class ReferenceShowExecutionHarness {

	private final ReferenceShowV1.Fixture fixture;
	private final CompiledTimelineSnapshot program;
	private final Map<BlockPos, BlockState> world = new HashMap<>();
	private final PlaybackEngine playback = new PlaybackEngine();
	private final StemMixer mixer;
	private final PresentationStateCoordinator presentation;
	private int impulseTriggeredCount;

	public ReferenceShowExecutionHarness(ReferenceShowV1.Fixture fixture, StemMixer mixer) {
		this.fixture = fixture;
		this.program = fixture.program();
		this.mixer = mixer;
		this.presentation = new PresentationStateCoordinator(
			() -> BeatBlockContext.builder()
				.stemMixer(mixer)
				.blockAnimationEngine(fixture.engine())
				.timeline(fixture.timeline())
				.build(),
			() -> false
		);
		restoreBaselineWorld();
		playback.load(program);
	}

	public StemMixer mixer() {
		return mixer;
	}

	public PresentationStateCoordinator presentation() {
		return presentation;
	}

	public Map<BlockPos, BlockState> worldView() {
		return Map.copyOf(world);
	}

	public Map<BlockPos, BlockState> baselineWorld() {
		return fixture.baselineWorld();
	}

	public void restoreBaselineWorld() {
		world.clear();
		world.putAll(fixture.baselineWorld());
		fixture.engine().clear();
		BuildSequencer sequencer = fixture.engine().getBuildSequencer();
		sequencer.setExecutionPolicy(BuildExecutionPolicy.OFFLINE_EXPORT);
	}

	/**
	 * Forward continuous advance in small steps to {@code targetSeconds}.
	 */
	public ObservedExecutionState advanceContinuousTo(double targetSeconds) {
		double target = clampTime(targetSeconds);
		double step = 0.05;
		double t = 0.0;
		while (t + step < target) {
			t += step;
			tickTo(t, false);
		}
		tickTo(target, false);
		return observe(target);
	}

	/**
	 * Jump seek with {@link SeekMode#RECONSTRUCT_STATE} after restoring baseline world.
	 * Settles BUILD mutations after each scheduled stage event so later DISSOLVE/REVEAL
	 * sees prior PLACE material (same multi-tick gap production gets between events).
	 */
	public ObservedExecutionState seekReconstructTo(double targetSeconds) {
		double target = clampTime(targetSeconds);
		restoreBaselineWorld();
		playback.load(program);
		impulseTriggeredCount = 0;
		playback.seek(
			target,
			SeekMode.RECONSTRUCT_STATE,
			(compiled, event) -> {
				onStageEvent(compiled, event);
				advanceMutationsTo(target);
			},
			this::onGlobalEvent
		);
		advanceMutationsTo(target);
		presentation.syncStateful(program, target);
		return observe(target);
	}

	/**
	 * Advance past {@code laterSeconds}, then backward reconstruct to {@code targetSeconds}.
	 */
	public ObservedExecutionState advanceThenBackwardReconstruct(double laterSeconds, double targetSeconds) {
		advanceContinuousTo(laterSeconds);
		return seekReconstructTo(targetSeconds);
	}

	/**
	 * Real loop ≥ {@code loops}: play to duration, restore baseline world, reset playback, repeat,
	 * then land on {@code targetSeconds}.
	 */
	public ObservedExecutionState loopThenObserve(double targetSeconds, int loops) {
		int n = Math.max(3, loops);
		ObservedExecutionState last = null;
		for (int i = 0; i < n; i++) {
			advanceContinuousTo(program.durationSeconds());
			restoreBaselineWorld();
			presentation.clearAfterIsolationReleased();
			presentation.discardBaseline();
			// Mirror BeatBlockClientDriver.resetTimelineAnimationScheduling (class B component reset,
			// not the full client Loop controller — see phase-166-e2e-matrix.md).
			fixture.engine().clear();
			playback.load(program);
			impulseTriggeredCount = 0;
			assertNoActiveBuildResidual();
			last = advanceContinuousTo(targetSeconds);
		}
		return last != null ? last : observe(targetSeconds);
	}

	public ObservedExecutionState observe(double timeSeconds) {
		double t = clampTime(timeSeconds);
		BuildSequencer sequencer = fixture.engine().getBuildSequencer();
		Map<String, BuildProgressDigest> submitted = sequencer.snapshotSubmittedProgress();
		Map<String, BuildProgressDigest> expected = BuildProgressDigest.fromProgram(program, t);
		var resolved = StageStateResolver.resolve(
			program, t, ReferenceShowV1.CAMERA_ANCHOR,
			ReferenceShowV1.CAMERA_FALLBACK_YAW, ReferenceShowV1.CAMERA_FALLBACK_PITCH);
		ExportVfxState vfx = ExportVfxState.resolve(program.globalEvents(), t);
		Map<String, Float> logical = mixer.snapshotStemGains();
		Map<String, Float> effective = new LinkedHashMap<>();
		for (Map.Entry<String, Float> e : logical.entrySet()) {
			if (e.getKey() == null || e.getValue() == null || "master".equalsIgnoreCase(e.getKey())) {
				continue;
			}
			effective.put(e.getKey(), mixer.effectiveGainFor(e.getValue()));
		}
		return new ObservedExecutionState(
			t,
			world,
			submitted,
			expected,
			resolved.camera(),
			vfx,
			mixer.masterGain(),
			logical,
			effective,
			impulseTriggeredCount,
			sequencer.hasActiveInstances(),
			false
		);
	}

	public BuildWorldProgressSampler.RegionVerification verifyFullRegion(double timeSeconds) {
		return BuildWorldProgressSampler.verifyFullRegion(
			program,
			clampTime(timeSeconds),
			pos -> world.getOrDefault(pos, Blocks.AIR.getDefaultState()),
			fixture.baselineWorld()
		);
	}

	public ExportStageStateApplier.ApplyVerification exportDigestAt(double timeSeconds) {
		VideoExportFrameState frame = ExportStageStateApplier.synthesizeFrameState(program, clampTime(timeSeconds));
		Map<String, BuildProgressDigest> applied = BuildWorldProgressSampler.sample(
			program,
			clampTime(timeSeconds),
			pos -> world.getOrDefault(pos, Blocks.AIR.getDefaultState())
		);
		return ExportStageStateApplier.verifyDigestAlignment(
			program,
			frame,
			frame.stageState() != null ? frame.stageState().stageStates() : Map.of(),
			world.size(),
			applied.isEmpty() ? null : applied,
			null
		);
	}

	public TimelineCameraEvaluator.CameraSample evaluateCamera(double timeSeconds) {
		return TimelineCameraEvaluator.evaluate(
			program.cameraTrack(),
			program.bpm(),
			clampTime(timeSeconds),
			ReferenceShowV1.CAMERA_ANCHOR,
			ReferenceShowV1.CAMERA_FALLBACK_YAW,
			ReferenceShowV1.CAMERA_FALLBACK_PITCH
		);
	}

	private void tickTo(double timeSeconds, boolean reconstructGlobals) {
		playback.advance(timeSeconds, this::onStageEvent, this::onGlobalEvent);
		advanceMutationsTo(timeSeconds);
		presentation.syncStateful(program, timeSeconds);
	}

	private void onStageEvent(CompiledStageEvent compiled, TimelineAnimationEvent event) {
		if (event.getActionMode() == TimelineAnimationActionMode.BUILD) {
			fixture.engine().getBuildSequencer().schedule(
				compiled,
				program.referenceBeatTimesSeconds(),
				program.bpm()
			);
		}
	}

	private void onGlobalEvent(CompiledGlobalEvent event) {
		if (event != null && event.payload() instanceof GlobalEventPayload.ParticleBurst) {
			impulseTriggeredCount++;
		}
		presentation.executeCompiledGlobal(event);
	}

	private void advanceMutationsTo(double timeSeconds) {
		BuildSequencer sequencer = fixture.engine().getBuildSequencer();
		// Unlimited budget: reconstruct catch-up must settle all due BUILD cells (export-like).
		sequencer.setExecutionPolicy(BuildExecutionPolicy.OFFLINE_EXPORT);
		for (int i = 0; i < 256; i++) {
			InfluenceFrame frame = new InfluenceFrame();
			sequencer.contributeExistenceMutations(
				frame,
				timeSeconds,
				pos -> world.getOrDefault(pos, Blocks.AIR.getDefaultState()),
				pos -> true
			);
			if (frame.getWorldMutations().isEmpty() && !sequencer.hasUnsubmittedWorkAt(timeSeconds)) {
				break;
			}
			for (var mutation : frame.getWorldMutations()) {
				world.put(mutation.pos().toImmutable(), mutation.toState());
			}
		}
	}

	private void assertNoActiveBuildResidual() {
		// BB-298: assert only — never clear() to hide leftover BUILD instances.
		org.junit.jupiter.api.Assertions.assertFalse(
			fixture.engine().getBuildSequencer().hasActiveInstances(),
			"Loop restart must not retain old BUILD instances");
	}

	private double clampTime(double timeSeconds) {
		if (!Double.isFinite(timeSeconds)) {
			return 0.0;
		}
		return Math.max(0.0, Math.min(timeSeconds, program.durationSeconds()));
	}
}
