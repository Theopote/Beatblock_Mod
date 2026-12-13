package com.beatblock.client.export;

import com.beatblock.BeatBlock;
import com.beatblock.audio.ffmpeg.FfmpegService;
import com.beatblock.audio.ffmpeg.FfmpegTranscodeOutcome;
import com.beatblock.audio.ffmpeg.FfmpegVideoEncoder;
import com.beatblock.client.BeatBlockClientDriver;
import com.beatblock.client.camera.FrozenCameraAnchor;
import com.beatblock.client.camera.TimelineCameraController;
import com.beatblock.timeline.playback.CompiledTimelineSnapshot;
import com.beatblock.timeline.playback.TimelineCompiler;
import com.beatblock.ui.i18n.BBTexts;
import com.beatblock.ui.notification.ToastNotificationSystem;
import com.beatblock.video.VideoExportProgress;
import com.beatblock.video.VideoExportService;
import com.beatblock.video.VideoExportSettings;
import net.minecraft.client.MinecraftClient;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * 客户端视频导出协调器：逐帧 seek 时间线、捕获纯 Minecraft 场景（不含 UI）、写入 ffmpeg pipe。
 */
public final class VideoExportCoordinator {

	private static final Logger LOGGER = LoggerFactory.getLogger(VideoExportCoordinator.class);
	private static final VideoExportCoordinator INSTANCE = new VideoExportCoordinator();

	private enum Phase {
		IDLE,
		PREPARING,
		WAITING_FRAME,
		FINALIZING
	}

	private volatile Phase phase = Phase.IDLE;
	private final AtomicLong generation = new AtomicLong();
	private volatile ExportRun activeRun;
	private final ExportFinalizer finalizer = new ExportFinalizer();

	private VideoExportCoordinator() {}

	private record ProgressContext(
		long generation,
		Object token,
		VideoExportSettings settings,
		VideoExportService service,
		IntSupplier frameIndex,
		AtomicBoolean terminalResultSent
	) {}

	private static final class ExportRun {
		private final long generation;
		private final Object token = new Object();
		private final VideoExportSettings settings;
		private final VideoExportService service;
		private final Path outputPath;
		private final AtomicBoolean terminalResultSent = new AtomicBoolean();
		private final ProgressContext progressContext;

		private @Nullable FfmpegVideoEncoder encoder;
		private @Nullable AsyncVideoFramePipeline framePipeline;
		private @Nullable Path tempOutputPath;
		private @Nullable ExportRenderTarget exportRenderTarget;
		private @Nullable ExportPresentationSession presentationSession;
		private @Nullable CompiledTimelineSnapshot exportProgram;
		/** Immutable camera evaluation anchor captured once at export start (BB-262). */
		private @Nullable FrozenCameraAnchor cameraAnchor;
		private @Nullable VideoExportFrameState pendingFrameState;
		private final AtomicInteger nextFrameIndex = new AtomicInteger();
		private final ExportThroughputTracker throughputTracker = new ExportThroughputTracker(System.nanoTime());
		private int captureWidth;
		private int captureHeight;
		private volatile boolean cancelRequested;
		private int pendingWarmupFrames = 2;

		private ExportRun(
			long generation,
			VideoExportSettings settings,
			VideoExportService service
		) {
			this.generation = generation;
			this.settings = settings;
			this.service = service;
			this.outputPath = settings.outputPath();
			this.progressContext = new ProgressContext(
				generation,
				token,
				settings,
				service,
				nextFrameIndex::get,
				terminalResultSent
			);
		}
	}

	/**
	 * Immutable callback snapshot plus an identity/generation gate. The worker and its client
	 * callback retain this context, never the coordinator's current export fields.
	 */
	static final class ExportFinalizer {
		record Context(
			long generation,
			Object token,
			AutoCloseable encoder,
			Path tempOutputPath,
			Path outputPath,
			VideoExportService service,
			VideoExportSettings settings,
			Consumer<VideoExportProgress> progressCallback,
			int frameIndex,
			AtomicBoolean terminalResultSent,
			Runnable cleanup
		) {
			private VideoExportProgress progress(VideoExportProgress.State state, String message, int percent) {
				return new VideoExportProgress(
					state,
					settings,
					percent,
					message,
					frameIndex,
					settings.totalFrames()
				);
			}
		}

