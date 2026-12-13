package com.beatblock.client;

import com.beatblock.BeatBlock;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.playback.CompileDependencyStamp;
import com.beatblock.timeline.playback.CompiledStageEvent;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.CompilePolicy;
import com.beatblock.timeline.playback.CompileResult;
import com.beatblock.timeline.playback.PerformanceCheckController;
import com.beatblock.timeline.playback.PlaybackEngine;
import com.beatblock.timeline.playback.PlaybackSemantics;
import com.beatblock.timeline.playback.PlaybackStateDigest;
import com.beatblock.timeline.playback.SeekMode;
import com.beatblock.timeline.playback.TimelineCompilationException;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.timeline.playback.WorldReconstructReason;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Formal / preview compiled playback: owns dual {@link PlaybackEngine} instances and
 * their {@link CompiledTimelineSnapshot} programs. Does not own transport or presentation overlays.
 */
public final class StagePlaybackCoordinator {

	private static final double TIMELINE_EVENT_EPSILON = 1e-4;

	public interface Host {
		BeatBlockContext ctx();

		boolean isExportIsolated();

		/**
		 * Previous ordered export sample time for {@link SeekMode#EXPORT_RECONSTRUCT} (BB-343).
		 * {@link Double#NaN} when not in an export sample chain.
		 */
		default double exportPreviousSampleTimeSeconds() {
			return Double.NaN;
		}

		CompilePolicy drivingCompilePolicy();

		void setDrivingCompilePolicy(CompilePolicy policy);

		/**
		 * Request or continue world restore before reconstruct.
		 * {@link WorldRestorePhase#CONFIRMED} / {@link WorldRestorePhase#IDLE} → safe to reconstruct.
		 * {@link WorldRestorePhase#RESTORING} → wait; {@link WorldRestorePhase#FAILED} → block reconstruct.
		 */
		WorldRestorePhase restoreTimelineMutationSnapshot();

		void clearGlobalVfxPresentation();

		void syncStatefulGlobalVfx(@Nullable CompiledTimelineSnapshot program, double timeSeconds);

			/**
			 * Dispatch a stage event; return whether it was scheduled / submitted (BB-246).
			 */
			com.beatblock.timeline.playback.StageDispatchOutcome applyStageEvent(
				TimelineAnimationEvent event,
				@Nullable CompiledStageEvent compiledHint,
				boolean previewOnly,
				double[] referenceBeats,
				double bpm
			);

		void advanceStageMutationsTo(double timeSeconds, boolean previewOnly);

		void onCompiledGlobalEvent(com.beatblock.timeline.playback.CompiledGlobalEvent event);

			/**
			 * Consume pending formal reconstruct reason (BB-337/338).
			 * {@code null} when none pending.
			 */
			@Nullable WorldReconstructReason consumePendingWorldReconstructReason();

			/** @deprecated Prefer {@link #consumePendingWorldReconstructReason()}. */
			@Deprecated
			default boolean consumePendingWorldReconstruct() {
				return consumePendingWorldReconstructReason() != null;
			}

			void resetTimelineAnimationScheduling();

				/** Called when restore transaction starts — cancel old construction before restore. */
				default void onWorldRestoreStarting() {}

				/** Called after restore CONFIRMED when Seek/Loop reconstruct begins. */
				default void onWorldReconstructStarting() {}

				/**
				 * Formal reconstruct begin with reason (BB-337/338).
				 * {@code reason == null} → Start Play / mid-project start (INITIAL_PLAY path).
				 * SEEK → latch SEEK_POSE; LOOP → latch LOOP_RESTART.
				 */
				default void onWorldReconstructStarting(
					@Nullable WorldReconstructReason reason,
					double targetTimeSeconds
				) {
					onWorldReconstructStarting();
				}

				/** Pause transport + real audio before hot-reload restore/switch. */
				default void pauseTransportForHotReload() {}

				/**
					 * Settle state for transport resume after formal reconstruct (BB-150 / BB-151 / BB-155).
					 * Default READY for hosts without a barrier (unit tests).
					 */
					default ReconstructSettle reconstructionSettle() {
						return ReconstructSettle.READY;
					}

