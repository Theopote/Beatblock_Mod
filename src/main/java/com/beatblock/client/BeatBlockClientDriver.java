package com.beatblock.client;

import com.beatblock.BeatBlock;
import com.beatblock.client.camera.TimelineCameraController;
import com.beatblock.client.export.ExportPlaybackBridge;
import com.beatblock.client.export.ExportPresentationSnapshot;
import com.beatblock.client.layer.BuildLayerWorldStore;
import com.beatblock.client.vfx.VfxEmitter;
import com.beatblock.engine.BuildExecutionPolicy;
import com.beatblock.engine.WorldMutationSink;
import com.beatblock.engine.influence.InfluenceFrame;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.TimelineAnimationActionMode;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompiledGlobalEvent;
import com.beatblock.timeline.playback.GlobalEventExecutor;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompilePolicy;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.PlaybackPhase;
import com.beatblock.timeline.playback.WorldReconstructReason;
import com.beatblock.engine.influence.InfluenceSamplingIntent;
import net.minecraft.client.MinecraftClient;
import net.minecraft.world.World;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 第 3 层 — 客户端播放编排：按 Timeline 时钟推进音频预览与舞台/相机回放。
 * <p>
 * Delegates to {@link PresentationStateCoordinator}, {@link StageEventDispatcher},
 * {@link ExportPlaybackBridge}, and {@link StagePlaybackCoordinator}.
 * Retains transport flags, world-mutation snapshot restore, and client tick orchestration.
 */
public final class BeatBlockClientDriver {

	public record TimelineActionExecutionReport(
		long timestampMs,
		String eventId,
		String targetObjectId,
		TimelineAnimationActionMode actionMode,
		int mutationCount,
		String status,
		String detail
	) {}

	private static BeatBlockClientDriver instance;

	private final Supplier<BeatBlockContext> contextSource;

	private volatile long lastTickNanos;
	private volatile boolean driving;
	/** True after formal reconstruct until the next authoritative engine.tick (BB-151). */
	private volatile boolean reconstructAwaitingEngineTick;
	/** Compile policy chosen when driving started; reused for hot-reload. */
	private CompilePolicy drivingCompilePolicy = CompilePolicy.STRICT;
	private final PresentationStateCoordinator presentation;
	private final StageEventDispatcher stageEventDispatcher;
	private final ExportPlaybackBridge exportBridge;
	private final StagePlaybackCoordinator stagePlayback;
	/** Active journal for the current world session — replaced on every join (BB-053). */
	private volatile TimelineWorldMutationJournal timelineMutationJournal = newTimelineJournal();
	/** Unresolved journals detached from active tick/chunk paths; same-process archive retry only. */
	private final List<TimelineWorldMutationJournal> quarantinedJournals = new ArrayList<>();
	private final MutationReceiptAccumulator receiptAccumulator = new MutationReceiptAccumulator();
	private final BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier mutationBarrier =
		new BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier();
	private static final AtomicLong WORLD_SESSION_SEQ = new AtomicLong(0L);
	private volatile long worldSessionId;
	private volatile @org.jspecify.annotations.Nullable WorldArchiveId worldArchiveId;
	private volatile WorldRestorePhase worldRestorePhase = WorldRestorePhase.IDLE;
	private @org.jspecify.annotations.Nullable CompletableFuture<?> pendingWorldRestore;
	private volatile boolean exportStrictMutationAbort;
	private volatile TimelineActionExecutionReport lastTimelineActionExecutionReport;
	private final Map<String, TimelineActionExecutionReport> timelineActionReportByEventId = new ConcurrentHashMap<>();
	private static final int MAX_ACTION_REPORT_CACHE_SIZE = 4096;
	/**
	 * One-shot Influence sampling after formal Seek/Loop reconstruct (BB-337).
	 * Execution mode (write policy) stays separate. Not consumed while RESTORING.
	 */
	private volatile @org.jspecify.annotations.Nullable InfluenceSamplingIntent latchedSamplingIntent;

	private static TimelineWorldMutationJournal newTimelineJournal() {
		TimelineWorldMutationJournal journal = new TimelineWorldMutationJournal();
		journal.setOwnerTag("timeline");
		return journal;
	}