		private @Nullable Context activeContext;
		private long generation;

		void activate(Context context) {
			activeContext = context;
			generation = context.generation();
		}

		@Nullable Context activeContext() {
			return activeContext;
		}

		boolean isCurrent(Context context) {
			return activeContext == context && generation == context.generation();
		}

		void invalidate(Context context) {
			if (isCurrent(context)) {
				activeContext = null;
				generation++;
			}
		}

		void progress(Context context, VideoExportProgress.State state, String message, int percent) {
			if (!isCurrent(context) || context.terminalResultSent().get()) {
				return;
			}
			context.progressCallback().accept(context.progress(state, message, percent));
		}

		void start(
			Context context,
			Supplier<FfmpegTranscodeOutcome> finalizer,
			Consumer<Runnable> clientExecutor
		) {
			Thread worker = new Thread(() -> {
				FfmpegTranscodeOutcome outcome;
				try {
					outcome = finalizer.get();
				} catch (RuntimeException e) {
					outcome = new FfmpegTranscodeOutcome.Failure(e.getMessage());
				}
				final FfmpegTranscodeOutcome result = outcome;
				clientExecutor.accept(() -> onFinalized(context, result));
			}, "beatblock-video-export-finalize");
			worker.setDaemon(true);
			worker.start();
		}

		void onFinalized(Context context, FfmpegTranscodeOutcome outcome) {
			if (!isCurrent(context)) {
				// The cancelled export already owns this path. Never inspect or delete current paths.
				VideoExportAtomicOutput.deleteQuietly(context.tempOutputPath());
				return;
			}
			if (!context.terminalResultSent().compareAndSet(false, true)) {
				return;
			}
			if (outcome instanceof FfmpegTranscodeOutcome.Success) {
				try {
					VideoExportAtomicOutput.promote(context.tempOutputPath(), context.outputPath());
					terminate(context, true, context.outputPath(), "");
				} catch (IOException e) {
					terminate(context, false, null,
						BBTexts.get("beatblock.export.error.promote_output", e.getMessage()));
				}
			} else if (outcome instanceof FfmpegTranscodeOutcome.Failure(String message)) {
				terminate(context, false, null, message);
			} else {
				terminate(context, false, null, BBTexts.get("beatblock.export.error.failed"));
			}
		}

		void abort(Context context, String message) {
			if (!isCurrent(context)) {
				VideoExportAtomicOutput.deleteQuietly(context.tempOutputPath());
				return;
			}
			if (context.terminalResultSent().compareAndSet(false, true)) {
				terminate(context, false, null, message);
			}
		}

		private void terminate(Context context, boolean success, @Nullable Path output, String message) {
			if (success) {
				message = BBTexts.get("beatblock.export.success", context.outputPath().toAbsolutePath());
			} else {
				LOGGER.warn("Video export aborted: {}", message);
			}
			VideoExportProgress.State state = success
				? VideoExportProgress.State.SUCCEEDED
				: VideoExportProgress.State.CANCELLED;
			int percent = success ? 100 : 0;
			VideoExportProgress progress = context.progress(state, message, percent);
			try {
				context.progressCallback().accept(progress);
				context.service().onCompleted(new VideoExportService.VideoExportResult(
					success,
					output,
					message,
					progress
				));
				if (success) {
					ToastNotificationSystem.showSuccess(message);
				} else {
					ToastNotificationSystem.showError(message);
				}
			} finally {
				try {
					context.cleanup().run();
				} finally {
					invalidate(context);
				}
			}
		}
	}

	public static VideoExportCoordinator getInstance() {
		return INSTANCE;
	}

	public boolean isActive() {
		return phase != Phase.IDLE;
	}

	/** 导出进行时隐藏编辑器面板，仅保留导出对话框等屏幕反馈。 */
	public boolean shouldHideEditorChrome() {
		return isActive();
	}

	public void start(VideoExportSettings exportSettings, VideoExportService exportService) {
		start(exportSettings, exportService, null);
	}

