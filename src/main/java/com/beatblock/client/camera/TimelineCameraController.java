package com.beatblock.client.camera;

import com.beatblock.BeatBlock;
import com.beatblock.client.BeatBlockClientDriver;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/**
 * 时间线摄像机控制器
 * <p>
 * 职责：
 * - 根据播放 / 拖动 / 预览状态采样 CameraSample，写入 CameraRuntime
 * - 在需要时接管/释放相机控制权（CameraRuntime.Owner）
 */
public final class TimelineCameraController {

	private static final Logger LOGGER = LoggerFactory.getLogger(TimelineCameraController.class);
	private static final TimelineCameraController INSTANCE = new TimelineCameraController();
	private final Object stateLock = new Object();

	private Supplier<BeatBlockContext> contextSource = BeatBlock::getContext;
	private boolean previewingKeyframe = false;
	private TimelineCameraEvaluator.CameraSample keyframeSample = null;
	private int keyframePreviewFrames = 0;

	private long lastUpdateNanoTime = 0L;

	private TimelineCameraController() {}

	public static TimelineCameraController getInstance() {
		return INSTANCE;
	}

	public void bindContext(Supplier<BeatBlockContext> contextSource) {
		this.contextSource = contextSource != null ? contextSource : BeatBlock::getContext;
	}

	private BeatBlockContext ctx() {
		return contextSource.get();
	}

	public void previewKeyframeDirect(TimelineCameraEvaluator.CameraSample sample) {
		synchronized (stateLock) {
			if (sample == null) return;
			this.keyframeSample = sample;
			this.keyframePreviewFrames = 5;
		}
	}

	public void stopKeyframePreview() {
		synchronized (stateLock) {
			this.previewingKeyframe = false;
			this.keyframePreviewFrames = 0;
			this.keyframeSample = null;
		}
	}

	public void onTimelineUiClosed() {
		stopKeyframePreview();
		CameraCollisionAdjuster.resetDamping();
		CameraRuntime.getInstance().reset();
		LOGGER.debug("[TimelineCameraController] UI 关闭，释放摄像机控制权");
	}

	boolean isPreviewingKeyframe() {
		synchronized (stateLock) {
			return previewingKeyframe;
		}
	}

	void resetForTests() {
		synchronized (stateLock) {
			contextSource = BeatBlock::getContext;
			previewingKeyframe = false;
			keyframeSample = null;
			keyframePreviewFrames = 0;
			lastUpdateNanoTime = 0L;
		}
		CameraCollisionAdjuster.resetDamping();
		CameraRuntime.getInstance().reset();
	}

	/**
	 * Decoupled camera runtime sink so {@link TimelineCameraController}'s ownership state machine
	 * can be unit-tested without {@link MinecraftClient}.
	 */
	interface CameraTargetSink {
		boolean isTimelineOwner();
		void takeTimelineOwnership();
		void releaseTimelineOwnership();
		void applyTimelineSample(TimelineCameraEvaluator.CameraSample sample);
		void tickPlayerLerp(float deltaSeconds);
	}

	private static final CameraTargetSink RUNTIME_SINK = new CameraTargetSink() {
		@Override
		public boolean isTimelineOwner() {
			return CameraRuntime.getInstance().isTimelineOwner();
		}

		@Override
		public void takeTimelineOwnership() {
			CameraRuntime.getInstance().setOwner(CameraRuntime.Owner.TIMELINE);
		}

		@Override
		public void releaseTimelineOwnership() {
			CameraRuntime runtime = CameraRuntime.getInstance();
			runtime.cancelPlayerLerp();
			runtime.setOwner(CameraRuntime.Owner.PLAYER);
		}

		@Override
		public void applyTimelineSample(TimelineCameraEvaluator.CameraSample sample) {
			CameraRuntime.getInstance().applyTimelineSample(sample);
		}

		@Override
		public void tickPlayerLerp(float deltaSeconds) {
			CameraRuntime.getInstance().tickPlayerLerp(deltaSeconds);
		}
	};

	/**
	 * 视频导出：应用 {@link com.beatblock.client.export.VideoExportFrameSampler} 已采样的镜头。
	 * 生产链不应再独立 evaluate，以免与 FrameSampler 漂移。
	 */
	public void applyExportSample(TimelineCameraEvaluator.CameraSample sample) {
		applyExportSample(sample, RUNTIME_SINK);
	}

	void applyExportSample(TimelineCameraEvaluator.CameraSample sample, CameraTargetSink sink) {
		if (!CameraOwnershipPolicy.shouldTakeOwnership(false, false, true, sample != null)) {
			if (sink.isTimelineOwner()) sink.releaseTimelineOwnership();
			return;
		}
		if (!sink.isTimelineOwner()) {
			sink.takeTimelineOwnership();
		}
		sink.applyTimelineSample(sample);
	}