	public BeatBlockClientDriver(Supplier<BeatBlockContext> contextSource) {
		this.contextSource = contextSource != null ? contextSource : BeatBlock::getContext;
		BeatBlockAuthoritativeWorldMutator.installReceiptConsumer(this.receiptAccumulator::record);
		BeatBlockAuthoritativeWorldMutator.installMutationBarrier(this.mutationBarrier);
		this.receiptAccumulator.bindMutationSession(
			BeatBlockAuthoritativeWorldMutator.currentMutationSession());
		this.presentation = new PresentationStateCoordinator(
			this.contextSource,
			this::isExportIsolated
		);
		this.stagePlayback = new StagePlaybackCoordinator(new StagePlaybackCoordinator.Host() {
			@Override
			public BeatBlockContext ctx() {
				return BeatBlockClientDriver.this.ctx();
			}

			@Override
			public boolean isExportIsolated() {
				return BeatBlockClientDriver.this.isExportIsolated();
			}

			@Override
			public double exportPreviousSampleTimeSeconds() {
				return exportBridge.lastExportSampleTimeSeconds();
			}

			@Override
			public CompilePolicy drivingCompilePolicy() {
				return drivingCompilePolicy;
			}

			@Override
			public void setDrivingCompilePolicy(CompilePolicy policy) {
				drivingCompilePolicy = policy != null ? policy : CompilePolicy.STRICT;
			}

				@Override
				public WorldRestorePhase restoreTimelineMutationSnapshot() {
					return BeatBlockClientDriver.this.restoreTimelineMutationSnapshot();
				}

				@Override
				public void clearGlobalVfxPresentation() {
					BeatBlockClientDriver.this.clearGlobalVfxPresentation();
				}

			@Override
			public void syncStatefulGlobalVfx(
				@org.jspecify.annotations.Nullable CompiledTimelineSnapshot program,
				double timeSeconds
			) {
				presentation.syncStateful(program, timeSeconds);
			}

				@Override
				public com.beatblock.timeline.playback.StageDispatchOutcome applyStageEvent(
					TimelineAnimationEvent event,
					@org.jspecify.annotations.Nullable CompiledStageEvent compiledHint,
					boolean previewOnly,
					double[] referenceBeats,
					double bpm
				) {
					return applyTimelineActionEvent(event, compiledHint, previewOnly, referenceBeats, bpm);
				}

			@Override
			public void advanceStageMutationsTo(double timeSeconds, boolean previewOnly) {
				BeatBlockClientDriver.this.advanceStageMutationsTo(timeSeconds, previewOnly);
			}

			@Override
			public void onCompiledGlobalEvent(CompiledGlobalEvent event) {
				BeatBlockClientDriver.this.onCompiledGlobalEvent(event);
			}

			@Override
			public com.beatblock.timeline.playback.WorldReconstructReason consumePendingWorldReconstructReason() {
				return BeatBlockClientDriver.this.consumePendingWorldReconstructReason();
			}

				@Override
				public void resetTimelineAnimationScheduling() {
					BeatBlockClientDriver.this.resetTimelineAnimationScheduling();
				}

					@Override
					public void onWorldRestoreStarting() {
						BeatBlockClientDriver.this.onWorldRestoreStarting();
					}

					@Override
					public void onWorldReconstructStarting() {
						BeatBlockClientDriver.this.onWorldReconstructStarting(
							null, 0.0);
					}

					@Override
					public void onWorldReconstructStarting(
						com.beatblock.timeline.playback.@org.jspecify.annotations.Nullable WorldReconstructReason reason,
						double targetTimeSeconds
					) {
						BeatBlockClientDriver.this.onWorldReconstructStarting(reason, targetTimeSeconds);
					}

						@Override
						public void pauseTransportForHotReload() {
							BeatBlockClientDriver.this.pauseTransportForHotReload();
						}

							@Override
							public ReconstructSettle reconstructionSettle() {
								return BeatBlockClientDriver.this.reconstructionSettle(0.0);
							}

							@Override
							public ReconstructSettle reconstructionSettle(double targetTimeSeconds) {
								return BeatBlockClientDriver.this.reconstructionSettle(targetTimeSeconds);
							}

							@Override
							public void completeTransportAfterReconstruct(double timeSeconds) {
								BeatBlockClientDriver.this.completeTransportAfterReconstruct(timeSeconds);
							}

							@Override
							public void onReconstructionSettleFailed() {
								BeatBlockClientDriver.this.onReconstructionSettleFailed();
							}
					});
			this.exportBridge = new ExportPlaybackBridge(new ExportPlaybackBridge.Host() {
			@Override
			public BeatBlockContext ctx() {
				return BeatBlockClientDriver.this.ctx();
			}

			@Override
			public PresentationStateCoordinator presentation() {
				return presentation;
			}

			@Override
			public double previewTimelineTimeSeconds() {
				return previewTimelineTimeSecondsInternal();
			}

			@Override
			public void seekPreviewClock(double timeSeconds) {
				BeatBlockClientDriver.this.seekPreviewClock(timeSeconds);
			}

			@Override
			public void stopOrdinaryPlayback() {
				stopPlaybackInternal();
			}

			@Override
			public void resetTimelineAnimationScheduling() {
				BeatBlockClientDriver.this.resetTimelineAnimationScheduling();
			}

			@Override
			public void resetTimelineAnimationSchedulingForExportFrame(double previousExportSampleTime) {
				BeatBlockClientDriver.this.resetTimelineAnimationSchedulingForExportFrame(
					previousExportSampleTime);
			}

			@Override
			public void clearGlobalVfxPresentation() {
				BeatBlockClientDriver.this.clearGlobalVfxPresentation();
			}

			@Override
			public void setDriving(boolean value) {
				driving = value;
			}

			@Override
			public void setDrivingCompilePolicy(CompilePolicy policy) {
				drivingCompilePolicy = policy != null ? policy : CompilePolicy.STRICT;
			}

			@Override
			public void setCompiledPlayback(@org.jspecify.annotations.Nullable CompiledTimelineSnapshot snapshot) {
				stagePlayback.setFormalProgram(snapshot);
			}

			@Override
			public PlaybackEngine playbackEngine() {
				return stagePlayback.formalEngine();
			}

				@Override
				public WorldRestorePhase restoreTimelineMutationSnapshot() {
					return BeatBlockClientDriver.this.restoreTimelineMutationSnapshot();
				}

				@Override
				public void tickExportReconstruction(double timeSeconds, @org.jspecify.annotations.Nullable World world) {
					tickBlockAnimationEngine(timeSeconds, PlaybackExecutionMode.EXPORT_RECONSTRUCTION, world);
				}

			@Override
			public void syncStageEventsFormal(double timeSeconds) {
				stagePlayback.sync(timeSeconds, false);
			}

				@Override
				public Map<String, String> lastAppliedStageLabels() {
					return stagePlayback.lastAppliedStageLabels();
				}

					@Override
					public void clearMutationReceipts() {
						receiptAccumulator.clear();
						exportStrictMutationAbort = false;
					}

					@Override
					public MutationReceipt lastMutationReceiptSnapshot() {
						return receiptAccumulator.snapshot();
					}

						@Override
							public Map<String, com.beatblock.timeline.playback.BuildProgressDigest> lastSubmittedBuildProgress() {
								var engine = ctx().blockAnimationEngine();
								if (engine == null || engine.getBuildSequencer() == null) {
									return Map.of();
								}
								return engine.getBuildSequencer().snapshotSubmittedProgress();
							}

					@Override
					public boolean requireStrictMutationSuccess() {
						boolean ok = receiptAccumulator.requireStrictSuccess() && !exportStrictMutationAbort;
						if (!ok) {
							exportStrictMutationAbort = true;
						}
						return ok;
					}

					@Override
					public void beginExportMutationSession() {
						long session = BeatBlockAuthoritativeWorldMutator.beginMutationSession();
						receiptAccumulator.clear();
						receiptAccumulator.bindMutationSession(session);
						exportStrictMutationAbort = false;
						timelineMutationJournal.setRecoveryPolicy(JournalRecoveryPolicy.MUST_RESTORE);
					}

				@Override
				public void cancelExportMutationSession() {
					BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
					exportStrictMutationAbort = false;
				}
			});
			this.stageEventDispatcher = new StageEventDispatcher(
			new StageEventDispatcher.Host() {
				@Override
				public BeatBlockContext ctx() {
					return BeatBlockClientDriver.this.ctx();
				}

				@Override
				public @org.jspecify.annotations.Nullable CompiledStageEvent resolveCompiled(
					TimelineAnimationEvent event
				) {
					return stagePlayback.findCompiledStage(event);
				}

				@Override
				public void recordActionReport(
					TimelineAnimationEvent event,
					int mutationCount,
					String status,
					String detail
				) {
					BeatBlockClientDriver.this.recordActionReport(event, mutationCount, status, detail);
				}

				@Override
				public WorldMutationSink worldMutationSink(World world, boolean exportIsolated) {
					return BeatBlockClientDriver.this.worldMutationSink(world, exportIsolated);
				}
			},
			this::isExportIsolated
		);
	}

	private boolean isExportIsolated() {
		return exportBridge.isIsolated();
	}

	public static void install(Supplier<BeatBlockContext> contextSource) {
		instance = new BeatBlockClientDriver(contextSource);
	}

	static void resetForTests() {
		BeatBlockAuthoritativeWorldMutator.installReceiptConsumer(null);
		BeatBlockAuthoritativeWorldMutator.installMutationBarrier(null);
		instance = null;
	}

	/** Test helper: bind a fresh active journal to an explicit archive (BB-053). */
	static void bindWorldArchiveForTests(WorldArchiveId archive) {
		BeatBlockClientDriver driver = requireInstance();
		driver.worldSessionId = WORLD_SESSION_SEQ.incrementAndGet();
		driver.worldArchiveId = archive;
		driver.timelineMutationJournal = newTimelineJournal();
		driver.timelineMutationJournal.bindWorldSession(driver.worldSessionId, archive);
		boolean adopted = driver.tryAdoptQuarantineForCurrentArchive();
		if (!adopted) {
			driver.worldRestorePhase = WorldRestorePhase.IDLE;
			driver.pendingWorldRestore = null;
		}
	}

	/** Test helper: leave world and quarantine unresolved active journal. */
	static void releaseWorldSessionForTests() {
		requireInstance().releaseWorldSession();
	}

	static TimelineWorldMutationJournal activeJournalForTests() {
		return requireInstance().timelineMutationJournal;
	}

	static int quarantinedJournalCountForTests() {
		BeatBlockClientDriver driver = requireInstance();
		synchronized (driver.quarantinedJournals) {
			return driver.quarantinedJournals.size();
		}
	}

	static WorldRestorePhase worldRestorePhaseForTests() {
		return requireInstance().worldRestorePhase;
	}

	static WorldRestorePhase pollRestoreForTests() {
		return requireInstance().restoreTimelineMutationSnapshot();
	}

	static void markMustRestoreForTests() {
		requireInstance().timelineMutationJournal.setRecoveryPolicy(JournalRecoveryPolicy.MUST_RESTORE);
	}

	static BeatBlockAuthoritativeWorldMutator.ServerMutationBarrier mutationBarrierForTests() {
		return requireInstance().mutationBarrier;
	}

	/** Test hook: force FAILED restore phase with retained journal (export / adopt). */
	static void markRestoreFailedForTests() {
		BeatBlockClientDriver driver = requireInstance();
		driver.worldRestorePhase = WorldRestorePhase.FAILED;
		driver.pendingWorldRestore = null;
	}