	public void start(
		VideoExportSettings exportSettings,
		VideoExportService exportService,
		@Nullable CompiledTimelineSnapshot preflightProgram
	) {
		if (exportSettings == null || exportService == null || phase != Phase.IDLE || activeRun != null) {
			return;
		}
		String ffmpeg = FfmpegService.resolveExecutable();
		if (ffmpeg == null) {
			failImmediately(exportSettings, exportService, BBTexts.get("beatblock.export.error.ffmpeg_missing"));
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.getWindow() == null) {
			failImmediately(exportSettings, exportService, BBTexts.get("beatblock.export.error.window_unavailable"));
			return;
		}
		// Capability preflight before ExportRun / presentation / temp / encoder (BB-082).
		if (!com.beatblock.client.WorldMutationCapability.resolve(client.world).allowsAuthoritativeWrites()) {
			com.beatblock.client.AuthoritativeConstructionGate.notifyUnsupportedOnce();
			failImmediately(exportSettings, exportService, BBTexts.get("beatblock.world.mutation.unavailable"));
			return;
		}

		ExportRun run = new ExportRun(generation.incrementAndGet(), exportSettings, exportService);
		this.activeRun = run;
		this.phase = Phase.PREPARING;
		run.presentationSession = ExportPresentationSession.begin();
		// BB-339: first export frame previous = startTimeSeconds − ε (not NaN → −∞).
		BeatBlockClientDriver.seedExportRangeStart(exportSettings.startTimeSeconds());
		BeatBlockClientDriver.stopPlaybackForExport();
		// BB-262: freeze camera anchor once for the entire ExportRun — never re-read live player.
		TimelineCameraController.getInstance().captureFrozenAnchorFromPlayer();
		FrozenCameraAnchor captured = TimelineCameraController.getInstance().frozenAnchor();
		run.cameraAnchor = captured != null ? captured : FrozenCameraAnchor.origin();

		int nativeWidth = Math.max(1, client.getWindow().getFramebufferWidth());
		int nativeHeight = Math.max(1, client.getWindow().getFramebufferHeight());
		int[] target = FfmpegVideoEncoder.resolveTargetSize(
			exportSettings.width(),
			exportSettings.height(),
			nativeWidth,
			nativeHeight
		);
		run.captureWidth = target[0];
		run.captureHeight = target[1];
		boolean explicitResolution = exportSettings.width() > 0 && exportSettings.height() > 0;
		run.exportRenderTarget = ExportRenderTarget.activate(run.captureWidth, run.captureHeight);
		if (run.exportRenderTarget == null) {
			if (explicitResolution) {
				failRun(run, BBTexts.get("beatblock.export.error.render_target_unavailable"));
				return;
			}
			LOGGER.warn("ExportRenderTarget unavailable; native export falls back to viewport capture/scale");
		}

			updateProgress(run, VideoExportProgress.State.STARTING, BBTexts.get("beatblock.export.progress.preparing"), 0);
			try {
				var context = BeatBlock.getContext();
				var timeline = context.timeline();
				if (exportSettings.includeAudio()
					&& VideoExportPreflight.hasUnsupportedEditedAudio(timeline)) {
					failRun(run, VideoExportPreflight.localize(
						"beatblock.export.preflight.issue.edited_audio_unsupported",
						"Include Audio cannot mux edited audio clips yet (trimmed source range / multiple clips). Disable audio or wait for CompiledAudioClip export."));
					return;
				}
				Path audioPath = resolveAudioPath(exportSettings);
				if (exportSettings.includeAudio() && audioPath == null) {
					failRun(run, BBTexts.get("beatblock.export.error.audio_unavailable"));
					return;
				}
			run.tempOutputPath = VideoExportAtomicOutput.createTempOutput(exportSettings.outputPath());
			run.encoder = new FfmpegVideoEncoder(
				ffmpeg,
				run.tempOutputPath,
				run.captureWidth,
				run.captureHeight,
				exportSettings.fps(),
				exportSettings.totalFrames(),
				audioPath,
				audioPath != null ? exportSettings.startTimeSeconds() : 0.0,
				(message, percent) -> scheduleProgress(run.progressContext, message, percent)
			);
				run.framePipeline = new AsyncVideoFramePipeline(run.encoder::writeFrame);
				run.exportProgram = resolveExportProgram(preflightProgram, context);
			scheduleNextFrame(run);
		} catch (IOException e) {
			failRun(run, BBTexts.get("beatblock.export.error.start_ffmpeg", e.getMessage()));
		} catch (RuntimeException e) {
			failRun(run, BBTexts.get("beatblock.export.error.timeline_compile", e.getMessage()));
		}
	}