					/**
					 * Settle at a reconstruct target time — Driver checks BUILD catch-up at {@code targetTimeSeconds}.
					 */
					default ReconstructSettle reconstructionSettle(double targetTimeSeconds) {
						return reconstructionSettle();
					}

						/** @deprecated Prefer {@link #reconstructionSettle()}. */
						@Deprecated
						default boolean reconstructionWritesSettled() {
							return reconstructionSettle() == ReconstructSettle.READY;
						}

					/** Shared Play/Seek/Loop/HotReload transport resume after reconstruct settle. */
					default void completeTransportAfterReconstruct(double timeSeconds) {}

					/** @deprecated Prefer {@link #completeTransportAfterReconstruct(double)}. */
					@Deprecated
					default void resumeTransportAfterHotReload(double timeSeconds) {
						completeTransportAfterReconstruct(timeSeconds);
					}

				/** Invoked when settle is FAILED — keep transport frozen; do not auto-play. */
				default void onReconstructionSettleFailed() {}
			}

		private final Host host;
		private final PlaybackEngine formalEngine = new PlaybackEngine();
		private final PlaybackEngine previewEngine = new PlaybackEngine();
		private final Map<String, String> appliedFormalStageLabels = new LinkedHashMap<>();
		private @Nullable CompiledTimelineSnapshot formalProgram;
		/** Awaiting restore CONFIRMED before replacing {@link #formalProgram}. */
		private @Nullable CompiledTimelineSnapshot pendingFormalProgram;
		private @Nullable CompiledTimelineSnapshot previewProgram;
		private volatile double lastStageEventTime;
		private volatile int lastStageEventsGeneration = -1;
		private volatile CompileDependencyStamp lastPreviewDependencyStamp =
			CompileDependencyStamp.unknown();
		/** Latest Seek/Loop reconstruct target retained while restore is in progress. */
		private @Nullable Double pendingReconstructTimeSeconds;
		/** Reason for {@link #pendingReconstructTimeSeconds} (null ⇒ Start Play / no latch). */
		private @Nullable WorldReconstructReason pendingReconstructReason;
		/** Reconstruct finished; waiting for mutation settle before transport resume. */
		private @Nullable Double pendingTransportResumeTarget;
		/** Generation of the reconstruct that owns {@link #pendingTransportResumeTarget} (BB-152). */
		private volatile long pendingTransportResumeGeneration;
		/** Monotonic reconstruct generation; bumped on each formal reconstruct latch. */
		private volatile long reconstructGeneration;

	public StagePlaybackCoordinator(Host host) {
		this.host = host;
	}

	public PlaybackEngine formalEngine() {
		return formalEngine;
	}

	public @Nullable CompiledTimelineSnapshot formalProgram() {
		return formalProgram;
	}

				public void setFormalProgram(@Nullable CompiledTimelineSnapshot snapshot) {
					formalProgram = snapshot;
					pendingFormalProgram = null;
					clearPendingTransportResume();
					bindFormalProgram(snapshot);
				}

	public double lastStageEventTime() {
		return lastStageEventTime;
	}

	public void setLastStageEventTime(double timeSeconds) {
		lastStageEventTime = timeSeconds;
	}

	public int scheduledStageCount() {
		return formalEngine.scheduledStageCount();
	}

	/** 最近一次正式播放/导出重建实际派发的非瞬态舞台目标状态标签（用于与 {@link PlaybackStateDigest} 核验）。 */
	public Map<String, String> lastAppliedStageLabels() {
		return Map.copyOf(appliedFormalStageLabels);
	}

		/** Compile live Timeline into formal program and load (start driving). */
		public void compileAndLoadFormal(CompilePolicy policy) {
			CompilePolicy resolved = policy != null ? policy : CompilePolicy.STRICT;
			host.setDrivingCompilePolicy(resolved);
			formalProgram = TimelineCompiler.compileForPlayback(
				host.ctx().timeline(),
				host.ctx().blockAnimationEngine(),
				host.ctx().buildLayerManager(),
				resolved
			).snapshot();
			pendingFormalProgram = null;
			clearPendingTransportResume();
			formalEngine.load(formalProgram);
			bindFormalProgram(formalProgram);
		}