	/** Test hook: settle gate used after formal reconstruct (BB-155 / BB-156). */
	static ReconstructSettle reconstructionSettleForTests(double targetTimeSeconds) {
		return requireInstance().reconstructionSettle(targetTimeSeconds);
	}

	/** Test hook: settle FAILED side effects (BB-157). */
	static void onReconstructionSettleFailedForTests() {
		requireInstance().onReconstructionSettleFailed();
	}

	/** Test hook: first-tick BUILD flush latch. */
	static void setReconstructAwaitingEngineTickForTests(boolean awaiting) {
		requireInstance().reconstructAwaitingEngineTick = awaiting;
	}

	static boolean reconstructAwaitingEngineTickForTests() {
		return requireInstance().reconstructAwaitingEngineTick;
	}

	/** Test hook: inject cumulative receipt stats without journal pending work (BB-156). */
	static void recordMutationReceiptForTests(MutationReceipt receipt) {
		requireInstance().receiptAccumulator.record(
			receipt, BeatBlockAuthoritativeWorldMutator.currentMutationSession());
	}

	static ExportPlaybackBridge exportBridgeForTests() {
		return requireInstance().exportBridge;
	}

	/** Current world/playback session id (0 when unbound). */
	public static long currentWorldSessionId() {
		BeatBlockClientDriver driver = instance;
		return driver != null ? driver.worldSessionId : 0L;
	}

	public static @org.jspecify.annotations.Nullable WorldArchiveId currentWorldArchiveId() {
		BeatBlockClientDriver driver = instance;
		return driver != null ? driver.worldArchiveId : null;
	}

	public static void onWorldJoined() {
		requireInstance().bindNewWorldSession();
	}

	public static void onWorldLeft() {
		BeatBlockClientDriver driver = instance;
		if (driver != null) {
			driver.releaseWorldSession();
		}
	}

	private void bindNewWorldSession() {
		worldSessionId = WORLD_SESSION_SEQ.incrementAndGet();
		WorldArchiveId archive = BuildLayerWorldStore.currentArchiveId(MinecraftClient.getInstance());
		worldArchiveId = archive;
		// Always a fresh empty active journal — never rebind unresolved entries to a new archive (BB-053).
		timelineMutationJournal = newTimelineJournal();
		timelineMutationJournal.bindWorldSession(worldSessionId, archive);
		boolean adopted = tryAdoptQuarantineForCurrentArchive();
		var layers = ctx().buildLayerManager();
		if (layers != null) {
			layers.bindLayerWorldSession(worldSessionId, archive);
		}
		BeatBlockAuthoritativeWorldMutator.beginMutationSession();
		receiptAccumulator.clear();
		exportStrictMutationAbort = false;
		MinecraftClient mc = MinecraftClient.getInstance();
		AuthoritativeConstructionGate.onWorldSessionChanged(mc != null ? mc.world : null);
		// Do not overwrite FAILED set by quarantine adopt (BB-062).
		if (!adopted) {
			worldRestorePhase = WorldRestorePhase.IDLE;
			pendingWorldRestore = null;
		}
	}

	private void releaseWorldSession() {
		AuthoritativeConstructionGate.onWorldSessionChanged(null);
		BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
		BarrierResult barrier = mutationBarrier.awaitAllStrict(
			BeatBlockAuthoritativeWorldMutator.DEFAULT_AWAIT_TIMEOUT);
		TimelineWorldMutationJournal leaving = timelineMutationJournal;
		boolean needsRestore = !leaving.isEmpty() || leaving.hasPendingRestores() || leaving.mustRestore();
		if (needsRestore) {
			boolean restored = barrier.canProceed()
				&& BeatBlockAuthoritativeWorldMutator.restoreJournalAndAwait(
					leaving,
					BeatBlockAuthoritativeWorldMutator.DEFAULT_AWAIT_TIMEOUT
				);
			if (!restored || !leaving.isEmpty() || leaving.hasPendingRestores()) {
				// Quarantine — do not discard OriginalState; detach from active paths (BB-053).
				quarantineJournal(leaving);
				worldRestorePhase = WorldRestorePhase.FAILED;
				BeatBlock.LOGGER.warn(
					"BeatBlock: world leave quarantine unresolved journal (size={} archive={})",
					leaving.size(), leaving.archiveId());
			} else {
				leaving.discardAndUnbind();
				worldRestorePhase = WorldRestorePhase.IDLE;
			}
		} else {
			leaving.discardAndUnbind();
			worldRestorePhase = WorldRestorePhase.IDLE;
		}
		var layers = ctx().buildLayerManager();
		if (layers != null) {
			layers.releaseLayerWorldSession();
		}
		var editor = ctx().timelineEditor();
		if (editor != null) {
			editor.getCommandManager().clearPending();
		}
		timelineMutationJournal = newTimelineJournal();
		worldSessionId = 0L;
		worldArchiveId = null;
		pendingWorldRestore = null;
		receiptAccumulator.clear();
		exportStrictMutationAbort = false;
	}

	private void quarantineJournal(TimelineWorldMutationJournal journal) {
		if (journal == null) return;
		// Recovery responsibility only — drop cancelled performance pending (BB-062).
		journal.prepareQuarantinedRecovery();
		journal.unbindWorldSession();
		synchronized (quarantinedJournals) {
			if (!quarantinedJournals.contains(journal)) {
				quarantinedJournals.add(journal);
			}
		}
	}

	/**
	 * Same-process re-entry to the owning archive may resume quarantined recovery.
	 *
	 * @return true when a quarantined journal was adopted (phase already RESTORING)
	 */
	private boolean tryAdoptQuarantineForCurrentArchive() {
		WorldArchiveId archive = worldArchiveId;
		if (archive == null || archive.isEphemeral()) {
			if (archive != null && archive.isEphemeral()) {
				BeatBlock.LOGGER.warn(
					"BeatBlock: skip quarantine auto-adopt for ephemeral archive identity");
			}
			return false;
		}
		synchronized (quarantinedJournals) {
			Iterator<TimelineWorldMutationJournal> it = quarantinedJournals.iterator();
			while (it.hasNext()) {
				TimelineWorldMutationJournal q = it.next();
				if (q.belongsToArchive(archive) && (!q.isEmpty() || q.hasPendingRestores() || q.mustRestore())) {
					it.remove();
					q.prepareQuarantinedRecovery();
					timelineMutationJournal = q;
					q.bindWorldSession(worldSessionId, archive);
					// Enter RESTORING so tick polls restore — do not park FAILED with null pending (BB-080).
					worldRestorePhase = WorldRestorePhase.RESTORING;
					pendingWorldRestore = null;
					BeatBlock.LOGGER.info(
						"BeatBlock: re-adopted quarantined journal for archive {} (size={})",
						archive, q.size());
					return true;
				}
			}
		}
		return false;
	}

		/** Project switch: invalidate late mutation writes and drop presentation baseline (BB-275). */
		public static void onProjectSwitch() {
			BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
			BeatBlockClientDriver driver = instance;
			if (driver != null) {
				driver.receiptAccumulator.clear();
				driver.exportStrictMutationAbort = false;
				driver.presentation.discardBaseline();
			}
		}

		/**
		 * Close / New / Open success: full presentation teardown via coordinator (BB-275).
		 * Safe when driver is unavailable (unit tests).
		 */
		public static void clearPresentationAfterProjectReset() {
			BeatBlockClientDriver driver = instance;
			if (driver == null) {
				com.beatblock.client.render.GlobalVisualEffectOverlay.clear();
				com.beatblock.automap.vfx.EnvironmentLightingRuntime.clear();
				return;
			}
			driver.presentation.clearAfterIsolationReleased();
			driver.presentation.discardBaseline();
		}

	static @org.jspecify.annotations.Nullable CompiledTimelineSnapshot compiledPlaybackForTests() {
		return instance != null ? instance.stagePlayback.formalProgram() : null;
	}

