package com.beatblock.client.export;

import com.beatblock.automap.vfx.EnvironmentLightingRuntime;
import com.beatblock.client.BeatBlockAuthoritativeWorldMutator;
import com.beatblock.client.ClientThreadGuard;
import com.beatblock.client.PlaybackExecutionMode;
import com.beatblock.client.PresentationStateCoordinator;
import com.beatblock.client.StrictMutationFailedException;
import com.beatblock.client.WorldRestorePhase;
import com.beatblock.client.camera.CameraRuntime;
import com.beatblock.client.camera.TimelineCameraController;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.CompilePolicy;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.TimelineCompilationException;
import com.beatblock.timeline.playback.TimelineCompiler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Export playback bridge: freeze / restore editor presentation and drive
 * frame seeks against a frozen {@link CompiledTimelineSnapshot}.
 * <p>
 * Keeps export isolation state out of {@link com.beatblock.client.BeatBlockClientDriver}
 * while still using the driver's formal {@link PlaybackEngine} via {@link Host}.
 */
public final class ExportPlaybackBridge {

	/** Prior ordered export sample time for Impact crossing (BB-334); bits for atomic 64-bit writes. */
	private final java.util.concurrent.atomic.AtomicLong lastExportSampleTimeBits =
		new java.util.concurrent.atomic.AtomicLong(Double.doubleToRawLongBits(Double.NaN));

	/**
	 * Driver-owned playback hooks the bridge must not own (formal engine, mutation restore, tick).
	 */
	public interface Host {
		BeatBlockContext ctx();

		PresentationStateCoordinator presentation();

		double previewTimelineTimeSeconds();

		void seekPreviewClock(double timeSeconds);

		/** Stop ordinary play/preview transport (audio + driving) when not yet isolated. */
		void stopOrdinaryPlayback();

		void resetTimelineAnimationScheduling();

		/** Export frame rebuild: clear schedule, keep Impact fired, set previous sample time (BB-334). */
		void resetTimelineAnimationSchedulingForExportFrame(double previousExportSampleTime);

		void clearGlobalVfxPresentation();

		void setDriving(boolean driving);

		void setDrivingCompilePolicy(CompilePolicy policy);

		void setCompiledPlayback(@Nullable CompiledTimelineSnapshot snapshot);

		PlaybackEngine playbackEngine();

		WorldRestorePhase restoreTimelineMutationSnapshot();

		void tickExportReconstruction(double timeSeconds, @Nullable World world);

		void syncStageEventsFormal(double timeSeconds);

			Map<String, String> lastAppliedStageLabels();

			void clearMutationReceipts();

			/** Cumulative authoritative mutation receipt for the current export frame (BB-239). */
			com.beatblock.client.MutationReceipt lastMutationReceiptSnapshot();

			/**
				 * Submitted BUILD digests from {@code BuildSequencer} after export reconstruction
				 * (BB-250/261/278). Not world-verified Applied — bridge samples BlockState for Applied.
				 */
				java.util.Map<String, com.beatblock.timeline.playback.BuildProgressDigest> lastSubmittedBuildProgress();

			/** @return false when export must abort the current frame due to non-strict mutations */
			boolean requireStrictMutationSuccess();

			void beginExportMutationSession();

			void cancelExportMutationSession();
		}

	private static final Logger LOGGER = LoggerFactory.getLogger(ExportPlaybackBridge.class);

	private final Host host;
	private volatile boolean isolated;
	private @Nullable ExportPresentationSnapshot activeSnapshot;
	private volatile ExportStageStateApplier.@Nullable ApplyVerification lastApplyVerification;

	public ExportPlaybackBridge(Host host) {
		this.host = host;
	}

	public boolean isIsolated() {
		return isolated;
	}

	public @Nullable ExportPresentationSnapshot activeSnapshot() {
		return activeSnapshot;
	}