	public CompilePolicy consumeStartDrivingPolicy() {
		CompilePolicy policy = PerformanceCheckController.consumeNextCompilePolicy();
		return policy != null ? policy : CompilePolicy.STRICT;
	}

			public void resetFormal() {
				formalEngine.reset();
				formalProgram = null;
				pendingFormalProgram = null;
				clearPendingTransportResume();
				appliedFormalStageLabels.clear();
				bindFormalProgram(null);
			}

		/**
		 * Hot-reload formal program while driving.
		 * Order: compile → pause/freeze → restore → switch → reconstruct → sync audio → resume.
		 * Compile or restore failure keeps the previous program.
		 */
		public boolean hotReloadFormal(double currentTimeSeconds) {
			double currentTime = currentTimeSeconds;
			if (!Double.isFinite(currentTime) || currentTime < 0) {
				currentTime = Math.max(0, lastStageEventTime);
			}
			CompiledTimelineSnapshot previous = formalProgram;
			CompiledTimelineSnapshot next;
			try {
				CompileResult result = TimelineCompiler.compileForPlayback(
					host.ctx().timeline(),
					host.ctx().blockAnimationEngine(),
					host.ctx().buildLayerManager(),
					host.drivingCompilePolicy()
				);
				next = result.snapshot();
			} catch (TimelineCompilationException error) {
				BeatBlock.LOGGER.warn(
					"Timeline hot-reload compile failed; keeping previous compiled playback", error);
				return false;
			} catch (RuntimeException error) {
				BeatBlock.LOGGER.warn(
					"Timeline hot-reload compile failed; keeping previous compiled playback", error);
				return false;
			}

					host.pauseTransportForHotReload();
					WorldRestorePhase restorePhase = host.restoreTimelineMutationSnapshot();
					if (restorePhase == WorldRestorePhase.FAILED) {
						BeatBlock.LOGGER.warn(
							"Timeline hot-reload restore failed; keeping previous compiled playback");
						pendingFormalProgram = null;
						clearPendingTransportResume();
						formalProgram = previous;
						if (previous != null) {
							formalEngine.load(previous);
							bindFormalProgram(previous);
						}
						return false;
					}
					// BB-158: accepting a new hot-reload request invalidates any stale resume.
					clearPendingTransportResume();
					if (restorePhase == WorldRestorePhase.RESTORING) {
						// Do not replace formalProgram until CONFIRMED — latest pending wins.
						pendingFormalProgram = next;
						pendingReconstructTimeSeconds = currentTime;
						pendingReconstructReason = WorldReconstructReason.SEEK;
						return true;
					}

				pendingFormalProgram = null;
				formalProgram = next;
				formalEngine.load(formalProgram);
				bindFormalProgram(formalProgram);
				// Hot reload: pose settle, no historical Impact spam (BB-338).
				pendingReconstructReason = WorldReconstructReason.SEEK;
				finishFormalReconstruct(Math.max(0, currentTime));
				return true;
			}

		private void commitPendingFormalIfReady() {
			if (pendingFormalProgram == null) return;
			formalProgram = pendingFormalProgram;
			pendingFormalProgram = null;
			formalEngine.load(formalProgram);
			bindFormalProgram(formalProgram);
		}

		private void bindFormalProgram(@Nullable CompiledTimelineSnapshot snapshot) {
			var editor = host.ctx() != null ? host.ctx().timelineEditor() : null;
			if (editor == null) return;
			editor.getPlaybackSession().bindFormalProgram(snapshot);
		}

		public void reconstructFormalAt(double currentTime) {
			double target = Math.max(0, currentTime);
			pendingReconstructTimeSeconds = target;
			WorldRestorePhase restorePhase = host.restoreTimelineMutationSnapshot();
			if (restorePhase == WorldRestorePhase.RESTORING || restorePhase == WorldRestorePhase.FAILED) {
				if (restorePhase == WorldRestorePhase.FAILED) {
					pendingFormalProgram = null;
					clearPendingTransportResume();
				}
				return;
			}
			// Consume latch (may equal target, or a newer Seek written during RESTORING).
			target = pendingReconstructTimeSeconds;
			pendingReconstructTimeSeconds = null;
			commitPendingFormalIfReady();
			finishFormalReconstruct(target);
		}