	static int scheduledStageCountForTests() {
		return instance != null ? instance.stagePlayback.scheduledStageCount() : 0;
	}

	/** 单元测试：驱动 scrub 预览 reconstruct（不写世界）。 */
	static void syncPreviewStageForTests(double timeSeconds) {
		requireInstance().syncPreviewStageForTestsInternal(timeSeconds);
	}

	/**
	 * BB-341: sync → gate → consume intent → engine.tick without requiring {@code MinecraftClient.world}.
	 * Production Seek/Loop latch must be observed through this path (not hand-fed SEEK_POSE).
	 */
	static void sampleInfluenceForTests(double timeSeconds, PlaybackExecutionMode mode) {
		requireInstance().tickBlockAnimationEngine(timeSeconds, mode, null);
	}

	/** Sync formal/preview stage only — may latch Seek/Loop intent without consuming it. */
	static void syncStageEventsForTests(double timeSeconds, boolean previewOnly) {
		requireInstance().syncStageEvents(timeSeconds, previewOnly);
	}

	static @org.jspecify.annotations.Nullable InfluenceSamplingIntent latchedSamplingIntentForTests() {
		return requireInstance().latchedSamplingIntent;
	}

	static void forceWorldRestorePhaseForTests(WorldRestorePhase phase) {
		requireInstance().worldRestorePhase = phase != null ? phase : WorldRestorePhase.IDLE;
	}

	private void syncPreviewStageForTestsInternal(double timeSeconds) {
		ClientThreadGuard.assertClientThread();
		stagePlayback.syncPreviewForTests(timeSeconds);
	}

	/** Advances formal playback to {@code timeSeconds} while driving (test helper). */
	static void advanceFormalPlaybackForTests(double timeSeconds) {
		requireInstance().advanceFormalPlaybackForTestsInternal(timeSeconds);
	}

	private void advanceFormalPlaybackForTestsInternal(double timeSeconds) {
		ClientThreadGuard.assertClientThread();
		if (!driving || stagePlayback.formalProgram() == null) {
			return;
		}
		stagePlayback.advanceFormalForTests(timeSeconds);
	}

	public static @org.jspecify.annotations.Nullable CompiledTimelineSnapshot compiledPlayback() {
		return instance != null ? instance.stagePlayback.formalProgram() : null;
	}

	private static BeatBlockClientDriver requireInstance() {
		if (instance == null) {
			install(BeatBlock::getContext);
		}
		return instance;
	}

	private BeatBlockContext ctx() {
		return contextSource.get();
	}

	public static void onClientTick() {
		requireInstance().tick();
	}

	public static void onWorldChunkLoaded(World world) {
		BeatBlockClientDriver driver = instance;
		if (driver == null || world == null) return;
		TimelineWorldMutationJournal journal = driver.timelineMutationJournal;
		if (!journal.acceptsWorld(driver.worldArchiveId, driver.worldSessionId)) {
			return;
		}
		// RESTORING/FAILED: restore path only — never re-apply performance pending (BB-072).
		if (driver.isPerformanceMutationRetryBlocked()) {
			return;
		}
		if (journal.needsRetry()) {
			BeatBlockAuthoritativeWorldMutator.retryJournaledAsync(journal, world);
		}
	}

	/** True while restore owns the journal — performance pending retry is forbidden (BB-072). */
	boolean isPerformanceMutationRetryBlocked() {
		return worldRestorePhase == WorldRestorePhase.RESTORING
			|| worldRestorePhase == WorldRestorePhase.FAILED;
	}

	/** Whether global restore forbids construction / hide re-apply (BB-072 / BB-079). */
	public static boolean blocksPerformanceMutationRetry() {
		BeatBlockClientDriver driver = instance;
		return driver != null && driver.isPerformanceMutationRetryBlocked();
	}

	void tick() {
		ClientThreadGuard.assertClientThread();
		MinecraftClient mc = MinecraftClient.getInstance();
		World world = mc != null ? mc.world : null;
		var engine = ctx().blockAnimationEngine();
		if (engine != null && mc != null && mc.gameRenderer != null && mc.gameRenderer.getCamera() != null) {
			var camera = mc.gameRenderer.getCamera();
			engine.setRuntimeCameraPosition(camera.getCameraPos());
			engine.setRuntimeCameraOrientation(camera.getYaw(), camera.getPitch());
		}
		PlaybackExecutionMode mode = currentExecutionMode();
		// Independent restore poll — must not depend on Seek latch (BB-057).
		if (worldRestorePhase == WorldRestorePhase.RESTORING
			|| (worldRestorePhase == WorldRestorePhase.FAILED && pendingWorldRestore != null)) {
			restoreTimelineMutationSnapshot();
		} else if (mode != PlaybackExecutionMode.EXPORT_RECONSTRUCTION) {
			// Ordinary playback: reclaim completed Futures so Barrier does not grow unboundedly (BB-071).
			mutationBarrier.reclaimCompleted();
		}
		// RESTORING/FAILED: do not retry cancelled performance pending (BB-072).
		if (world != null && mode != PlaybackExecutionMode.EXPORT_RECONSTRUCTION
			&& !isPerformanceMutationRetryBlocked()
			&& timelineMutationJournal.acceptsWorld(worldArchiveId, worldSessionId)
			&& timelineMutationJournal.needsRetry()) {
			BeatBlockAuthoritativeWorldMutator.retryJournaledAsync(timelineMutationJournal, world);
		}
		if (!mode.blocksOrdinaryClientTick()) {
			com.beatblock.client.camera.TimelineCameraController.getInstance().tick();
			// BB-297 / R4-03: tick retries respect backoff; explicit Stop recovery uses
			// retryPendingAudioRelease() which bypasses the delay.
			presentation.retryPendingAudioReleaseOnTick();
		}

		// 导出重建由 VideoExportCoordinator 独占驱动，禁止普通 preview/realtime tick 推进同一引擎
		if (mode.blocksOrdinaryClientTick()) {
			return;
		}

		boolean freezeClock = worldRestorePhase == WorldRestorePhase.RESTORING
			|| worldRestorePhase == WorldRestorePhase.FAILED;

		if (mode == PlaybackExecutionMode.REALTIME_PLAYBACK) {
			if (world == null) return;

			long now = System.nanoTime();
			double delta = lastTickNanos > 0 ? (now - lastTickNanos) / 1e9 : 1.0 / 20.0;
			lastTickNanos = now;

			if (!freezeClock) {
				var editor = ctx().timelineEditor();
				if (editor != null) {
					editor.getPlaybackSession().tick(delta);
				}
				var musicPlayer = ctx().musicPlayer();
				if (musicPlayer != null) {
					musicPlayer.tick(delta);
				}
				var stemMixer = ctx().stemMixer();
				if (stemMixer != null && stemMixer.hasStems()) {
					stemMixer.tick();
				}
			}
			ctx().pauseFullMixIfStemPlayback();
			double currentTime = ctx().playbackTimeSeconds();
			tickBlockAnimationEngine(currentTime, PlaybackExecutionMode.REALTIME_PLAYBACK, world);
			return;
		}

		if (world != null && engine != null && ctx().timeline() != null) {
			tickBlockAnimationEngine(previewTimelineTimeSeconds(), PlaybackExecutionMode.EDITOR_PREVIEW, world);
		}
	}

	/** 当前 client tick 应使用的执行模式（导出会话期间强制 EXPORT_RECONSTRUCTION）。 */
	PlaybackExecutionMode currentExecutionMode() {
		if (exportBridge.isIsolated()) {
			return PlaybackExecutionMode.EXPORT_RECONSTRUCTION;
		}
		if (driving) {
			return PlaybackExecutionMode.REALTIME_PLAYBACK;
		}
		return PlaybackExecutionMode.EDITOR_PREVIEW;
	}

	public static PlaybackExecutionMode executionMode() {
		return requireInstance().currentExecutionMode();
	}