	public ExportPresentationSnapshot begin() {
		ClientThreadGuard.assertClientThread();
		host.beginExportMutationSession();
		host.clearMutationReceipts();
		double seekSeconds = host.previewTimelineTimeSeconds();
		MinecraftClient client = MinecraftClient.getInstance();
		World world = client != null ? client.world : null;
		float rain = 0f;
		float thunder = 0f;
		if (world != null) {
			rain = world.getRainGradient(0f);
			thunder = world.getThunderGradient(0f);
		}
		Map<String, Float> stemGains = Map.of();
		var mixer = host.ctx().stemMixer();
		if (mixer != null) {
			stemGains = mixer.snapshotStemGains();
		}
		CameraRuntime.Owner owner = CameraRuntime.getInstance().isTimelineOwner()
			? CameraRuntime.Owner.TIMELINE
			: CameraRuntime.Owner.PLAYER;
		var snapshot = new ExportPresentationSnapshot(
			seekSeconds,
			EnvironmentLightingRuntime.current(),
			rain,
			thunder,
			stemGains,
			owner,
			CameraRuntime.getInstance().getCurrentSample(),
			captureExportVfxStateAt(seekSeconds)
		);
		isolated = true;
		activeSnapshot = snapshot;
		resetExportSampleChain();
		TimelineCameraController.getInstance().captureFrozenAnchorFromPlayer();
		freeze(snapshot);
		return snapshot;
	}

	/**
	 * Seed first-frame previous sample to {@code startTimeSeconds − ε} (BB-339).
	 * Call after {@link #begin()} with {@link com.beatblock.video.VideoExportSettings#startTimeSeconds()}.
	 */
	public void seedExportRangeStart(double startTimeSeconds) {
		ClientThreadGuard.assertClientThread();
		double seeded = Double.isFinite(startTimeSeconds)
			? Math.max(0.0, startTimeSeconds) - 1e-9
			: -1e-9;
		lastExportSampleTimeBits.set(Double.doubleToRawLongBits(seeded));
	}

	public void end(@Nullable ExportPresentationSnapshot snapshot) {
		ClientThreadGuard.assertClientThread();
		// Restore while still isolated so MUST_RESTORE journal cannot hit Persistent discard (BB-056).
		WorldRestorePhase restorePhase = host.restoreTimelineMutationSnapshot();
		if (restorePhase == WorldRestorePhase.FAILED || restorePhase == WorldRestorePhase.RESTORING) {
			LOGGER.warn("BeatBlock export end: world restore incomplete ({}); retaining recovery responsibility",
				restorePhase);
		}
		host.cancelExportMutationSession();
		isolated = false;
		activeSnapshot = null;
		lastApplyVerification = null;
		resetExportSampleChain();
		// Presentation teardown only — resetTimelineAnimationScheduling must not discard MUST_RESTORE.
		if (snapshot == null) {
			if (restorePhase == WorldRestorePhase.CONFIRMED || restorePhase == WorldRestorePhase.IDLE) {
				host.resetTimelineAnimationScheduling();
			} else {
				host.clearGlobalVfxPresentation();
			}
			TimelineCameraController.getInstance().onTimelineUiClosed();
			host.seekPreviewClock(0.0);
			host.setDriving(false);
			host.setDrivingCompilePolicy(CompilePolicy.STRICT);
			host.setCompiledPlayback(null);
			host.playbackEngine().reset();
			return;
		}
		if (restorePhase == WorldRestorePhase.CONFIRMED || restorePhase == WorldRestorePhase.IDLE) {
			host.resetTimelineAnimationScheduling();
		} else {
			host.clearGlobalVfxPresentation();
		}
		restorePresentation(snapshot);
		TimelineCameraController.getInstance().onTimelineUiClosed();
		host.seekPreviewClock(snapshot.restoreTimelineTimeSeconds());
		host.setDriving(false);
		host.setDrivingCompilePolicy(CompilePolicy.STRICT);
		host.setCompiledPlayback(null);
		host.playbackEngine().reset();
	}

	/** After each exported frame capture: restore frozen editor presentation for the next seek. */
	public boolean restoreAfterFrame() {
		if (!isolated || activeSnapshot == null) {
			return true;
		}
		WorldRestorePhase phase = host.restoreTimelineMutationSnapshot();
		if (phase == WorldRestorePhase.FAILED || phase == WorldRestorePhase.RESTORING) {
			return false;
		}
		var engine = host.ctx().blockAnimationEngine();
		if (engine != null) {
			engine.clear();
		}
		freeze(activeSnapshot);
		return true;
	}