	/**
	 * Shared Play/Seek/Loop/HotReload completion: reconstruct then latch resume.
	 * Transport resume happens only via {@link #tryCompletePendingTransportResume()} after settle (BB-151).
	 */
		private void finishFormalReconstruct(double target) {
			long generation = ++reconstructGeneration;
			performFormalReconstruct(target);
			pendingTransportResumeTarget = target;
			pendingTransportResumeGeneration = generation;
			// May no-op when host still WAITING for post-tick BUILD flush (BB-151).
			tryCompletePendingTransportResume();
		}

	/**
	 * Attempt transport resume after post-reconstruct settle (Driver tick / tests).
	 * Never resumes a stale generation superseded by a newer Seek (BB-152).
	 */
	public void tryCompletePendingTransportResume() {
		if (pendingTransportResumeTarget == null) return;
		if (pendingTransportResumeGeneration != reconstructGeneration) {
			clearPendingTransportResume();
			return;
		}
			double target = pendingTransportResumeTarget;
			ReconstructSettle settle = host.reconstructionSettle(target);
			if (settle == ReconstructSettle.WAITING) return;
			if (settle == ReconstructSettle.FAILED) {
				clearPendingTransportResume();
				host.onReconstructionSettleFailed();
				return;
			}
			clearPendingTransportResume();
			host.completeTransportAfterReconstruct(target);
	}

	private void clearPendingTransportResume() {
		pendingTransportResumeTarget = null;
		pendingTransportResumeGeneration = 0L;
	}

	private void invalidatePendingTransportResumeForNewerIntent() {
		// Newer Seek/Loop owns the next reconstruct; old resume must not fire (BB-152).
		clearPendingTransportResume();
	}

	private void performFormalReconstruct(double currentTime) {
		WorldReconstructReason reason = pendingReconstructReason;
		pendingReconstructReason = null;
		double time = Math.max(0, currentTime);
		// Driver latches SEEK_POSE / LOOP_RESTART and resetPlayRound / markLoopRestart (BB-337/338).
		host.onWorldReconstructStarting(reason, time);
		var engine = host.ctx().blockAnimationEngine();
		if (engine != null) {
			var buildSequencer = engine.getBuildSequencer();
			if (buildSequencer != null) {
				buildSequencer.setMutationBudgetPerTick(
					com.beatblock.engine.BuildExecutionPolicy.REALTIME_MUTATION_BUDGET_PER_TICK);
			}
		}
		if (formalProgram == null) {
			lastStageEventTime = time;
			host.clearGlobalVfxPresentation();
			return;
		}
		appliedFormalStageLabels.clear();
		host.clearGlobalVfxPresentation();
		double[] referenceBeats = formalProgram.referenceBeatTimesSeconds();
		double bpm = formalProgram.bpm();
		PlaybackEngine.StageEventHandler stageHandler =
			(compiled, event) -> dispatchStageEvent(
				event, compiled, false, referenceBeats, bpm, true);
		formalEngine.seek(time, SeekMode.RECONSTRUCT_STATE, stageHandler, host::onCompiledGlobalEvent);
		host.syncStatefulGlobalVfx(formalProgram, time);
		lastStageEventTime = time;
	}

	public void sync(double currentTime, boolean previewOnly) {
		var timeline = host.ctx().timeline();
		var engine = host.ctx().blockAnimationEngine();
		if (timeline == null || engine == null) return;

		if (previewOnly) {
			syncPreview(currentTime, timeline, engine);
			return;
		}
		syncFormal(currentTime, timeline, engine);
	}

	public void syncPreviewForTests(double timeSeconds) {
		var timeline = host.ctx().timeline();
		var engine = host.ctx().blockAnimationEngine();
		if (timeline == null || engine == null) {
			return;
		}
		syncPreview(timeSeconds, timeline, engine);
	}