	private void tickBlockAnimationEngine(double currentTime, PlaybackExecutionMode mode, World world) {
		var engine = ctx().blockAnimationEngine();
		if (engine == null) return;
		boolean previewOnly = mode.isPreviewOnly();
		// BB-341: sync/reconstruct/latch first — never read sampling intent before Seek settle.
		syncStageEvents(currentTime, previewOnly);
		boolean gateAuthoritative =
			mode.writesAuthoritativeWorld()
				&& (worldRestorePhase == WorldRestorePhase.RESTORING
				|| worldRestorePhase == WorldRestorePhase.FAILED);
		if (gateAuthoritative) {
			// Skip formal authoritative writes while restore is incomplete or failed.
			// Preview may tick with a peek of the latch — do not consume one-shot intent.
			if (previewOnly) {
				var buildSequencer = engine.getBuildSequencer();
				if (buildSequencer != null) {
					buildSequencer.setExecutionPolicy(mode.buildPolicy());
				}
				engine.tick(
					currentTime,
					world,
					WorldMutationSink.visualPreview(engine.getAnimationPlayer()),
					peekSamplingIntent(mode));
			}
			return;
		}
		InfluenceSamplingIntent intent = consumeSamplingIntent(mode);
		var buildSequencer = engine.getBuildSequencer();
		if (buildSequencer != null) {
			// 必须在 sync 之后：rewind 路径不得把导出策略打回 realtime
			buildSequencer.setExecutionPolicy(mode.buildPolicy());
		}
		WorldMutationSink sink = previewOnly
			? WorldMutationSink.visualPreview(engine.getAnimationPlayer())
			: wrappingStrictExportSink(
				worldMutationSink(world, mode == PlaybackExecutionMode.EXPORT_RECONSTRUCTION),
				mode == PlaybackExecutionMode.EXPORT_RECONSTRUCTION);
		try {
			engine.tick(currentTime, world, sink, intent);
		} catch (StrictMutationFailedException ex) {
			exportStrictMutationAbort = true;
			// requireStrict already published the receipt once — do not double-record.
			if (mode != PlaybackExecutionMode.EXPORT_RECONSTRUCTION) {
				throw ex;
			}
		}
		if (mode.writesAuthoritativeWorld()) {
			// BB-151: target BUILD may only submit during this tick — settle after flush.
			reconstructAwaitingEngineTick = false;
			stagePlayback.tryCompletePendingTransportResume();
		}
		if (mode.writesAuthoritativeWorld() && world != null) {
			VfxEmitter.emit(MinecraftClient.getInstance(), engine.getLastInfluenceFrame());
		}
	}

	/**
	 * BB-332/337/341: execution mode ≠ sampling intent.
	 * Resolve after sync; consume one-shot latch only on a real ready-path sample.
	 */
	private InfluenceSamplingIntent consumeSamplingIntent(PlaybackExecutionMode mode) {
		InfluenceSamplingIntent latched = latchedSamplingIntent;
		if (latched != null) {
			latchedSamplingIntent = null;
			return latched;
		}
		return modeDefaultSamplingIntent(mode);
	}

	/** Peek latch without clearing — used while restore still gates authoritative ticks. */
	private InfluenceSamplingIntent peekSamplingIntent(PlaybackExecutionMode mode) {
		InfluenceSamplingIntent latched = latchedSamplingIntent;
		if (latched != null) {
			return latched;
		}
		return modeDefaultSamplingIntent(mode);
	}

	private static InfluenceSamplingIntent modeDefaultSamplingIntent(PlaybackExecutionMode mode) {
		if (mode == PlaybackExecutionMode.EXPORT_RECONSTRUCTION) {
			return InfluenceSamplingIntent.EXPORT_FRAME;
		}
		if (mode == PlaybackExecutionMode.EDITOR_PREVIEW) {
			return InfluenceSamplingIntent.SEEK_POSE;
		}
		return InfluenceSamplingIntent.CONTINUOUS_PLAY;
	}

	private WorldMutationSink wrappingStrictExportSink(WorldMutationSink sink, boolean exportIsolated) {
		if (!exportIsolated || sink == null) return sink;
		return mutations -> {
			try {
				sink.apply(mutations);
			} catch (StrictMutationFailedException ex) {
				exportStrictMutationAbort = true;
				throw ex;
			}
		};
	}

	public static void startDriving() {
		requireInstance().startDrivingInternal();
	}

	/**
	 * Hot-reloads the formal playback snapshot from the live Timeline while driving.
	 * No-op when not driving (preview already reads the live document).
	 * <p>
	 * After compile, reconstructs at the current playhead so {@link PlaybackEngine#load}
	 * does not cause the next {@code advance} to re-dispatch already-passed events.
	 */
	public static void reloadCompiledPlaybackIfDriving() {
		requireInstance().reloadCompiledPlaybackIfDrivingInternal();
	}

	private void reloadCompiledPlaybackIfDrivingInternal() {
		ClientThreadGuard.assertClientThread();
		if (!driving) {
			return;
		}
		double currentTime = ctx().playbackTimeSeconds();
		if (!Double.isFinite(currentTime) || currentTime < 0) {
			currentTime = Math.max(0, stagePlayback.lastStageEventTime());
		}
		stagePlayback.hotReloadFormal(currentTime);
	}

	/** Clear screen overlays + environment lighting before reconstruct. */
	private void clearGlobalVfxPresentation() {
		presentation.clear();
	}

	private void startDrivingInternal() {
		ClientThreadGuard.assertClientThread();
		// BB-149: establish driving before sync reconstruct callbacks can re-enter play→startDriving.
		if (driving) {
			return;
		}
		driving = true;
		lastTickNanos = 0;
		clearFailedRestoreForRetry();
		long session = BeatBlockAuthoritativeWorldMutator.beginMutationSession();
		receiptAccumulator.clear();
		receiptAccumulator.bindMutationSession(session);
		exportStrictMutationAbort = false;
		TimelineCameraController.getInstance().captureFrozenAnchorFromPlayer();
		resetTimelineAnimationScheduling();
		double startTime = ctx().playbackTimeSeconds();
		double reconstructAt = Double.isFinite(startTime) ? Math.max(0, startTime) : 0.0;
		try {
			if (ctx().timeline() == null) {
				throw new IllegalStateException("Formal playback requires a Timeline");
			}
			stagePlayback.compileAndLoadFormal(stagePlayback.consumeStartDrivingPolicy());
			// Always poll pending restore — including play-from-zero (BB-057).
			stagePlayback.reconstructFormalAt(reconstructAt);
		} catch (RuntimeException error) {
			BeatBlock.LOGGER.warn("Formal playback startup failed; rolling back driving state", error);
			rollbackFailedStartup();
			throw error;
		}
	}

	private void rollbackFailedStartup() {
		driving = false;
		reconstructAwaitingEngineTick = false;
		BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
		TimelineCameraController.getInstance().clearFrozenAnchor();
		stagePlayback.resetFormal();
		var editor = ctx().timelineEditor();
		if (editor != null) {
			editor.getPlaybackSession().pause();
		}
	}

	public static void stopDriving() {
		requireInstance().stopDrivingInternal();
	}

	private void stopDrivingInternal() {
		ClientThreadGuard.assertClientThread();
		BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
		driving = false;
		reconstructAwaitingEngineTick = false;
		drivingCompilePolicy = CompilePolicy.STRICT;
		TimelineCameraController.getInstance().clearFrozenAnchor();
		resetTimelineAnimationScheduling();
		stagePlayback.resetFormal();
		clearGlobalVfxPresentation();
	}

	public static boolean isDriving() {
		return requireInstance().driving;
	}

	public static void stopPlayback() {
		requireInstance().stopPlaybackInternal();
	}

	/** 导出启动：仅暂停音频/驱动，不清除 Camera 与 VFX（由 {@link #beginExportPresentation()} 隔离）。 */
	public static void stopPlaybackForExport() {
		requireInstance().stopPlaybackForExportInternal();
	}