		private static CompiledTimelineSnapshot resolveExportProgram(
			@Nullable CompiledTimelineSnapshot preflightProgram,
			com.beatblock.runtime.BeatBlockContext context
		) {
			var timeline = context.timeline();
			var engine = context.blockAnimationEngine();
			var layers = context.buildLayerManager();
			if (preflightProgram != null
				&& VideoExportPreflight.isSnapshotCurrent(preflightProgram, timeline, engine, layers)) {
				return preflightProgram;
			}
			if (engine == null) {
				throw new IllegalStateException("export compile requires BlockAnimationEngine");
			}
			return TimelineCompiler.compileForPlayback(timeline, engine, layers);
		}

	public void cancel() {
		ExportRun run = activeRun;
		if (run != null) {
			run.cancelRequested = true;
		}
	}

	public void onClientTick() {
		ExportRun run = activeRun;
		if (run == null || phase == Phase.IDLE) {
			return;
		}
		if (run.cancelRequested) {
			abort(run, BBTexts.get("beatblock.export.cancelled"));
		}
	}

	public void onBeforeFlipFrame() {
		ExportRun run = activeRun;
		if (run == null || phase != Phase.WAITING_FRAME || run.cancelRequested) {
			return;
		}
		if (run.pendingWarmupFrames > 0) {
			run.pendingWarmupFrames--;
			return;
		}
		try {
			byte[] rgba = run.exportRenderTarget != null
				? run.exportRenderTarget.readRgbaTopDown()
				: VideoFrameCapturer.captureRgbaTopDown(run.captureWidth, run.captureHeight);
			AsyncVideoFramePipeline pipeline = run.framePipeline;
			if (pipeline == null || run.encoder == null) {
				abort(run, BBTexts.get("beatblock.export.error.failed"));
				return;
			}
			ExportVfxState vfxState = run.pendingFrameState != null ? run.pendingFrameState.vfxState() : null;
			double timelineTime = run.pendingFrameState != null ? run.pendingFrameState.timelineTimeSeconds() : 0.0;
			if (!pipeline.submit(rgba, run.captureWidth, run.captureHeight, vfxState, timelineTime)) {
				abort(run, BBTexts.get("beatblock.export.cancelled"));
				return;
			}
			if (!BeatBlockClientDriver.restoreIsolatedPresentationAfterExportFrame()) {
				abort(run, BBTexts.get("beatblock.export.error.world_restore_pending"));
				return;
			}
			int completedFrames = run.nextFrameIndex.incrementAndGet();
			updateProgress(
				run,
				VideoExportProgress.State.RUNNING,
				BBTexts.get("beatblock.export.progress.rendering_frame", completedFrames, run.settings.totalFrames()),
				Math.min(99, (int) Math.round((completedFrames * 100.0) / run.settings.totalFrames()))
			);
			if (completedFrames >= run.settings.totalFrames()) {
				finishEncoding(run);
			} else {
				scheduleNextFrame(run);
			}
		} catch (IOException e) {
			abort(run, BBTexts.get("beatblock.export.error.write_frame", e.getMessage()));
		}
	}

	private void scheduleNextFrame(ExportRun run) {
		if (!isCurrent(run)) {
			return;
		}
		FrozenCameraAnchor anchor = run.cameraAnchor != null ? run.cameraAnchor : FrozenCameraAnchor.origin();
		VideoExportFrameState frameState = VideoExportFrameSampler.sample(
			run.exportProgram,
			run.settings,
			run.nextFrameIndex.get(),
			anchor,
			VideoExportFrameSampler.DEFAULT_AUDIO_SAMPLE_RATE
		);
		run.pendingFrameState = frameState;
		// Stage world apply directly consumes frameState (reusing resolved build blocks and verifying stageState digest).
		FramePreparationStatus prep = BeatBlockClientDriver.prepareExportFrameFromState(
			run.exportProgram, frameState);
		if (prep != FramePreparationStatus.READY) {
			if (prep == FramePreparationStatus.WAITING_FOR_WORLD) {
				abort(run, BBTexts.get("beatblock.export.error.failed"));
			} else if (prep == FramePreparationStatus.CANCELLED) {
				abort(run, BBTexts.get("beatblock.export.cancelled"));
			} else {
				failRun(run, BBTexts.get("beatblock.export.error.failed"));
			}
			return;
		}
		TimelineCameraController.getInstance().applyExportSample(frameState.camera());
		phase = Phase.WAITING_FRAME;
		run.pendingWarmupFrames = run.nextFrameIndex.get() == 0 ? 2 : 1;
	}