	public FramePreparationStatus prepareFrame(double timeSeconds) {
		ClientThreadGuard.assertClientThread();
		lastApplyVerification = null;
		host.clearMutationReceipts();
		prepareFrameCommon(timeSeconds);
		WorldRestorePhase restorePhase = host.restoreTimelineMutationSnapshot();
		if (restorePhase == WorldRestorePhase.FAILED) {
			return FramePreparationStatus.FAILED;
		}
		if (restorePhase == WorldRestorePhase.RESTORING) {
			return FramePreparationStatus.WAITING_FOR_WORLD;
		}
		MinecraftClient mc = MinecraftClient.getInstance();
		World world = mc != null ? mc.world : null;
		if (world != null) {
			if (!com.beatblock.client.WorldMutationCapability.resolve(world).allowsAuthoritativeWrites()) {
				LOGGER.warn("Export frame aborted: authoritative world mutation unavailable");
				com.beatblock.client.AuthoritativeConstructionGate.notifyUnsupportedOnce();
				return FramePreparationStatus.FAILED;
			}
			try {
				host.tickExportReconstruction(timeSeconds, world);
			} catch (StrictMutationFailedException ex) {
				LOGGER.warn("Export frame aborted: strict mutation failure {}", ex.receipt().outcome());
				return FramePreparationStatus.FAILED;
			}
			if (!host.requireStrictMutationSuccess()) {
				LOGGER.warn("Export frame aborted: mutation receipt gate failed");
				return FramePreparationStatus.FAILED;
			}
			noteExportSampleCompleted(timeSeconds);
			return FramePreparationStatus.READY;
		}
		// No world yet: advance formal stage for isolation tests / preview, but do not capture.
		host.syncStageEventsFormal(timeSeconds);
		return FramePreparationStatus.WAITING_FOR_WORLD;
	}

	public ExportStageStateApplier.@Nullable ApplyVerification lastApplyVerification() {
		return lastApplyVerification;
	}

	public FramePreparationStatus prepareFrameFromSnapshot(
		@Nullable CompiledTimelineSnapshot snapshot,
		double timeSeconds
	) {
		ClientThreadGuard.assertClientThread();
		if (snapshot == null) {
			return prepareFrame(timeSeconds);
		}
		return prepareFrameFromState(snapshot, ExportStageStateApplier.synthesizeFrameState(snapshot, timeSeconds));
	}