	public static boolean isExportPresentationIsolated() {
		return requireInstance().exportBridge.isIsolated();
	}

	/** 单帧捕获完成后恢复编辑态 presentation，供下一帧 seek 继续使用隔离路径。 */
	public static boolean restoreIsolatedPresentationAfterExportFrame() {
		return requireInstance().exportBridge.restoreAfterFrame();
	}

	private void stopPlaybackForExportInternal() {
		ClientThreadGuard.assertClientThread();
		var musicPlayer = ctx().musicPlayer();
		if (musicPlayer != null) {
			musicPlayer.pause();
		}
		var stemMixer = ctx().stemMixer();
		if (stemMixer != null && stemMixer.hasStems()) {
			stemMixer.pause();
		}
		driving = false;
		drivingCompilePolicy = CompilePolicy.STRICT;
		resetTimelineAnimationScheduling();
		stagePlayback.resetFormal();
	}

	/**
	 * Called when restore transaction starts (Seek/Loop): stop old construction submissions.
	 * New mutation session is opened only after restore is CONFIRMED (see {@link #onWorldReconstructStarting}).
	 *
	 * @return barrier result — callers must not begin restore unless {@link BarrierResult#canProceed()}
	 */
		BarrierResult onWorldRestoreStarting() {
			pauseRealAudioOutputDuringRestore();
			BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
			// Seek/tick: non-blocking poll; export/leave use bounded await via restoreTimelineMutationSnapshot.
			BarrierResult barrier = mutationBarrier.poll();
			receiptAccumulator.clear();
			exportStrictMutationAbort = false;
			return barrier;
		}

		private void pauseRealAudioOutputDuringRestore() {
			var editor = ctx().timelineEditor();
			if (editor != null) {
				editor.getPlaybackSession().pauseRealAudioOutput();
			}
			// BB-153: clear playWhenReady even when device is already silent.
			var musicPlayer = ctx().musicPlayer();
			if (musicPlayer != null) {
				musicPlayer.pause();
			}
			var stemMixer = ctx().stemMixer();
			if (stemMixer != null) {
				stemMixer.pause();
			}
		}

		private void markPlaybackRestoreFailed() {
			pauseRealAudioOutputDuringRestore();
			var editor = ctx().timelineEditor();
			if (editor != null) {
				editor.getPlaybackSession().markRestoreFailed();
			}
		}

		private WorldRestorePhase enterFailedRestore() {
			worldRestorePhase = WorldRestorePhase.FAILED;
			markPlaybackRestoreFailed();
			return WorldRestorePhase.FAILED;
		}

		private void pauseTransportForHotReload() {
			pauseRealAudioOutputDuringRestore();
		}

			private ReconstructSettle reconstructionSettle(double targetTimeSeconds) {
				// BB-151: BUILD scheduled during reconstruct is not flushed until engine.tick.
				if (reconstructAwaitingEngineTick) {
					return ReconstructSettle.WAITING;
				}
				BarrierResult barrier = mutationBarrier.poll();
				if (barrier.pending() > 0) {
					return ReconstructSettle.WAITING;
				}
				MutationReceipt receipt = MutationReceipt.merge(barrier.completed(), receiptAccumulator.snapshot());
				if (exportStrictMutationAbort
					|| receipt.failed() > 0
					|| receipt.outcome() == MutationOutcome.CANCELLED
					|| receipt.outcome() == MutationOutcome.UNSUPPORTED
					|| receipt.outcome() == MutationOutcome.FAILED) {
					return ReconstructSettle.FAILED;
				}
				// BB-156: current unfinished work is journal retry / BUILD catch-up, not cumulative deferred stats.
				if (timelineMutationJournal.needsRetry()) {
					return ReconstructSettle.WAITING;
				}
				var engine = ctx().blockAnimationEngine();
				if (engine != null) {
					var buildSequencer = engine.getBuildSequencer();
					if (buildSequencer != null && buildSequencer.hasUnsubmittedWorkAt(targetTimeSeconds)) {
						return ReconstructSettle.WAITING;
					}
				}
				return ReconstructSettle.READY;
			}

			private void onReconstructionSettleFailed() {
				// BB-157: gate authoritative writes; keep journal for restore/retry.
				worldRestorePhase = WorldRestorePhase.FAILED;
				BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
				reconstructAwaitingEngineTick = false;
				markPlaybackRestoreFailed();
			}

		private void completeTransportAfterReconstruct(double timeSeconds) {
			var editor = ctx().timelineEditor();
			if (editor == null) return;
			var session = editor.getPlaybackSession();
			if (session.phase() == PlaybackPhase.FAILED) {
				return;
			}
			// Honor latest userWantsPlaying only — never re-enter startDriving (BB-149).
			session.resumeTransportAfterReconstruct(timeSeconds);
		}

	BarrierResult awaitMutationBarrier(Duration timeout) {
		BeatBlockAuthoritativeWorldMutator.cancelMutationSession();
		return mutationBarrier.awaitAllStrict(timeout);
	}

	/** After restore CONFIRMED: open a fresh mutation session for reconstruct writes. */
	void onWorldReconstructStarting() {
		onWorldReconstructStarting(null, 0.0);
	}

	/**
	 * Formal reconstruct: play-round wipe + one-shot sampling latch (BB-337/338).
	 * {@code reason == null} → Start Play (INITIAL_PLAY via resetPlayRound, no SEEK latch).
	 * SEEK → SEEK_POSE; LOOP → LOOP_RESTART + markLoopRestart.
	 */
	void onWorldReconstructStarting(
		@org.jspecify.annotations.Nullable WorldReconstructReason reason,
		double targetTimeSeconds
	) {
		long session = BeatBlockAuthoritativeWorldMutator.beginMutationSession();
		receiptAccumulator.clear();
		receiptAccumulator.bindMutationSession(session);
		exportStrictMutationAbort = false;
		reconstructAwaitingEngineTick = true;

		var engine = ctx().blockAnimationEngine();
		if (engine == null) {
			return;
		}
		double roundStart = Double.isFinite(targetTimeSeconds) ? Math.max(0.0, targetTimeSeconds) : 0.0;
		if (reason == WorldReconstructReason.LOOP) {
			engine.resetPlayRound(roundStart);
			engine.markLoopRestart();
			latchedSamplingIntent = InfluenceSamplingIntent.LOOP_RESTART;
		} else if (reason == WorldReconstructReason.SEEK) {
			engine.resetPlayRound(roundStart);
			latchedSamplingIntent = InfluenceSamplingIntent.SEEK_POSE;
		} else {
			// Start Play / mid-project start: round open at playhead; CONTINUOUS → INITIAL_PLAY.
			engine.resetPlayRound(roundStart);
			latchedSamplingIntent = null;
		}
		var buildSequencer = engine.getBuildSequencer();
		if (buildSequencer != null) {
			buildSequencer.setMutationBudgetPerTick(
				com.beatblock.engine.BuildExecutionPolicy.REALTIME_MUTATION_BUDGET_PER_TICK);
		}
	}

	private void stopPlaybackInternal() {
		ClientThreadGuard.assertClientThread();
		var musicPlayer = ctx().musicPlayer();
		if (musicPlayer != null) {
			musicPlayer.pause();
		}
		var stemMixer = ctx().stemMixer();
		if (stemMixer != null && stemMixer.hasStems()) {
			stemMixer.pause();
		}
		resetTimelineAnimationScheduling();
		stopDrivingInternal();
		// BB-271: Stop must not leak lighting / weather / tint / flash / audio mix.
		presentation.clearAfterIsolationReleased();
		com.beatblock.client.camera.TimelineCameraController.getInstance().onTimelineUiClosed();
	}

	public static double previewTimelineTimeSeconds() {
		return requireInstance().previewTimelineTimeSecondsInternal();
	}

	/**
	 * 视频导出专用：将时间线 seek 到指定时刻并刷新动画/镜头预览。
	 */
	public static com.beatblock.client.export.FramePreparationStatus prepareExportFrame(double timeSeconds) {
		return requireInstance().exportBridge.prepareFrame(timeSeconds);
	}