	public void advanceFormalForTests(double timeSeconds) {
		if (formalProgram == null) {
			return;
		}
		formalEngine.advance(timeSeconds, (compiled, event) -> {}, host::onCompiledGlobalEvent);
		lastStageEventTime = timeSeconds;
	}

	public @Nullable CompiledStageEvent findCompiledStage(TimelineAnimationEvent event) {
		if (event == null) return null;
		String id = event.getEventId();
		if (id != null && !id.isBlank()) {
			var fromEngine = formalEngine.findCompiledStage(id);
			if (fromEngine != null) {
				return fromEngine;
			}
		}
		if (formalProgram == null) return null;
		for (var compiled : formalProgram.compiledStageEvents()) {
			if (compiled.event() == event || compiled.event().getEventId().equals(event.getEventId())) {
				return compiled;
			}
		}
		return null;
	}

	/**
	 * Soft reset of engine cursors / preview program. Caller restores world mutations first if needed.
	 */
	public void resetSchedulingState() {
		lastStageEventsGeneration = -1;
		lastStageEventTime = 0.0;
		appliedFormalStageLabels.clear();
		pendingReconstructTimeSeconds = null;
		pendingReconstructReason = null;
		clearPendingTransportResume();
		if (formalEngine.isLoaded()) {
			formalEngine.load(formalProgram);
		}
		previewProgram = null;
		lastPreviewDependencyStamp = CompileDependencyStamp.unknown();
		previewEngine.reset();
	}

	private void syncFormal(double currentTime, Timeline timeline, com.beatblock.engine.BlockAnimationEngine engine) {
		// BB-152: consume latest Seek/Loop intent before any stale resume callback.
		WorldReconstructReason reconstructReason = host.consumePendingWorldReconstructReason();
		boolean loopOrSeekReconstruct = reconstructReason != null;
		boolean rewinding = loopOrSeekReconstruct
			|| currentTime + TIMELINE_EVENT_EPSILON < lastStageEventTime;
		if (loopOrSeekReconstruct || rewinding) {
			// Latch latest reconstruct target; do not clear while RESTORING.
			pendingReconstructTimeSeconds = currentTime;
			if (reconstructReason != null) {
				pendingReconstructReason = reconstructReason;
			} else if (rewinding && pendingReconstructReason == null) {
				pendingReconstructReason = WorldReconstructReason.SEEK;
			}
			invalidatePendingTransportResumeForNewerIntent();
		} else {
			tryCompletePendingTransportResume();
		}
		if (rewinding || pendingReconstructTimeSeconds != null || pendingFormalProgram != null) {
			WorldRestorePhase restorePhase = host.restoreTimelineMutationSnapshot();
			if (restorePhase == WorldRestorePhase.FAILED) {
				pendingFormalProgram = null;
				clearPendingTransportResume();
				// Keep latch; next Seek / reconstructFormalAt can clear FAILED via retry path.
				return;
			}
			if (restorePhase == WorldRestorePhase.RESTORING) {
				return;
			}
			double target = pendingReconstructTimeSeconds != null
				? pendingReconstructTimeSeconds
				: currentTime;
			pendingReconstructTimeSeconds = null;
			commitPendingFormalIfReady();
			CompiledTimelineSnapshot playback = formalProgram;
			if (playback == null) {
				playback = TimelineCompiler.compileForPlayback(timeline, engine, host.ctx().buildLayerManager());
				formalProgram = playback;
				formalEngine.load(playback);
				bindFormalProgram(playback);
			}
			finishFormalReconstruct(target);
			return;
		}
		CompiledTimelineSnapshot playback = formalProgram;
		if (playback == null) {
			playback = TimelineCompiler.compileForPlayback(timeline, engine, host.ctx().buildLayerManager());
			formalProgram = playback;
			formalEngine.load(playback);
			bindFormalProgram(playback);
		}
		double[] referenceBeats = playback.referenceBeatTimesSeconds();
		double bpm = playback.bpm();
		PlaybackEngine.StageEventHandler stageHandler =
			(compiled, event) -> dispatchStageEvent(
				event, compiled, false, referenceBeats, bpm, false);
		if (host.isExportIsolated()) {
			appliedFormalStageLabels.clear();
			// BB-343: include TRANSIENT intersecting (previousExport, current].
			formalEngine.seek(
				currentTime,
				SeekMode.EXPORT_RECONSTRUCT,
				host.exportPreviousSampleTimeSeconds(),
				(compiled, event) -> dispatchStageEvent(
					event, compiled, false, referenceBeats, bpm, true),
				host::onCompiledGlobalEvent
			);
		} else {
			formalEngine.advance(currentTime, stageHandler, host::onCompiledGlobalEvent);
		}
		host.syncStatefulGlobalVfx(formalProgram, currentTime);
		lastStageEventTime = currentTime;
	}