	/** 在指定时间采样镜头并应用到 CameraRuntime（非导出权威路径；导出请用 {@link #applyExportSample}）。 */
	public void sampleAtExportTime(double timeSeconds) {
		Timeline timeline = ctx().timeline();
		if (timeline == null) {
			applyExportSample(null);
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		Vec3d anchor = client != null && client.player != null ? client.player.getEyePos() : Vec3d.ZERO;
		float fallbackYaw = client != null && client.player != null ? client.player.getYaw() : 0f;
		float fallbackPitch = client != null && client.player != null ? client.player.getPitch() : 0f;

		TimelineCameraEvaluator.CameraSample sample = null;
		var compiled = BeatBlockClientDriver.compiledPlayback();
		if (compiled != null) {
			sample = TimelineCameraEvaluator.evaluate(
				compiled.cameraTrack(),
				compiled.bpm(),
				timeSeconds,
				anchor,
				fallbackYaw,
				fallbackPitch
			);
		}
		if (sample == null) {
			var engine = ctx().blockAnimationEngine();
			var snapshot = engine != null
				? com.beatblock.timeline.playback.TimelineCompiler.compileForPlayback(
					timeline, engine, ctx().buildLayerManager())
				: com.beatblock.timeline.playback.TimelineCompiler.compile(timeline);
			sample = TimelineCameraEvaluator.evaluate(
				snapshot.cameraTrack(),
				snapshot.bpm(),
				timeSeconds,
				anchor,
				fallbackYaw,
				fallbackPitch
			);
		}
		applyExportSample(sample);
	}

	public void tick() {
		synchronized (stateLock) {
			long now = System.nanoTime();
			float delta = lastUpdateNanoTime == 0L ? 1f / 60f : (now - lastUpdateNanoTime) / 1_000_000_000f;
			lastUpdateNanoTime = now;
			delta = Math.min(delta, 0.5f);

			updateOwnerAndSample(delta);
		}
	}

	private void updateOwnerAndSample(float deltaSeconds) {
		var musicPlayer = ctx().musicPlayer();
		TimelineEditor editor = ctx().timelineEditor();
		Timeline timeline = ctx().timeline();

		boolean playing = editor != null
			? editor.getPlaybackSession().isPlaying()
			: (musicPlayer != null && musicPlayer.isPlaying());

		boolean formalDrive = BeatBlockClientDriver.isDriving();
		double timeSeconds = BeatBlockClientDriver.previewTimelineTimeSeconds();
		MinecraftClient client = MinecraftClient.getInstance();
		Vec3d anchor = client != null && client.player != null ? client.player.getEyePos() : Vec3d.ZERO;
		float fallbackYaw = client != null && client.player != null ? client.player.getYaw() : 0f;
		float fallbackPitch = client != null && client.player != null ? client.player.getPitch() : 0f;

		tickWithState(
			playing,
			formalDrive,
			timeSeconds,
			timeline,
			RUNTIME_SINK,
			anchor,
			fallbackYaw,
			fallbackPitch,
			deltaSeconds
		);
	}

	void tickWithState(
		boolean playing,
		boolean formalDrive,
		double timeSeconds,
		Timeline timeline,
		CameraTargetSink sink,
		Vec3d anchor,
		float fallbackYaw,
		float fallbackPitch,
		float deltaSeconds
	) {
		synchronized (stateLock) {
			if (keyframePreviewFrames > 0 && !playing) {
				previewingKeyframe = true;
				keyframePreviewFrames--;
			} else {
				previewingKeyframe = false;
				keyframeSample = null;
				keyframePreviewFrames = 0;
			}

			var compiledPlayback = formalDrive ? BeatBlockClientDriver.compiledPlayback() : null;

			boolean hasCameraTrackClips = false;
			if (formalDrive && compiledPlayback != null) {
				hasCameraTrackClips = !compiledPlayback.cameraTrack().isEmpty();
			} else if (!formalDrive && timeline != null) {
				var track = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
				if (track != null && !track.getClips().isEmpty()) {
					hasCameraTrackClips = true;
				}
			}

			TimelineCameraEvaluator.CameraSample activeSample = null;
			if (playing && hasCameraTrackClips) {
				if (formalDrive) {
					activeSample = compiledPlayback != null
						? TimelineCameraEvaluator.evaluate(
							compiledPlayback.cameraTrack(), compiledPlayback.bpm(), timeSeconds,
							anchor, fallbackYaw, fallbackPitch)
						: null;
				} else if (timeline != null) {
					activeSample = TimelineCameraEvaluator.evaluate(
						timeline, timeSeconds, anchor, fallbackYaw, fallbackPitch);
				}
			} else if (previewingKeyframe) {
				activeSample = keyframeSample;
			}

			// A camera track elsewhere on the timeline must not lock the view during
			// gaps or before/after its clips. Ownership follows an actual sample.
			boolean wantsTimeline = CameraOwnershipPolicy.shouldTakeOwnership(
				playing, previewingKeyframe, false, activeSample != null);

			if (wantsTimeline && !sink.isTimelineOwner()) {
				sink.takeTimelineOwnership();
				LOGGER.debug("[CameraController] 接管相机控制");
			} else if (!wantsTimeline && sink.isTimelineOwner()) {
				sink.releaseTimelineOwnership();
				LOGGER.debug("[CameraController] 恢复玩家控制");
			}

			if (sink.isTimelineOwner() && activeSample != null) {
				sink.applyTimelineSample(activeSample);
			} else {
				sink.tickPlayerLerp(deltaSeconds);
			}
		}
	}
}