	/**
	 * 视频导出专用：基于冻结的编译快照 seek，确保舞台/镜头/VFX 与正式播放一致。
	 */
	public static com.beatblock.client.export.FramePreparationStatus prepareExportFrameFromSnapshot(
		CompiledTimelineSnapshot snapshot,
		double timeSeconds
	) {
		return requireInstance().exportBridge.prepareFrameFromSnapshot(snapshot, timeSeconds);
	}

	/**
	 * 视频导出专用：直接消费权威 {@link com.beatblock.client.export.VideoExportFrameState} 应用舞台状态并核验 digest 对齐。
	 */
	public static com.beatblock.client.export.FramePreparationStatus prepareExportFrameFromState(
		CompiledTimelineSnapshot snapshot,
		com.beatblock.client.export.VideoExportFrameState frameState
	) {
		return requireInstance().exportBridge.prepareFrameFromState(snapshot, frameState);
	}

	static com.beatblock.client.export.ExportStageStateApplier.@org.jspecify.annotations.Nullable ApplyVerification lastExportApplyVerificationForTests() {
		return instance != null ? instance.exportBridge.lastApplyVerification() : null;
	}

	/** 导出开始前捕获客户端呈现态（世界 mutation 由 scheduling reset 恢复）。 */
	public static ExportPresentationSnapshot beginExportPresentation() {
		return requireInstance().exportBridge.begin();
	}

	/** BB-339: seed export first-frame previous from {@code VideoExportSettings.startTimeSeconds}. */
	public static void seedExportRangeStart(double startTimeSeconds) {
		requireInstance().exportBridge.seedExportRangeStart(startTimeSeconds);
	}

	/**
	 * 结束视频导出：恢复世界 mutation、Camera、Weather、Lighting、Overlay、AudioMix 与 seek。
	 */
	public static void endExportPresentation(ExportPresentationSnapshot snapshot) {
		requireInstance().exportBridge.end(snapshot);
	}

	private void seekPreviewClock(double timeSeconds) {
		if (exportBridge.isIsolated()) {
			return;
		}
		TimelineCameraController.getInstance().onPlaybackSeekOrStop();
		var editor = ctx().timelineEditor();
		if (editor != null) {
			editor.getPlaybackSession().seek(timeSeconds);
			return;
		}
		var musicPlayer = ctx().musicPlayer();
		if (musicPlayer != null) {
			musicPlayer.setCurrentTimeSeconds(timeSeconds);
		}
		var stemMixer = ctx().stemMixer();
		if (stemMixer != null && stemMixer.hasStems()) {
			stemMixer.setCurrentTimeSeconds(timeSeconds);
		}
	}

	private double previewTimelineTimeSecondsInternal() {
		var editor = ctx().timelineEditor();
		if (editor != null) {
			return editor.getPlaybackSession().currentTimeSeconds();
		}
		var musicPlayer = ctx().musicPlayer();
		return musicPlayer != null ? musicPlayer.getCurrentTimeSeconds() : 0.0;
	}

	/**
	 * 调度舞台事件：Preview / Formal 均只消费 {@link CompiledTimelineSnapshot}
	 *（dirty 时重编译），经各自的 {@link PlaybackEngine} 实例派发。
	 */
	private void syncStageEvents(double currentTime, boolean previewOnly) {
		stagePlayback.sync(currentTime, previewOnly);
	}

	/** PlaybackSession Loop wrap / 回退 seek 发出的显式重建请求。 */
	private @org.jspecify.annotations.Nullable WorldReconstructReason consumePendingWorldReconstructReason() {
		var editor = ctx().timelineEditor();
		if (editor == null) {
			return null;
		}
		return editor.getPlaybackSession().consumePendingWorldReconstructReason();
	}

	GlobalEventExecutor globalEventExecutorForTests() {
		return presentation.globalEventExecutor();
	}

	private void onCompiledGlobalEvent(CompiledGlobalEvent event) {
		GlobalEventExecutor.ExecutionResult execution = presentation.executeCompiledGlobal(event);
		if (event == null) {
			return;
		}
		lastTimelineActionExecutionReport = new TimelineActionExecutionReport(
			System.currentTimeMillis(), event.id(), "", TimelineAnimationActionMode.ANIMATE, 0,
			execution.executed() ? "GLOBAL_EXECUTED" : "GLOBAL_UNSUPPORTED",
			execution.typeName() + ":" + event.name());
	}

		private com.beatblock.timeline.playback.StageDispatchOutcome applyTimelineActionEvent(
			TimelineAnimationEvent event,
			@org.jspecify.annotations.Nullable CompiledStageEvent compiledHint,
			boolean previewOnly,
			double[] referenceBeats,
			double bpm
		) {
			return stageEventDispatcher.apply(event, compiledHint, previewOnly, referenceBeats, bpm);
		}

	private void recordActionReport(TimelineAnimationEvent event, int mutationCount, String status, String detail) {
		if (event == null) return;
		TimelineActionExecutionReport report = new TimelineActionExecutionReport(
			System.currentTimeMillis(),
			event.getEventId(),
			event.getTargetObjectId(),
			event.getActionMode(),
			Math.max(0, mutationCount),
			status != null ? status : "UNKNOWN",
			detail != null ? detail : ""
		);
		lastTimelineActionExecutionReport = report;
		String eventId = event.getEventId();
		if (!eventId.isBlank()) {
			if (timelineActionReportByEventId.size() > MAX_ACTION_REPORT_CACHE_SIZE) {
				timelineActionReportByEventId.clear();
			}
			timelineActionReportByEventId.put(eventId, report);
		}
	}

	private void advanceStageMutationsTo(double timeSeconds, boolean previewOnly) {
		ClientThreadGuard.assertClientThread();
		if (!previewOnly
			&& (worldRestorePhase == WorldRestorePhase.RESTORING
			|| worldRestorePhase == WorldRestorePhase.FAILED)) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		World world = client != null ? client.world : null;
		var engine = ctx().blockAnimationEngine();
		if (world == null || engine == null) {
			return;
		}
		if (!previewOnly && !WorldMutationCapability.resolve(world).allowsAuthoritativeWrites()) {
			AuthoritativeConstructionGate.notifyUnsupportedOnce();
			return;
		}
		var sequencer = engine.getBuildSequencer();
		if (sequencer == null || sequencer.getActiveInstances().isEmpty()) {
			return;
		}
		sequencer.setExecutionPolicy(previewOnly
			? BuildExecutionPolicy.PREVIEW
			: isExportIsolated()
				? PlaybackExecutionMode.EXPORT_RECONSTRUCTION.buildPolicy()
				: PlaybackExecutionMode.REALTIME_PLAYBACK.buildPolicy());
		InfluenceFrame frame = new InfluenceFrame();
		sequencer.contributeExistenceMutations(frame, timeSeconds, world);
		WorldMutationSink sink = previewOnly
			? WorldMutationSink.visualPreview(engine.getAnimationPlayer())
			: worldMutationSink(world, isExportIsolated());
		engine.applyControlMutations(frame.getWorldMutations(), sink);
	}

	private WorldMutationSink worldMutationSink(World world, boolean exportIsolated) {
		var engine = ctx().blockAnimationEngine();
		if (engine == null || world == null) return WorldMutationSink.NO_OP;
		if (!WorldMutationCapability.resolve(world).allowsAuthoritativeWrites()) {
			return WorldMutationSink.NO_OP;
		}
		var executor = engine.getBlockControlExecutor();
		// Export reconstruction always journals so frames can be restored (BB-045).
		if (exportIsolated) {
			timelineMutationJournal.setRecoveryPolicy(JournalRecoveryPolicy.MUST_RESTORE);
			return BeatBlockAuthoritativeWorldMutator.awaitingJournaledSinkFor(
				timelineMutationJournal, executor, world);
		}
		// Preview / Persistent formal → non-journal sink only (BB-065).
		if (!shouldRestoreTimelineMutations() && !timelineMutationJournal.mustRestore()) {
			return BeatBlockAuthoritativeWorldMutator.sinkFor(executor, world);
		}
		// Restore-mode formal journaled writes stick MUST_RESTORE (BB-065).
		timelineMutationJournal.setRecoveryPolicy(JournalRecoveryPolicy.MUST_RESTORE);
		return BeatBlockAuthoritativeWorldMutator.journaledSinkFor(timelineMutationJournal, executor, world);
	}