	/**
	 * 直接消费权威 {@link VideoExportFrameState} 驱动单帧舞台应用：
	 * 复用已采样的 {@code requiredBuildBlockPositions}（不重复调用 {@code StageStateResolver}），
	 * 并在重建后核验实际应用的非瞬态舞台标签与 {@code frameState.stageState()} 零偏差。
	 */
	public FramePreparationStatus prepareFrameFromState(
		@Nullable CompiledTimelineSnapshot snapshot,
		VideoExportFrameState frameState
	) {
		ClientThreadGuard.assertClientThread();
		lastApplyVerification = null;
		if (frameState == null) {
			throw new IllegalArgumentException("frameState must not be null");
		}
		if (snapshot == null) {
			return prepareFrame(frameState.timelineTimeSeconds());
		}
		ExportStageStateApplier.ApplyPlan plan = ExportStageStateApplier.plan(snapshot, frameState);
		double timeSeconds = plan.timelineTimeSeconds();
		host.clearMutationReceipts();
		prepareFrameCommon(timeSeconds);
		host.setCompiledPlayback(snapshot);
		host.playbackEngine().load(snapshot);
		WorldRestorePhase restorePhase = host.restoreTimelineMutationSnapshot();
		if (restorePhase == WorldRestorePhase.FAILED) {
			return FramePreparationStatus.FAILED;
		}
		if (restorePhase == WorldRestorePhase.RESTORING) {
			return FramePreparationStatus.WAITING_FOR_WORLD;
		}
		MinecraftClient mc = MinecraftClient.getInstance();
		World world = mc != null ? mc.world : null;
		int preloadedBlocks = 0;
		boolean authoritativeWorld = world != null
			&& com.beatblock.client.WorldMutationCapability.resolve(world).allowsAuthoritativeWrites();
		if (world != null && !authoritativeWorld) {
			LOGGER.warn("Export frame {} aborted: authoritative world mutation unavailable",
				frameState.frameIndex());
			com.beatblock.client.AuthoritativeConstructionGate.notifyUnsupportedOnce();
			return FramePreparationStatus.FAILED;
		}
			Map<BlockPos, net.minecraft.block.BlockState> buildBaseline = Map.of();
			if (authoritativeWorld) {
				List<BlockPos> preloadPositions = plan.requiredMutationPositions().isEmpty()
					? plan.requiredBuildBlockPositions()
					: plan.requiredMutationPositions();
				preloadedBlocks = preloadPositions.size();
				ExportChunkPreloader.ensureChunksLoadedAndAwait(
					world,
					preloadPositions,
					BeatBlockAuthoritativeWorldMutator.DEFAULT_AWAIT_TIMEOUT
				);
				// BB-272: freeze baseline after journal restore, before reconstruction.
				buildBaseline = com.beatblock.timeline.playback.BuildWorldProgressSampler.captureBaseline(
					preloadPositions, world::getBlockState);
				try {
					host.tickExportReconstruction(timeSeconds, world);
				} catch (StrictMutationFailedException ex) {
					LOGGER.warn(
						"Export frame {} aborted: strict mutation failure {}",
						frameState.frameIndex(),
						ex.receipt().outcome());
					return FramePreparationStatus.FAILED;
				}
				if (!host.requireStrictMutationSuccess()) {
					LOGGER.warn("Export frame {} aborted: mutation receipt gate failed", frameState.frameIndex());
					return FramePreparationStatus.FAILED;
				}
				noteExportSampleCompleted(timeSeconds);
			} else {
				// Digest-only path when no world (unit tests / export bootstrap); never READY for capture.
				host.syncStageEventsFormal(timeSeconds);
				var engine = host.ctx().blockAnimationEngine();
				if (engine != null) {
					var buildSequencer = engine.getBuildSequencer();
					if (buildSequencer != null) {
						buildSequencer.setExecutionPolicy(
							PlaybackExecutionMode.EXPORT_RECONSTRUCTION.buildPolicy());
					}
					engine.tick(
						timeSeconds,
						null,
						WorldMutationSink.NO_OP,
						com.beatblock.engine.influence.InfluenceSamplingIntent.EXPORT_FRAME);
					noteExportSampleCompleted(timeSeconds);
				}
			}
			com.beatblock.client.MutationReceipt receipt = authoritativeWorld
				? host.lastMutationReceiptSnapshot()
				: null;
			// BB-261: Applied digests come from authoritative BlockState readback after mutation
			// settlement — sequencer Submitted (placedCount) must not alone VERIFIED.
			Map<String, com.beatblock.timeline.playback.BuildProgressDigest> worldApplied =
				authoritativeWorld && world != null
					? com.beatblock.timeline.playback.BuildWorldProgressSampler.sample(
						snapshot, timeSeconds, world::getBlockState)
					: null;
			boolean expectsBuild = frameState.stageState() != null
				&& frameState.stageState().buildProgress() != null
				&& !frameState.stageState().buildProgress().isEmpty();
			// BB-284: with authoritative world, prefix digests are diagnostic only — pass null so
			// digest inequality cannot veto before full-region verify.
			Map<String, com.beatblock.timeline.playback.BuildProgressDigest> appliedForVerify =
				(authoritativeWorld && expectsBuild)
					? null
					: (expectsBuild
						? (worldApplied != null && !worldApplied.isEmpty() ? worldApplied : null)
						: worldApplied);
			ExportStageStateApplier.ApplyVerification verification = ExportStageStateApplier.verifyDigestAlignment(
				snapshot,
				frameState,
				host.lastAppliedStageLabels(),
				preloadedBlocks,
				appliedForVerify,
				receipt
			);
			if (authoritativeWorld && world != null && expectsBuild
				&& !verification.isStructuralFailure()) {
				// BB-289: structural gate uses VerificationFailure, not mismatchDetail strings.
				var region = com.beatblock.timeline.playback.BuildWorldProgressSampler.verifyFullRegion(
					snapshot, timeSeconds, world::getBlockState, buildBaseline);
				if (region.verified()) {
					Map<String, com.beatblock.timeline.playback.BuildProgressDigest> expectedProgress =
						frameState.stageState() != null ? frameState.stageState().buildProgress() : Map.of();
					if (worldApplied != null && !java.util.Objects.equals(expectedProgress, worldApplied)) {
						LOGGER.warn(
							"Export frame {} prefix digest diagnostic mismatch (region VERIFIED): expected={} applied={}",
							frameState.frameIndex(),
							expectedProgress,
							worldApplied
						);
					}
					verification = new ExportStageStateApplier.ApplyVerification(
						true,
						verification.expectedStageLabels(),
						verification.appliedStageLabels(),
						verification.preloadedBlockCount(),
						null,
						true,
						ExportStageStateApplier.BuildAlignment.VERIFIED,
						ExportStageStateApplier.VerificationFailure.NONE
					);
				} else {
					boolean missing = region.alignment()
						== com.beatblock.timeline.playback.BuildWorldProgressSampler.RegionAlignment.UNVERIFIED;
					ExportStageStateApplier.BuildAlignment align = missing
						? ExportStageStateApplier.BuildAlignment.UNVERIFIED
						: ExportStageStateApplier.BuildAlignment.MISMATCH;
					ExportStageStateApplier.VerificationFailure failure = missing
						? ExportStageStateApplier.VerificationFailure.MISSING_EVIDENCE
						: ExportStageStateApplier.VerificationFailure.WORLD_STATE_MISMATCH;
					verification = new ExportStageStateApplier.ApplyVerification(
						false,
						verification.expectedStageLabels(),
						verification.appliedStageLabels(),
						verification.preloadedBlockCount(),
						region.detail() != null ? region.detail() : "full-region BUILD verify failed",
						true,
						align,
						failure
					);
				}
			}
			lastApplyVerification = verification;
			if (!verification.aligned()
				|| verification.buildAlignment() == ExportStageStateApplier.BuildAlignment.UNVERIFIED
				|| verification.buildAlignment() == ExportStageStateApplier.BuildAlignment.MISMATCH) {
				LOGGER.warn(
					"Export stage apply digest mismatch at frame {} (t={}s, alignment={}): {}",
					frameState.frameIndex(),
					timeSeconds,
					verification.buildAlignment(),
					verification.mismatchDetail()
				);
				return FramePreparationStatus.FAILED;
			}
			return authoritativeWorld ? FramePreparationStatus.READY : FramePreparationStatus.WAITING_FOR_WORLD;
		}