	private void finishEncoding(ExportRun run) {
		if (!isCurrent(run)) {
			return;
		}
		FfmpegVideoEncoder encoder = run.encoder;
		AsyncVideoFramePipeline pipeline = run.framePipeline;
		Path tempOutputPath = run.tempOutputPath;
		if (encoder == null || tempOutputPath == null) {
			abort(run, BBTexts.get("beatblock.export.error.failed"));
			return;
		}
		ExportFinalizer.Context context = new ExportFinalizer.Context(
			run.generation,
			run.token,
			encoder,
			tempOutputPath,
			run.outputPath,
			run.service,
			run.settings,
			progress -> dispatchProgress(run, progress),
			run.nextFrameIndex.get(),
			run.terminalResultSent,
			() -> cleanup(run)
		);
		phase = Phase.FINALIZING;
		finalizer.activate(context);
		finalizer.progress(context, VideoExportProgress.State.FINALIZING,
			BBTexts.get("beatblock.export.progress.finalizing"), 99);
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			finalizer.abort(context, BBTexts.get("beatblock.export.error.window_unavailable"));
			return;
		}
		finalizer.start(context, () -> {
			if (pipeline != null) {
				try {
					pipeline.drainAndClose();
				} catch (IOException e) {
					return new FfmpegTranscodeOutcome.Failure(
						BBTexts.get("beatblock.export.error.write_frame", e.getMessage())
					);
				}
			}
			return encoder.finishAndAwait();
		}, client::execute);
	}

	private void abort(ExportRun run, String message) {
		if (!isCurrent(run)) {
			return;
		}
		ExportFinalizer.Context context = finalizer.activeContext();
		if (context != null && context.token() == run.token) {
			finalizer.abort(context, message);
			return;
		}
		if (!run.terminalResultSent.compareAndSet(false, true)) {
			return;
		}
		LOGGER.warn("Video export aborted: {}", message);
		closeEncoder(run);
		VideoExportProgress progress = currentProgress(
			run,
			VideoExportProgress.State.CANCELLED,
			message,
			0
		);
		try {
			run.service.onProgressUpdated(progress);
			run.service.onCompleted(new VideoExportService.VideoExportResult(false, null, message, progress));
			ToastNotificationSystem.showError(message);
		} finally {
			cleanup(run);
		}
	}

	private void failRun(ExportRun run, String message) {
		if (!isCurrent(run) || !run.terminalResultSent.compareAndSet(false, true)) {
			return;
		}
		VideoExportProgress progress = currentProgress(run, VideoExportProgress.State.FAILED, message, 0);
		try {
			run.service.onProgressUpdated(progress);
			run.service.onCompleted(new VideoExportService.VideoExportResult(false, null, message, progress));
			ToastNotificationSystem.showError(message);
		} finally {
			cleanup(run);
		}
	}

	private void failImmediately(VideoExportSettings exportSettings, VideoExportService exportService, String message) {
		VideoExportProgress progress = currentProgress(
			exportSettings,
			0,
			VideoExportProgress.State.FAILED,
			message,
			0
		);
		exportService.onCompleted(new VideoExportService.VideoExportResult(false, null, message, progress));
		ToastNotificationSystem.showError(message);
	}

	private void closeEncoder(ExportRun run) {
		AsyncVideoFramePipeline pipeline = run.framePipeline;
		if (pipeline != null) {
			run.framePipeline = null;
			pipeline.cancelNow();
		}
		FfmpegVideoEncoder encoder = run.encoder;
		if (encoder == null) {
			return;
		}
		run.encoder = null;
		try {
			encoder.close();
		} catch (RuntimeException e) {
			LOGGER.warn("Failed to close video export encoder", e);
		}
	}

	private void cleanup(ExportRun run) {
		if (!isCurrent(run)) {
			// A stale callback may release only the resources captured by its own export.
			closeEncoder(run);
			VideoExportAtomicOutput.deleteQuietly(run.tempOutputPath);
			run.tempOutputPath = null;
			return;
		}
		closePresentationSession(run);
		if (run.exportRenderTarget != null) {
			try {
				run.exportRenderTarget.close();
			} catch (RuntimeException e) {
				LOGGER.warn("Failed to restore framebuffer after video export", e);
			} finally {
				run.exportRenderTarget = null;
			}
		}
		closeEncoder(run);
		VideoExportAtomicOutput.deleteQuietly(run.tempOutputPath);
		run.tempOutputPath = null;
		ExportFinalizer.Context context = finalizer.activeContext();
		if (context != null && context.token() == run.token) {
			finalizer.invalidate(context);
		}
		run.exportProgram = null;
		run.pendingFrameState = null;
		run.cancelRequested = false;
		activeRun = null;
		phase = Phase.IDLE;
		generation.incrementAndGet();
	}

	private void closePresentationSession(ExportRun run) {
		if (run.presentationSession == null) {
			return;
		}
		try {
			run.presentationSession.close();
		} catch (RuntimeException e) {
			LOGGER.warn("Failed to restore editor presentation after video export", e);
		} finally {
			run.presentationSession = null;
		}
	}

	private boolean isCurrent(ExportRun run) {
		return activeRun == run && generation.get() == run.generation;
	}

	private void updateProgress(ExportRun run, VideoExportProgress.State state, String message, int percent) {
		if (!isCurrent(run) || run.terminalResultSent.get()) {
			return;
		}
		run.service.onProgressUpdated(currentProgress(run, state, message, percent));
	}

	private void dispatchProgress(ExportRun run, VideoExportProgress progress) {
		if (isCurrent(run)) {
			run.service.onProgressUpdated(progress);
		}
	}

	private void scheduleProgress(ProgressContext context, String message, int percent) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			return;
		}
		// Encoder progress is produced by its reader thread; validate the captured context on client.
		client.execute(() -> updateProgress(context, VideoExportProgress.State.RUNNING, message, percent));
	}

	private void updateProgress(ProgressContext context, VideoExportProgress.State state, String message, int percent) {
		ExportRun run = activeRun;
		if (run == null
			|| run.token != context.token()
			|| run.generation != context.generation()
			|| generation.get() != context.generation()
			|| context.terminalResultSent().get()) {
			return;
		}
		context.service().onProgressUpdated(currentProgress(
			context.settings(),
			context.frameIndex().getAsInt(),
			state,
			message,
			percent
		));
	}

	private static VideoExportProgress currentProgress(
		ExportRun run,
		VideoExportProgress.State state,
		String message,
		int percent
	) {
		int completed = run.nextFrameIndex.get();
		int total = run.settings != null ? run.settings.totalFrames() : 0;
		ExportThroughputTracker.Snapshot throughput = state == VideoExportProgress.State.RUNNING
			? run.throughputTracker.sample(completed, total, System.nanoTime())
			: ExportThroughputTracker.Snapshot.UNKNOWN;
		return new VideoExportProgress(
			state,
			run.settings,
			percent,
			message,
			completed,
			total,
			throughput.renderFps(),
			throughput.etaSeconds()
		);
	}

	private static VideoExportProgress currentProgress(
		VideoExportSettings settings,
		int frameIndex,
		VideoExportProgress.State state,
		String message,
		int percent
	) {
		return new VideoExportProgress(
			state,
			settings,
			percent,
			message,
			frameIndex,
			settings != null ? settings.totalFrames() : 0
		);
	}

	private static Path resolveAudioPath(VideoExportSettings exportSettings) {
		if (!exportSettings.includeAudio()) {
			return null;
		}
		return com.beatblock.video.VideoExportAudioSource.resolve(BeatBlock.getContext());
	}

}