	private WorldRestorePhase restoreTimelineMutationSnapshot() {
		boolean exportIsolated = exportBridge.isIsolated();
		boolean startingRestore = worldRestorePhase != WorldRestorePhase.RESTORING;

		// Barrier before empty-journal shortcut (BB-055). Seek uses poll; export uses bounded await.
		BarrierResult barrier;
		if (startingRestore) {
			barrier = exportIsolated
				? awaitMutationBarrier(BeatBlockAuthoritativeWorldMutator.DEFAULT_AWAIT_TIMEOUT)
				: onWorldRestoreStarting();
		} else {
			barrier = mutationBarrier.poll();
		}
		if (!barrier.canProceed()) {
			worldRestorePhase = WorldRestorePhase.RESTORING;
			return WorldRestorePhase.RESTORING;
		}

		if (timelineMutationJournal.isEmpty()
			&& !timelineMutationJournal.hasPendingRestores()) {
			if (timelineMutationJournal.mustRestore()) {
				timelineMutationJournal.discard(); // empty: clear sticky MUST_RESTORE
			}
			worldRestorePhase = WorldRestorePhase.CONFIRMED;
			pendingWorldRestore = null;
			return WorldRestorePhase.CONFIRMED;
		}

		// Non-empty journal: restore or quarantine only — never mode-based discard (BB-065).

		if (worldRestorePhase == WorldRestorePhase.FAILED && pendingWorldRestore == null) {
			return WorldRestorePhase.FAILED;
		}

		if (exportIsolated) {
			boolean restored = BeatBlockAuthoritativeWorldMutator.restoreJournalAndAwait(
				timelineMutationJournal,
				BeatBlockAuthoritativeWorldMutator.DEFAULT_AWAIT_TIMEOUT
			);
			if (restored && timelineMutationJournal.isEmpty() && !timelineMutationJournal.hasPendingRestores()) {
				timelineMutationJournal.discard();
				worldRestorePhase = WorldRestorePhase.CONFIRMED;
			} else if (!restored) {
				return enterFailedRestore();
			} else {
				worldRestorePhase = WorldRestorePhase.RESTORING;
			}
			pendingWorldRestore = null;
			return worldRestorePhase;
		}

		if (worldRestorePhase == WorldRestorePhase.RESTORING) {
			CompletableFuture<?> pending = pendingWorldRestore;
			if (pending == null) {
				pendingWorldRestore = BeatBlockAuthoritativeWorldMutator.restoreJournalAsync(timelineMutationJournal);
				pending = pendingWorldRestore;
			}
			if (pending == null) {
				return enterFailedRestore();
			}
			if (!pending.isDone()) {
				return WorldRestorePhase.RESTORING;
			}
			if (pending.isCompletedExceptionally()) {
				return enterFailedRestore();
			}
			if (!timelineMutationJournal.isEmpty() || timelineMutationJournal.hasPendingRestores()) {
				pendingWorldRestore = BeatBlockAuthoritativeWorldMutator.restoreJournalAsync(timelineMutationJournal);
				return WorldRestorePhase.RESTORING;
			}
			timelineMutationJournal.discard();
			worldRestorePhase = WorldRestorePhase.CONFIRMED;
			pendingWorldRestore = null;
			return WorldRestorePhase.CONFIRMED;
		}

		worldRestorePhase = WorldRestorePhase.RESTORING;
		pendingWorldRestore = BeatBlockAuthoritativeWorldMutator.restoreJournalAsync(timelineMutationJournal);
		if (pendingWorldRestore.isDone()) {
			if (pendingWorldRestore.isCompletedExceptionally()) {
				return enterFailedRestore();
			}
			if (!timelineMutationJournal.isEmpty() || timelineMutationJournal.hasPendingRestores()) {
				return WorldRestorePhase.RESTORING;
			}
			timelineMutationJournal.discard();
			worldRestorePhase = WorldRestorePhase.CONFIRMED;
			pendingWorldRestore = null;
			return WorldRestorePhase.CONFIRMED;
		}
		return WorldRestorePhase.RESTORING;
	}

	/** Allow FAILED restore to be retried on next Seek / stop+play. */
	void clearFailedRestoreForRetry() {
		if (worldRestorePhase == WorldRestorePhase.FAILED) {
			worldRestorePhase = WorldRestorePhase.IDLE;
			pendingWorldRestore = null;
		}
	}

	private boolean shouldRestoreTimelineMutations() {
		CompiledTimelineSnapshot playback = stagePlayback.formalProgram();
		if (playback != null) return playback.restoreWorldMutations();
		var timeline = ctx().timeline();
		if (timeline == null) return true;
		Object raw = timeline.getMetadata("timelineActionRollbackMode");
		if (raw == null) return true;
		String mode = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
		return !"persistent".equals(mode) && !"performance".equals(mode);
	}

	private void resetTimelineAnimationScheduling() {
		ClientThreadGuard.assertClientThread();
		restoreTimelineMutationSnapshot();
		stagePlayback.resetSchedulingState();
		latchedSamplingIntent = null;
		var engine = ctx().blockAnimationEngine();
		if (engine != null) {
			// BB-334: play-round wipe (stop / seek / start) — not export frame rebuild.
			double roundStart = Math.max(0.0, ctx().playbackTimeSeconds());
			engine.resetPlayRound(Double.isFinite(roundStart) ? roundStart : 0.0);
			var buildSequencer = engine.getBuildSequencer();
			if (buildSequencer != null) {
				buildSequencer.setMutationBudgetPerTick(Integer.MAX_VALUE);
			}
		}
	}

	/**
	 * Export per-frame schedule rebuild: clear instances without wiping Impact fired set,
	 * then arm previous export sample time (BB-334).
	 */
	void resetTimelineAnimationSchedulingForExportFrame(double previousExportSampleTime) {
		ClientThreadGuard.assertClientThread();
		restoreTimelineMutationSnapshot();
		stagePlayback.resetSchedulingState();
		var engine = ctx().blockAnimationEngine();
		if (engine != null) {
			engine.clear();
			engine.beginExportFrame(previousExportSampleTime);
			var buildSequencer = engine.getBuildSequencer();
			if (buildSequencer != null) {
				buildSequencer.setMutationBudgetPerTick(Integer.MAX_VALUE);
			}
		}
	}

	public static TimelineActionExecutionReport getLastTimelineActionExecutionReport() {
		return requireInstance().lastTimelineActionExecutionReport;
	}

	public static TimelineActionExecutionReport getTimelineActionExecutionReport(String eventId) {
		if (eventId == null || eventId.isBlank()) return null;
		return requireInstance().timelineActionReportByEventId.get(eventId);
	}

	public static void togglePlayback() {
		requireInstance().togglePlaybackInternal();
	}

	private void togglePlaybackInternal() {
		var player = ctx().activeAudioPlayer();
		if (player == null) {
			return;
		}
		if (player.isPlaying()) {
			stopPlaybackInternal();
			return;
		}
		// Hotkey play uses the same Performance check gate as Transport
		com.beatblock.timeline.playback.PerformanceCheckController.gatePlay(
			ctx().timeline(),
			ctx().blockAnimationEngine(),
			ctx().buildLayerManager(),
			() -> {
				ctx().pauseFullMixIfStemPlayback();
				player.play();
				startDrivingInternal();
			}
		);
	}
}