		private void dispatchStageEvent(
			TimelineAnimationEvent event,
			@Nullable CompiledStageEvent compiled,
			boolean previewOnly,
			double[] referenceBeats,
			double bpm,
			boolean reconstructing
		) {
			if (reconstructing) {
				host.advanceStageMutationsTo(event.getTimeSeconds(), previewOnly);
			}
			var outcome = host.applyStageEvent(event, compiled, previewOnly, referenceBeats, bpm);
			// Record only after successful dispatch — never before energy/target gates (BB-246).
			if (!previewOnly
				&& outcome != null
				&& outcome.countsAsDispatched()
				&& compiled != null
				&& compiled.semantics() != PlaybackSemantics.TRANSIENT) {
				appliedFormalStageLabels.put(
					PlaybackStateDigest.stageTargetKey(compiled, event),
					PlaybackStateDigest.stageStateLabel(event)
				);
			}
		}

	private void syncPreview(
		double currentTime,
		Timeline timeline,
		com.beatblock.engine.BlockAnimationEngine engine
	) {
		long documentGeneration = timeline.getDocumentGeneration();
		int stageGeneration = timeline.getStageEventsGeneration();
		var layers = host.ctx() != null ? host.ctx().buildLayerManager() : null;
		CompileDependencyStamp stamp = CompileDependencyStamp.capture(
			timeline, engine, layers, TimelineCompiler.COMPILER_VERSION);
		boolean dependenciesChanged = !stamp.matches(lastPreviewDependencyStamp)
			|| stageGeneration != lastStageEventsGeneration;
		boolean rewinding = currentTime + TIMELINE_EVENT_EPSILON < lastStageEventTime;
		if (dependenciesChanged || rewinding) {
			CompiledTimelineSnapshot reusablePreview = !dependenciesChanged ? previewProgram : null;
			host.resetTimelineAnimationScheduling();
			if (reusablePreview != null) {
				previewProgram = reusablePreview;
				previewEngine.load(reusablePreview);
			} else {
				previewProgram = null;
			}
			lastPreviewDependencyStamp = stamp;
			lastStageEventsGeneration = stageGeneration;
		}

		CompiledTimelineSnapshot playback = previewProgram;
		if (playback == null) {
			TimelineCompiler.compileStats().recordCacheMiss(documentGeneration);
			playback = TimelineCompiler.compileForPlayback(timeline, engine, layers);
			previewProgram = playback;
			previewEngine.load(playback);
			lastPreviewDependencyStamp = playback.metadata().dependencyStamp();
		} else {
			TimelineCompiler.compileStats().recordCacheHit(documentGeneration);
		}

		engine.clear();
		var buildSequencer = engine.getBuildSequencer();
		if (buildSequencer != null) {
			buildSequencer.setExecutionPolicy(com.beatblock.engine.BuildExecutionPolicy.PREVIEW);
		}

		double[] referenceBeats = playback.referenceBeatTimesSeconds();
		double bpm = playback.bpm();
		PlaybackEngine.StageEventHandler stageHandler =
			(compiled, event) -> dispatchStageEvent(
				event, compiled, true, referenceBeats, bpm, true);
		previewEngine.seek(
			currentTime,
			SeekMode.RECONSTRUCT_STATE,
			stageHandler,
			ignored -> {}
		);

		lastStageEventTime = currentTime;
		lastStageEventsGeneration = stageGeneration;
	}
}