	private void prepareFrameCommon(double timeSeconds) {
		if (isolated) {
			host.setDriving(false);
			host.setDrivingCompilePolicy(CompilePolicy.STRICT);
		} else {
			host.stopOrdinaryPlayback();
			host.seekPreviewClock(timeSeconds);
		}
		// BB-334: do not treat per-frame schedule rebuild as a new play round.
		host.resetTimelineAnimationSchedulingForExportFrame(lastExportSampleTimeSeconds());
	}

	void noteExportSampleCompleted(double timeSeconds) {
		lastExportSampleTimeBits.set(Double.doubleToRawLongBits(timeSeconds));
	}

	/** Reset export sample chain when isolation begins/ends. */
	void resetExportSampleChain() {
		lastExportSampleTimeBits.set(Double.doubleToRawLongBits(Double.NaN));
	}

	/** Previous ordered export sample (BB-339/343); may be NaN before first seed/frame. */
	public double lastExportSampleTimeSeconds() {
		return Double.longBitsToDouble(lastExportSampleTimeBits.get());
	}

	private void freeze(ExportPresentationSnapshot snapshot) {
		restorePresentation(snapshot);
		restoreCamera(snapshot);
	}

	private void restorePresentation(ExportPresentationSnapshot snapshot) {
			PresentationStateCoordinator presentation = host.presentation();
			// Overlays first (tint/flash; lighting only if VFX carries it), then snapshot lighting
			// wins as the export-session owner (BB-275/276).
			presentation.restoreExportVfxOverlays(snapshot.vfxState(), snapshot.restoreTimelineTimeSeconds());
			presentation.syncEnvironmentLighting(snapshot.environmentLighting().toPayload("export-restore"));
			presentation.restoreClientWeather(snapshot.rainGradient(), snapshot.thunderGradient());
			var mixer = host.ctx().stemMixer();
			if (mixer != null) {
				mixer.restoreStemGains(snapshot.stemGains());
			}
		}

	private void restoreCamera(ExportPresentationSnapshot snapshot) {
		var runtime = CameraRuntime.getInstance();
		var sample = snapshot.preExportCameraSample();
		if (snapshot.cameraOwner() == CameraRuntime.Owner.TIMELINE && sample != null) {
			runtime.setOwner(CameraRuntime.Owner.TIMELINE);
			runtime.applyTimelineSample(sample);
			return;
		}
		runtime.setOwner(CameraRuntime.Owner.PLAYER);
		if (sample != null) {
			runtime.syncPlayerToSample(sample);
		}
	}

	private @Nullable ExportVfxState captureExportVfxStateAt(double seekSeconds) {
		var timeline = host.ctx().timeline();
		if (timeline == null) {
			return null;
		}
		try {
			CompiledTimelineSnapshot program = TimelineCompiler.compileForPlayback(
				timeline,
				host.ctx().blockAnimationEngine(),
				host.ctx().buildLayerManager()
			);
			return ExportVfxState.resolve(program.globalEvents(), seekSeconds);
		} catch (TimelineCompilationException ex) {
			return null;
		}
	}
}
