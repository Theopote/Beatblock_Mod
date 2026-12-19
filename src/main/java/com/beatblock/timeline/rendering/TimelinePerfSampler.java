package com.beatblock.timeline.rendering;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.ToIntFunction;

/**
 * Optional timeline performance sampler. Disabled by default.
 * Frame samples live in a fixed ring. Percentiles are computed only when a report is requested.
 */
public final class TimelinePerfSampler {

	private static final Logger LOGGER = LoggerFactory.getLogger(TimelinePerfSampler.class);
	public static final int CAPACITY = 256;
	public static final int SLOW_KEEP = 12;
	/** Caller did not time this path. Do not treat as a measured zero. */
	public static final long NOT_MEASURED = -1L;

	private static volatile boolean enabled;
	private static volatile boolean bootstrapped;
	private static final Object LOCK = new Object();

	private static final long[] layoutBuildNanos = new long[CAPACITY];
	private static final long[] hashNanos = new long[CAPACITY];
	private static final long[] diskReadNanos = new long[CAPACITY];
	private static final long[] diskWriteNanos = new long[CAPACITY];
	private static final long[] frameTotalNanos = new long[CAPACITY];
	private static final FrameSample[] frames = new FrameSample[CAPACITY];

	private static int layoutCount;
	private static int hashCount;
	private static int diskReadCount;
	private static int diskWriteCount;
	private static int diskWriteSuccessCount;
	private static int diskWriteFailureCount;
	private static int frameCount;
	private static int persistRequested;
	private static int persistDeferred;
	private static int persistSucceeded;
	private static int persistFailed;
	private static String scenario = "unspecified";
	private static String lastExportMessage = "";
	private static long sessionStartedNanos;
	private static final TimelinePerfHistogram sessionTimelineElapsed = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionLayout = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionLayoutBuildsPerFrame = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionHeader = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionContent = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionWaveform = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionHit = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionHash = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionPersist = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionDiskRead = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionDiskWrite = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionLogicalRows = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionVisibleRows = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionViewportRows = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCandidateRows = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCulledRows = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionSubmittedRows = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionRowRangeCompute = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationSkipped = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionTotalEvents = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationVisited = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationSubmitted = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionModelEvents = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionVisibleRowEvents = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionTimeWindowCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCulledEvents = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionSubmittedEvents = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionEventCullCompute = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionEventRenderElapsed = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationSubmittedTyped = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraClipCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraClipSubmitted = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraKeyframeCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraKeyframeSubmitted = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAudioCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAudioSubmitted = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionFeatureVisited = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionFeatureCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionFeatureSubmitted = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionGlobalCandidates = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionGlobalSubmitted = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationTotal = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAnimationVisitedTyped = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraClipTotal = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraClipVisited = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraKeyframeTotal = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionCameraKeyframeVisited = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAudioTotal = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionAudioVisited = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionFeatureTotal = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionGlobalTotal = new TimelinePerfHistogram();
	private static final TimelinePerfHistogram sessionGlobalVisited = new TimelinePerfHistogram();
	private static final FrameSample[] slowest = new FrameSample[SLOW_KEEP];
	private static int slowCount;
	private static long animationDrawnFrames;
	private static long cameraClipDrawnFrames;
	private static long cameraKeyframeDrawnFrames;
	private static long audioDrawnFrames;
	private static long featureDrawnFrames;
	private static long globalDrawnFrames;

	private static boolean frameOpen;
	private static long frameStartNanos;
	private static long frameId;
	private static final FrameSample current = new FrameSample();

	static {
		for (int i = 0; i < CAPACITY; i++) {
			frames[i] = new FrameSample();
		}
		for (int i = 0; i < SLOW_KEEP; i++) {
			slowest[i] = new FrameSample();
		}
	}

	private TimelinePerfSampler() {}

	public static boolean isEnabled() {
		return enabled;
	}

	public static void setEnabled(boolean value) {
		enabled = value;
		if (!value) {
			frameOpen = false;
		}
	}

	public static void start() {
		setEnabled(true);
	}

	public static void stop() {
		setEnabled(false);
	}

	public static void setScenario(@Nullable String name) {
		scenario = name == null || name.isBlank() ? "unspecified" : name.trim();
	}

	public static String scenario() {
		return scenario;
	}

	/** Enable from {@code -Dbeatblock.timelinePerf=true}. Safe to call every frame. */
	public static void bootstrapFromSystemProperties() {
		if (bootstrapped) {
			return;
		}
		bootstrapped = true;
		if (!Boolean.getBoolean("beatblock.timelinePerf")) {
			return;
		}
		String named = System.getProperty("beatblock.timelinePerfScenario", "client");
		setScenario(named);
		start();
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			String export = System.getProperty("beatblock.timelinePerfExport", "timeline-perf-report.txt");
			try {
				exportTo(Path.of(export));
				LOGGER.info("时间轴性能报告已写出: {}", export);
			} catch (IOException e) {
				LOGGER.warn("时间轴性能报告写出失败: {}", export, e);
			}
		}, "beatblock-timeline-perf-export"));
	}

	public static void reset() {
		synchronized (LOCK) {
			layoutCount = 0;
			hashCount = 0;
			diskReadCount = 0;
			diskWriteCount = 0;
			diskWriteSuccessCount = 0;
			diskWriteFailureCount = 0;
			frameCount = 0;
			slowCount = 0;
			sessionStartedNanos = 0L;
			lastExportMessage = "";
			sessionTimelineElapsed.clear();
			sessionLayout.clear();
			sessionLayoutBuildsPerFrame.clear();
			sessionHeader.clear();
			sessionContent.clear();
			sessionWaveform.clear();
			sessionHit.clear();
			sessionHash.clear();
			sessionPersist.clear();
			sessionDiskRead.clear();
			sessionDiskWrite.clear();
			sessionLogicalRows.clear();
			sessionVisibleRows.clear();
			sessionViewportRows.clear();
			sessionCandidateRows.clear();
			sessionCulledRows.clear();
			sessionSubmittedRows.clear();
			sessionRowRangeCompute.clear();
			sessionAnimationSkipped.clear();
			sessionTotalEvents.clear();
			sessionAnimationVisited.clear();
			sessionAnimationSubmitted.clear();
			sessionModelEvents.clear();
			sessionVisibleRowEvents.clear();
			sessionTimeWindowCandidates.clear();
			sessionCulledEvents.clear();
			sessionSubmittedEvents.clear();
			sessionEventCullCompute.clear();
			sessionEventRenderElapsed.clear();
			sessionAnimationCandidates.clear();
			sessionAnimationSubmittedTyped.clear();
			sessionCameraClipCandidates.clear();
			sessionCameraClipSubmitted.clear();
			sessionCameraKeyframeCandidates.clear();
			sessionCameraKeyframeSubmitted.clear();
			sessionAudioCandidates.clear();
			sessionAudioSubmitted.clear();
			sessionFeatureVisited.clear();
			sessionFeatureCandidates.clear();
			sessionFeatureSubmitted.clear();
			sessionGlobalCandidates.clear();
			sessionGlobalSubmitted.clear();
			sessionAnimationTotal.clear();
			sessionAnimationVisitedTyped.clear();
			sessionCameraClipTotal.clear();
			sessionCameraClipVisited.clear();
			sessionCameraKeyframeTotal.clear();
			sessionCameraKeyframeVisited.clear();
			sessionAudioTotal.clear();
			sessionAudioVisited.clear();
			sessionFeatureTotal.clear();
			sessionGlobalTotal.clear();
			sessionGlobalVisited.clear();
			animationDrawnFrames = 0L;
			cameraClipDrawnFrames = 0L;
			cameraKeyframeDrawnFrames = 0L;
			audioDrawnFrames = 0L;
			featureDrawnFrames = 0L;
			globalDrawnFrames = 0L;
			for (FrameSample slow : slowest) {
				slow.clear();
			}
			persistRequested = 0;
			persistDeferred = 0;
			persistSucceeded = 0;
			persistFailed = 0;
			frameOpen = false;
			frameId = 0L;
			current.clear();
			Arrays.fill(layoutBuildNanos, 0L);
			Arrays.fill(hashNanos, 0L);
			Arrays.fill(diskReadNanos, 0L);
			Arrays.fill(diskWriteNanos, 0L);
			Arrays.fill(frameTotalNanos, 0L);
			for (FrameSample frame : frames) {
				frame.clear();
			}
		}
	}

	public static void beginFrame() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			current.clear();
			frameId++;
			current.frameId = frameId;
			frameStartNanos = System.nanoTime();
			frameOpen = true;
			if (sessionStartedNanos == 0L) {
				sessionStartedNanos = frameStartNanos;
			}
		}
	}

	public static void endFrame() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (!frameOpen) {
				return;
			}
			current.totalCpuNanos = System.nanoTime() - frameStartNanos;
			int slot = frameCount % CAPACITY;
			frames[slot].copyFrom(current);
			frameTotalNanos[slot] = current.totalCpuNanos;
			observeFrame(current);
			rememberSlow(current);
			frameCount++;
			frameOpen = false;
		}
	}

	public static void recordLayoutBuild(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			layoutBuildNanos[layoutCount % CAPACITY] = nanos;
			layoutCount++;
			sessionLayout.observe(nanos);
			if (sessionStartedNanos == 0L) {
				sessionStartedNanos = System.nanoTime();
			}
			if (frameOpen) {
				current.layoutBuildCount++;
				current.layoutBuildNanos += nanos;
			}
		}
	}

	public static void recordHash(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			hashNanos[hashCount % CAPACITY] = nanos;
			hashCount++;
			sessionHash.observe(nanos);
			if (frameOpen) {
				current.hashNanos += nanos;
			}
		}
	}

	public static void recordHeaderRender(long nanos) {
		addFrameNanos(nanos, Stage.HEADER);
	}

	public static void recordContentRender(long nanos) {
		addFrameNanos(nanos, Stage.CONTENT);
	}

	public static void recordWaveformRender(long nanos) {
		addFrameNanos(nanos, Stage.WAVEFORM);
	}

	public static void recordHitTest(long nanos) {
		addFrameNanos(nanos, Stage.HIT);
	}

	public static void recordPersistDuration(long nanos) {
		addFrameNanos(nanos, Stage.PERSIST);
	}

	public static void recordRowCounts(int logicalRows, int visibleModelRows, int viewportRows, int drawnRows) {
		recordCullCounts(logicalRows, visibleModelRows, viewportRows, Math.max(0, visibleModelRows - drawnRows), drawnRows, 0L);
	}

	public static void recordCullCounts(
		int logicalRows,
		int modelRows,
		int viewportCandidateRows,
		int culledRows,
		int submittedRows,
		long rowRangeComputeNs
	) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.logicalRows = logicalRows;
				current.visibleModelRows = modelRows;
				current.viewportRows = viewportCandidateRows;
				current.viewportCandidateRows = viewportCandidateRows;
				current.culledRows = culledRows;
				current.drawnRows = submittedRows;
				current.rowRangeComputeNs = rowRangeComputeNs;
			}
		}
	}

	public static void addDrawnRow() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.drawnRows++;
			}
		}
	}

	public static void recordEventCounts(int totalEvents, int visitedEvents, int drawnEvents) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.totalEvents = totalEvents;
				current.visitedEvents = visitedEvents;
				current.drawnEvents = drawnEvents;
			}
		}
	}

	public static void setTotalEvents(int totalEvents) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (frameOpen) {
				current.totalEvents = totalEvents;
			}
		}
	}

	public static void recordPersistRequested() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistRequested++;
		}
	}

	public static void recordPersistDeferred() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistDeferred++;
		}
	}

	public static void recordPersistSucceeded() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistSucceeded++;
		}
	}

	public static void recordPersistFailed() {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			persistFailed++;
		}
	}

	public static void recordDiskRead(long nanos) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			diskReadNanos[diskReadCount % CAPACITY] = nanos;
			diskReadCount++;
			sessionDiskRead.observe(nanos);
			if (frameOpen) {
				current.diskReadCount++;
				current.diskReadNanos += nanos;
			}
		}
	}

	public static void recordDiskWrite(long nanos) {
		recordDiskWriteAttempt(nanos, true);
	}

	public static void recordDiskWriteAttempt(long nanos, boolean succeeded) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			diskWriteNanos[diskWriteCount % CAPACITY] = nanos;
			diskWriteCount++;
			sessionDiskWrite.observe(nanos);
			if (succeeded) {
				diskWriteSuccessCount++;
			} else {
				diskWriteFailureCount++;
			}
			if (frameOpen) {
				current.diskWriteCount++;
				current.diskWriteNanos += nanos;
			}
		}
	}

	public enum EventCullKind {
		ANIMATION, CAMERA, CAMERA_CLIP, CAMERA_KEYFRAME, AUDIO, FEATURE, GLOBAL
	}

	public static void addEventCullCounts(
		int visibleRowEventCount,
		int timeWindowCandidateCount,
		int culledEventCount,
		int submittedEventCount,
		long eventCullComputeNs,
		long eventRenderElapsedNs
	) {
		addTypedEventCullCounts(
			EventCullKind.ANIMATION,
			visibleRowEventCount,
			visibleRowEventCount,
			timeWindowCandidateCount,
			submittedEventCount,
			eventCullComputeNs,
			eventRenderElapsedNs);
	}

	public static void addTypedEventCullCounts(
		EventCullKind kind,
		int visited,
		int candidates,
		int submitted,
		long eventCullComputeNs,
		long eventRenderElapsedNs
	) {
		addTypedEventCullCounts(
			kind, visited, visited, candidates, submitted, eventCullComputeNs, eventRenderElapsedNs);
	}

	public static void addTypedEventCullCounts(
		EventCullKind kind,
		int total,
		int visited,
		int candidates,
		int submitted,
		long eventCullComputeNs,
		long eventRenderElapsedNs
	) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (!frameOpen) {
				return;
			}
			int culled = Math.max(0, visited - candidates);
			current.visibleRowEventCount += visited;
			current.timeWindowCandidateCount += candidates;
			current.culledEventCount += culled;
			current.submittedEventCount += submitted;
			if (eventCullComputeNs >= 0L) {
				current.eventCullComputeNs += eventCullComputeNs;
				current.eventCullMeasured = true;
			}
			if (eventRenderElapsedNs >= 0L) {
				current.eventRenderElapsedNs += eventRenderElapsedNs;
				current.eventRenderMeasured = true;
			}
			if (kind == null) {
				return;
			}
			switch (kind) {
				case ANIMATION -> {
					current.animationDrawn = true;
					current.animationTotalCount += total;
					current.animationVisitedCount += visited;
					current.animationCandidateCount += candidates;
					current.animationSubmittedCount += submitted;
				}
				case CAMERA -> {
					current.cameraCandidateCount += candidates;
					current.cameraSubmittedCount += submitted;
				}
				case CAMERA_CLIP -> {
					current.cameraClipDrawn = true;
					current.cameraClipTotalCount += total;
					current.cameraClipVisitedCount += visited;
					current.cameraClipCandidateCount += candidates;
					current.cameraClipSubmittedCount += submitted;
					current.cameraCandidateCount += candidates;
					current.cameraSubmittedCount += submitted;
				}
				case CAMERA_KEYFRAME -> {
					current.cameraKeyframeDrawn = true;
					current.cameraKeyframeTotalCount += total;
					current.cameraKeyframeVisitedCount += visited;
					current.cameraKeyframeCandidateCount += candidates;
					current.cameraKeyframeSubmittedCount += submitted;
					current.cameraCandidateCount += candidates;
					current.cameraSubmittedCount += submitted;
				}
				case AUDIO -> {
					current.audioDrawn = true;
					current.audioTotalCount += total;
					current.audioVisitedCount += visited;
					current.audioCandidateCount += candidates;
					current.audioSubmittedCount += submitted;
				}
				case FEATURE -> {
					current.featureDrawn = true;
					current.featureTotalCount += total;
					current.featureVisitedCount += visited;
					current.featureCandidateCount += candidates;
					current.featureSubmittedCount += submitted;
				}
				case GLOBAL -> {
					current.globalDrawn = true;
					current.globalTotalCount += total;
					current.globalVisitedCount += visited;
					current.globalCandidateCount += candidates;
					current.globalSubmittedCount += submitted;
				}
			}
		}
	}

	public static void addAnimationEventCounts(int visited, int submitted) {
		if (!enabled || (visited == 0 && submitted == 0)) {
			return;
		}
		synchronized (LOCK) {
			if (!frameOpen) {
				return;
			}
			current.visitedEvents += visited;
			current.drawnEvents += submitted;
			current.skippedEvents += Math.max(0, visited - submitted);
		}
	}

	public static int layoutBuildCount() {
		synchronized (LOCK) {
			return layoutCount;
		}
	}

	public static int hashCount() {
		synchronized (LOCK) {
			return hashCount;
		}
	}

	public static int diskReadCount() {
		synchronized (LOCK) {
			return diskReadCount;
		}
	}

	public static int diskWriteCount() {
		synchronized (LOCK) {
			return diskWriteCount;
		}
	}

	public static int diskWriteSuccessCount() {
		synchronized (LOCK) {
			return diskWriteSuccessCount;
		}
	}

	public static int diskWriteFailureCount() {
		synchronized (LOCK) {
			return diskWriteFailureCount;
		}
	}

	public static long sessionLayoutSampleCount() {
		synchronized (LOCK) {
			return sessionLayout.samples();
		}
	}

	public static long sessionLayoutMaxNanos() {
		synchronized (LOCK) {
			return sessionLayout.max();
		}
	}

	public static String lastExportMessage() {
		synchronized (LOCK) {
			return lastExportMessage;
		}
	}

	public static Path defaultExportPath() {
		try {
			return net.fabricmc.loader.api.FabricLoader.getInstance()
				.getConfigDir()
				.resolve("beatblock")
				.resolve("timeline-perf-report.txt");
		} catch (RuntimeException ex) {
			return Path.of("timeline-perf-report.txt");
		}
	}

	public static int persistRequestedCount() {
		synchronized (LOCK) {
			return persistRequested;
		}
	}

	public static int persistDeferredCount() {
		synchronized (LOCK) {
			return persistDeferred;
		}
	}

	public static int persistSucceededCount() {
		synchronized (LOCK) {
			return persistSucceeded;
		}
	}

	public static int persistFailedCount() {
		synchronized (LOCK) {
			return persistFailed;
		}
	}

	public static int frameCount() {
		synchronized (LOCK) {
			return frameCount;
		}
	}

	public static int retainedFrameCount() {
		synchronized (LOCK) {
			return Math.min(frameCount, CAPACITY);
		}
	}

	public static int currentLayoutBuildCount() {
		synchronized (LOCK) {
			return current.layoutBuildCount;
		}
	}

	public static long percentileLayoutNanos(double percentile) {
		synchronized (LOCK) {
			return percentile(layoutBuildNanos, Math.min(layoutCount, CAPACITY), percentile);
		}
	}

	public static long percentileHashNanos(double percentile) {
		synchronized (LOCK) {
			return percentile(hashNanos, Math.min(hashCount, CAPACITY), percentile);
		}
	}

	public static long percentileFrameNanos(double percentile) {
		synchronized (LOCK) {
			return percentile(frameTotalNanos, Math.min(frameCount, CAPACITY), percentile);
		}
	}

	public static long maxLayoutNanos() {
		return percentileLayoutNanos(1.0);
	}

	public static String exportReport() {
		String sha = commitSha();
		synchronized (LOCK) {
			int retained = Math.min(frameCount, CAPACITY);
			long elapsedMs = sessionStartedNanos == 0L ? 0L : (System.nanoTime() - sessionStartedNanos) / 1_000_000L;
			StringBuilder out = new StringBuilder(2048);
			out.append("BeatBlock timeline performance report\n");
			out.append("note=timelineElapsedNs is wall-clock time from TimelineEditor.beginFrameLayout through renderTrackArea. It is not pure CPU time and not the whole Minecraft frame.\n");
			out.append("sessionPercentile=approximate-log2-histogram; use recent exact percentiles for fine comparisons\n");
			out.append("timelineClipEvents=sampled-estimate refreshEverySampledFrames=30\n");
			out.append("eventCullIndex=not built; EE.2.5.2b.2 waits for measured traversal cost\n");
			out.append("submittedEventMeans=ImGui draw submission, not pixels confirmed on screen\n");
			out.append("eventCullScope=animation+cameraClip+cameraKeyframe+audio+feature+global draw paths; aggregate is not every timeline event\n");
			out.append("eventStatUnit.animation=animation events\n");
			out.append("eventStatUnit.cameraClip=camera clips\n");
			out.append("eventStatUnit.cameraKeyframe=camera keyframes on submitted PATH clips and leftover keyframe clips\n");
			out.append("eventStatUnit.audio=audio clips\n");
			out.append("eventStatUnit.feature=feature events\n");
			out.append("eventStatUnit.global=global events\n");
			out.append("eventStatMeaning.total=objects in the current draw scope\n");
			out.append("eventStatMeaning.visited=objects actually walked\n");
			out.append("eventStatMeaning.candidate=objects that passed the time window\n");
			out.append("eventStatMeaning.submitted=ImGui draw submissions\n");
			out.append("featureVisited=lower-bound walk, not events.size()\n");
			out.append("eventCullComputeScope=animation renderAnimationEventBlocks only\n");
			out.append("eventRenderElapsedScope=animation renderAnimationEventBlocks only\n");
			out.append("unmeasuredEventTiming=cameraClip,cameraKeyframe,audio,feature,global NOT MEASURED\n");
			out.append("zeroTypedCount=either the row was not drawn this frame or the drawn scope submitted no objects; check *Drawn.last\n");
			out.append("typedCountMean=exact arithmetic mean; typedCountPercentile=approximate-log2-histogram\n");
			out.append("typedSessionScope=all sampled frames, including undrawn rows counted as zero\n");
			out.append("typedDrawnFrames=frames where that row submitted stats; divide session sums by drawnFrames for visible-row pressure\n");
			out.append("visibleTimeWindow=UI-thread call-scoped reuse, not shared across threads\n");
			out.append("commit=").append(sha).append('\n');
			out.append("java=").append(System.getProperty("java.version", "unknown")).append('\n');
			out.append("os=").append(System.getProperty("os.name", "unknown")).append('\n');
			out.append("scenario=").append(scenario).append('\n');
			out.append("enabled=").append(enabled).append('\n');
			out.append("durationMs=").append(elapsedMs).append('\n');
			out.append("recentCapacity=").append(CAPACITY).append('\n');
			out.append("frameSamplesTotal=").append(frameCount).append('\n');
			out.append("totalFrames=").append(frameCount).append('\n');
			out.append("animationDrawnFrames=").append(animationDrawnFrames).append('\n');
			out.append("cameraClipDrawnFrames=").append(cameraClipDrawnFrames).append('\n');
			out.append("cameraKeyframeDrawnFrames=").append(cameraKeyframeDrawnFrames).append('\n');
			out.append("audioDrawnFrames=").append(audioDrawnFrames).append('\n');
			out.append("featureDrawnFrames=").append(featureDrawnFrames).append('\n');
			out.append("globalDrawnFrames=").append(globalDrawnFrames).append('\n');
			out.append("frameSamplesRetained=").append(retained).append('\n');
			out.append("layoutBuildCount=").append(layoutCount).append('\n');
			out.append("hashCount=").append(hashCount).append('\n');
			out.append("persistRequested=").append(persistRequested).append('\n');
			out.append("persistDeferred=").append(persistDeferred).append('\n');
			out.append("persistSucceeded=").append(persistSucceeded).append('\n');
			out.append("persistFailed=").append(persistFailed).append('\n');
			out.append("diskReadCount=").append(diskReadCount).append('\n');
			out.append("diskWriteAttempts=").append(diskWriteCount).append('\n');
			out.append("diskWriteSucceeded=").append(diskWriteSuccessCount).append('\n');
			out.append("diskWriteFailed=").append(diskWriteFailureCount).append('\n');
			out.append("viewport=track child content region, not the dock window that contains the toolbar and ruler\n");
			out.append("animationEventCounters=renderAnimationEventBlocks only\n");
			out.append("otherTrackEventCounters=NOT COUNTED\n");
			out.append("submittedMeans=ImGui draw submission, not pixels confirmed on screen\n");
			appendSession(out, "timelineElapsed", sessionTimelineElapsed);
			appendSession(out, "layoutBuild", sessionLayout);
			appendSession(out, "layoutBuildsPerFrame", sessionLayoutBuildsPerFrame);
			appendSession(out, "headerRender", sessionHeader);
			appendSession(out, "contentRender", sessionContent);
			appendSession(out, "rowRangeCompute", sessionRowRangeCompute);
			appendSession(out, "waveform", sessionWaveform);
			appendSession(out, "hitTest", sessionHit);
			appendSession(out, "hash", sessionHash);
			appendSession(out, "persist", sessionPersist);
			appendSession(out, "diskRead", sessionDiskRead);
			appendSession(out, "diskWrite", sessionDiskWrite);
			appendSession(out, "logicalRows", sessionLogicalRows);
			appendSession(out, "modelRows", sessionVisibleRows);
			appendSession(out, "visibleModelRows", sessionVisibleRows);
			appendSession(out, "viewportRows", sessionViewportRows);
			appendSession(out, "viewportCandidateRows", sessionCandidateRows);
			appendSession(out, "culledRows", sessionCulledRows);
			appendSession(out, "submittedRows", sessionSubmittedRows);
			appendSession(out, "timelineClipEvents", sessionTotalEvents);
			appendSession(out, "modelEventCount", sessionModelEvents);
			appendSession(out, "visibleRowEventCount", sessionVisibleRowEvents);
			appendSession(out, "timeWindowCandidateCount", sessionTimeWindowCandidates);
			appendSession(out, "culledEventCount", sessionCulledEvents);
			appendSession(out, "submittedEventCount", sessionSubmittedEvents);
			appendSession(out, "eventCullCompute", sessionEventCullCompute);
			appendSession(out, "eventRenderElapsed", sessionEventRenderElapsed);
			out.append("animationDrawn.last=").append(lastFlag(frame -> frame.animationDrawn)).append('\n');
			out.append("cameraClipDrawn.last=").append(lastFlag(frame -> frame.cameraClipDrawn)).append('\n');
			out.append("cameraKeyframeDrawn.last=").append(lastFlag(frame -> frame.cameraKeyframeDrawn)).append('\n');
			out.append("audioDrawn.last=").append(lastFlag(frame -> frame.audioDrawn)).append('\n');
			out.append("featureDrawn.last=").append(lastFlag(frame -> frame.featureDrawn)).append('\n');
			out.append("globalDrawn.last=").append(lastFlag(frame -> frame.globalDrawn)).append('\n');
			appendTypedLast(out, "animationTotalCount", frame -> frame.animationTotalCount);
			appendTypedLast(out, "animationVisitedCount", frame -> frame.animationVisitedCount);
			appendTypedLast(out, "animationCandidateCount", frame -> frame.animationCandidateCount);
			appendTypedLast(out, "animationSubmittedCount", frame -> frame.animationSubmittedCount);
			out.append("cameraCandidateCount.last=").append(lastTyped(frame -> frame.cameraCandidateCount)).append('\n');
			out.append("cameraSubmittedCount.last=").append(lastTyped(frame -> frame.cameraSubmittedCount)).append('\n');
			appendTypedLast(out, "cameraClipTotalCount", frame -> frame.cameraClipTotalCount);
			appendTypedLast(out, "cameraClipVisitedCount", frame -> frame.cameraClipVisitedCount);
			appendTypedLast(out, "cameraClipCandidateCount", frame -> frame.cameraClipCandidateCount);
			appendTypedLast(out, "cameraClipSubmittedCount", frame -> frame.cameraClipSubmittedCount);
			appendTypedLast(out, "cameraKeyframeTotalCount", frame -> frame.cameraKeyframeTotalCount);
			appendTypedLast(out, "cameraKeyframeVisitedCount", frame -> frame.cameraKeyframeVisitedCount);
			appendTypedLast(out, "cameraKeyframeCandidateCount", frame -> frame.cameraKeyframeCandidateCount);
			appendTypedLast(out, "cameraKeyframeSubmittedCount", frame -> frame.cameraKeyframeSubmittedCount);
			appendTypedLast(out, "audioTotalCount", frame -> frame.audioTotalCount);
			appendTypedLast(out, "audioVisitedCount", frame -> frame.audioVisitedCount);
			appendTypedLast(out, "audioCandidateCount", frame -> frame.audioCandidateCount);
			appendTypedLast(out, "audioSubmittedCount", frame -> frame.audioSubmittedCount);
			appendTypedLast(out, "featureTotalCount", frame -> frame.featureTotalCount);
			appendTypedLast(out, "featureVisitedCount", frame -> frame.featureVisitedCount);
			appendTypedLast(out, "featureCandidateCount", frame -> frame.featureCandidateCount);
			appendTypedLast(out, "featureSubmittedCount", frame -> frame.featureSubmittedCount);
			appendTypedLast(out, "globalTotalCount", frame -> frame.globalTotalCount);
			appendTypedLast(out, "globalVisitedCount", frame -> frame.globalVisitedCount);
			appendTypedLast(out, "globalCandidateCount", frame -> frame.globalCandidateCount);
			appendTypedLast(out, "globalSubmittedCount", frame -> frame.globalSubmittedCount);
			appendCountSession(out, "animationTotalCount", sessionAnimationTotal);
			appendCountSession(out, "animationVisitedCount", sessionAnimationVisitedTyped);
			appendCountSession(out, "animationCandidateCount", sessionAnimationCandidates);
			appendCountSession(out, "animationSubmittedCount", sessionAnimationSubmittedTyped);
			appendCountSession(out, "cameraClipTotalCount", sessionCameraClipTotal);
			appendCountSession(out, "cameraClipVisitedCount", sessionCameraClipVisited);
			appendCountSession(out, "cameraClipCandidateCount", sessionCameraClipCandidates);
			appendCountSession(out, "cameraClipSubmittedCount", sessionCameraClipSubmitted);
			appendCountSession(out, "cameraKeyframeTotalCount", sessionCameraKeyframeTotal);
			appendCountSession(out, "cameraKeyframeVisitedCount", sessionCameraKeyframeVisited);
			appendCountSession(out, "cameraKeyframeCandidateCount", sessionCameraKeyframeCandidates);
			appendCountSession(out, "cameraKeyframeSubmittedCount", sessionCameraKeyframeSubmitted);
			appendCountSession(out, "audioTotalCount", sessionAudioTotal);
			appendCountSession(out, "audioVisitedCount", sessionAudioVisited);
			appendCountSession(out, "audioCandidateCount", sessionAudioCandidates);
			appendCountSession(out, "audioSubmittedCount", sessionAudioSubmitted);
			appendCountSession(out, "featureTotalCount", sessionFeatureTotal);
			appendCountSession(out, "featureVisitedCount", sessionFeatureVisited);
			appendCountSession(out, "featureCandidateCount", sessionFeatureCandidates);
			appendCountSession(out, "featureSubmittedCount", sessionFeatureSubmitted);
			appendCountSession(out, "globalTotalCount", sessionGlobalTotal);
			appendCountSession(out, "globalVisitedCount", sessionGlobalVisited);
			appendCountSession(out, "globalCandidateCount", sessionGlobalCandidates);
			appendCountSession(out, "globalSubmittedCount", sessionGlobalSubmitted);
			appendSession(out, "animationEventsVisited", sessionAnimationVisited);
			appendSession(out, "animationEventsSubmitted", sessionAnimationSubmitted);
			appendSession(out, "animationEventsSkipped", sessionAnimationSkipped);
			appendPercentiles(out, "recent.timelineElapsed", frameTotalNanos, retained);
			appendPercentiles(out, "recent.layoutBuild", layoutBuildNanos, Math.min(layoutCount, CAPACITY));
			appendPercentiles(out, "recent.hash", hashNanos, Math.min(hashCount, CAPACITY));
			appendPercentiles(out, "recent.diskRead", diskReadNanos, Math.min(diskReadCount, CAPACITY));
			appendPercentiles(out, "recent.diskWrite", diskWriteNanos, Math.min(diskWriteCount, CAPACITY));
			appendSlowFrames(out);
			return out.toString();
		}
	}

	public static void exportTo(Path path) throws IOException {
		try {
			Path parent = path.getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			Files.writeString(path, exportReport(), StandardCharsets.UTF_8);
			synchronized (LOCK) {
				lastExportMessage = path.toString();
			}
		} catch (IOException e) {
			synchronized (LOCK) {
				lastExportMessage = "export failed: " + e.getMessage();
			}
			throw e;
		}
	}

	static long percentileForTests(long[] values, double percentile) {
		return percentile(values, values.length, percentile);
	}

	private static void addFrameNanos(long nanos, Stage stage) {
		if (!enabled) {
			return;
		}
		synchronized (LOCK) {
			if (!frameOpen) {
				return;
			}
			switch (stage) {
				case HEADER -> current.headerNanos += nanos;
				case CONTENT -> current.contentNanos += nanos;
				case WAVEFORM -> current.waveformNanos += nanos;
				case HIT -> current.hitTestNanos += nanos;
				case PERSIST -> current.persistNanos += nanos;
			}
		}
	}

	private static int lastTyped(ToIntFunction<FrameSample> getter) {
		if (frameCount <= 0) {
			return 0;
		}
		return getter.applyAsInt(frames[(frameCount - 1) % CAPACITY]);
	}

	private static void appendPercentiles(StringBuilder out, String name, long[] ring, int size) {
		out.append(name)
			.append(".samples=").append(size)
			.append(" p50ns=").append(percentile(ring, size, 0.50))
			.append(" p95ns=").append(percentile(ring, size, 0.95))
			.append(" p99ns=").append(percentile(ring, size, 0.99))
			.append(" maxns=").append(percentile(ring, size, 1.0))
			.append('\n');
	}

	private static void observeFrame(FrameSample frame) {
		if (frame.animationDrawn) {
			animationDrawnFrames++;
		}
		if (frame.cameraClipDrawn) {
			cameraClipDrawnFrames++;
		}
		if (frame.cameraKeyframeDrawn) {
			cameraKeyframeDrawnFrames++;
		}
		if (frame.audioDrawn) {
			audioDrawnFrames++;
		}
		if (frame.featureDrawn) {
			featureDrawnFrames++;
		}
		if (frame.globalDrawn) {
			globalDrawnFrames++;
		}
		sessionTimelineElapsed.observe(frame.totalCpuNanos);
		sessionLayoutBuildsPerFrame.observe(frame.layoutBuildCount);
		sessionHeader.observe(frame.headerNanos);
		sessionContent.observe(frame.contentNanos);
		sessionRowRangeCompute.observe(frame.rowRangeComputeNs);
		sessionWaveform.observe(frame.waveformNanos);
		sessionHit.observe(frame.hitTestNanos);
		sessionPersist.observe(frame.persistNanos);
		sessionLogicalRows.observe(frame.logicalRows);
		sessionVisibleRows.observe(frame.visibleModelRows);
		sessionViewportRows.observe(frame.viewportRows);
		sessionCandidateRows.observe(frame.viewportCandidateRows);
		sessionCulledRows.observe(frame.culledRows);
		sessionSubmittedRows.observe(frame.drawnRows);
		sessionTotalEvents.observe(frame.totalEvents);
		sessionModelEvents.observe(frame.totalEvents);
		sessionVisibleRowEvents.observe(frame.visibleRowEventCount);
		sessionTimeWindowCandidates.observe(frame.timeWindowCandidateCount);
		sessionCulledEvents.observe(frame.culledEventCount);
		sessionSubmittedEvents.observe(frame.submittedEventCount);
		if (frame.eventCullMeasured) {
			sessionEventCullCompute.observe(frame.eventCullComputeNs);
		}
		if (frame.eventRenderMeasured) {
			sessionEventRenderElapsed.observe(frame.eventRenderElapsedNs);
		}
		sessionAnimationVisited.observe(frame.visitedEvents);
		sessionAnimationSubmitted.observe(frame.drawnEvents);
		sessionAnimationSkipped.observe(frame.skippedEvents);
		sessionAnimationTotal.observe(frame.animationTotalCount);
		sessionAnimationVisitedTyped.observe(frame.animationVisitedCount);
		sessionAnimationCandidates.observe(frame.animationCandidateCount);
		sessionAnimationSubmittedTyped.observe(frame.animationSubmittedCount);
		sessionCameraClipTotal.observe(frame.cameraClipTotalCount);
		sessionCameraClipVisited.observe(frame.cameraClipVisitedCount);
		sessionCameraClipCandidates.observe(frame.cameraClipCandidateCount);
		sessionCameraClipSubmitted.observe(frame.cameraClipSubmittedCount);
		sessionCameraKeyframeTotal.observe(frame.cameraKeyframeTotalCount);
		sessionCameraKeyframeVisited.observe(frame.cameraKeyframeVisitedCount);
		sessionCameraKeyframeCandidates.observe(frame.cameraKeyframeCandidateCount);
		sessionCameraKeyframeSubmitted.observe(frame.cameraKeyframeSubmittedCount);
		sessionAudioTotal.observe(frame.audioTotalCount);
		sessionAudioVisited.observe(frame.audioVisitedCount);
		sessionAudioCandidates.observe(frame.audioCandidateCount);
		sessionAudioSubmitted.observe(frame.audioSubmittedCount);
		sessionFeatureTotal.observe(frame.featureTotalCount);
		sessionFeatureVisited.observe(frame.featureVisitedCount);
		sessionFeatureCandidates.observe(frame.featureCandidateCount);
		sessionFeatureSubmitted.observe(frame.featureSubmittedCount);
		sessionGlobalTotal.observe(frame.globalTotalCount);
		sessionGlobalVisited.observe(frame.globalVisitedCount);
		sessionGlobalCandidates.observe(frame.globalCandidateCount);
		sessionGlobalSubmitted.observe(frame.globalSubmittedCount);
	}

	private static void rememberSlow(FrameSample frame) {
		if (slowCount < SLOW_KEEP) {
			slowest[slowCount].copyFrom(frame);
			slowCount++;
			return;
		}
		int slowestSlot = 0;
		for (int i = 1; i < SLOW_KEEP; i++) {
			if (slowest[i].totalCpuNanos < slowest[slowestSlot].totalCpuNanos) {
				slowestSlot = i;
			}
		}
		if (frame.totalCpuNanos > slowest[slowestSlot].totalCpuNanos) {
			slowest[slowestSlot].copyFrom(frame);
		}
	}

	private static void appendTypedLast(StringBuilder out, String name, ToIntFunction<FrameSample> getter) {
		out.append(name).append(".last=").append(lastTyped(getter)).append('\n');
	}

	private static boolean lastFlag(java.util.function.Predicate<FrameSample> getter) {
		if (frameCount <= 0) {
			return false;
		}
		return getter.test(frames[(frameCount - 1) % CAPACITY]);
	}

	private static void appendCountSession(StringBuilder out, String name, TimelinePerfHistogram histogram) {
		out.append(name)
			.append(".session.samples=").append(histogram.samples())
			.append(" min=").append(histogram.min())
			.append(" mean=").append(histogram.meanExact())
			.append(" approxP50=").append(histogram.approximatePercentile(0.50))
			.append(" approxP95=").append(histogram.approximatePercentile(0.95))
			.append(" approxP99=").append(histogram.approximatePercentile(0.99))
			.append(" max=").append(histogram.max())
			.append(" percentile=approximate-log2-histogram\n");
	}

	private static void appendSession(StringBuilder out, String name, TimelinePerfHistogram histogram) {
		out.append(name)
			.append(".session.samples=").append(histogram.samples())
			.append(" min=").append(histogram.min())
			.append(" mean=").append(histogram.mean())
			.append(" approxP50=").append(histogram.approximatePercentile(0.50))
			.append(" approxP95=").append(histogram.approximatePercentile(0.95))
			.append(" approxP99=").append(histogram.approximatePercentile(0.99))
			.append(" max=").append(histogram.max())
			.append(" percentile=approximate-log2-histogram\n");
	}

	private static void appendSlowFrames(StringBuilder out) {
		out.append("sessionSlowFrames=").append(slowCount).append('\n');
		for (int i = 0; i < slowCount; i++) {
			FrameSample frame = slowest[i];
			out.append("slowFrame id=").append(frame.frameId)
				.append(" totalNs=").append(frame.totalCpuNanos)
				.append(" layoutCount=").append(frame.layoutBuildCount)
				.append(" layoutNs=").append(frame.layoutBuildNanos)
				.append(" headerNs=").append(frame.headerNanos)
				.append(" contentNs=").append(frame.contentNanos)
				.append(" waveformNs=").append(frame.waveformNanos)
				.append(" hitNs=").append(frame.hitTestNanos)
				.append(" hashNs=").append(frame.hashNanos)
				.append(" persistNs=").append(frame.persistNanos)
				.append(" logicalRows=").append(frame.logicalRows)
				.append(" modelRows=").append(frame.visibleModelRows)
				.append(" visibleModelRows=").append(frame.visibleModelRows)
				.append(" viewportCandidateRows=").append(frame.viewportCandidateRows)
				.append(" culledRows=").append(frame.culledRows)
				.append(" submittedRows=").append(frame.drawnRows)
				.append(" rowRangeComputeNs=").append(frame.rowRangeComputeNs)
				.append(" headerRenderNs=").append(frame.headerNanos)
				.append(" contentRenderNs=").append(frame.contentNanos)
				.append(" timelineClipEvents=").append(frame.totalEvents)
				.append(" modelEventCount=").append(frame.totalEvents)
				.append(" visibleRowEventCount=").append(frame.visibleRowEventCount)
				.append(" timeWindowCandidateCount=").append(frame.timeWindowCandidateCount)
				.append(" culledEventCount=").append(frame.culledEventCount)
				.append(" submittedEventCount=").append(frame.submittedEventCount)
				.append(" animationDrawn=").append(frame.animationDrawn)
				.append(" animationTotalCount=").append(frame.animationTotalCount)
				.append(" animationVisitedCount=").append(frame.animationVisitedCount)
				.append(" animationCandidateCount=").append(frame.animationCandidateCount)
				.append(" animationSubmittedCount=").append(frame.animationSubmittedCount)
				.append(" cameraCandidateCount=").append(frame.cameraCandidateCount)
				.append(" cameraSubmittedCount=").append(frame.cameraSubmittedCount)
				.append(" cameraClipDrawn=").append(frame.cameraClipDrawn)
				.append(" cameraClipTotalCount=").append(frame.cameraClipTotalCount)
				.append(" cameraClipVisitedCount=").append(frame.cameraClipVisitedCount)
				.append(" cameraClipCandidateCount=").append(frame.cameraClipCandidateCount)
				.append(" cameraClipSubmittedCount=").append(frame.cameraClipSubmittedCount)
				.append(" cameraKeyframeDrawn=").append(frame.cameraKeyframeDrawn)
				.append(" cameraKeyframeTotalCount=").append(frame.cameraKeyframeTotalCount)
				.append(" cameraKeyframeVisitedCount=").append(frame.cameraKeyframeVisitedCount)
				.append(" cameraKeyframeCandidateCount=").append(frame.cameraKeyframeCandidateCount)
				.append(" cameraKeyframeSubmittedCount=").append(frame.cameraKeyframeSubmittedCount)
				.append(" audioDrawn=").append(frame.audioDrawn)
				.append(" audioTotalCount=").append(frame.audioTotalCount)
				.append(" audioVisitedCount=").append(frame.audioVisitedCount)
				.append(" audioCandidateCount=").append(frame.audioCandidateCount)
				.append(" audioSubmittedCount=").append(frame.audioSubmittedCount)
				.append(" featureDrawn=").append(frame.featureDrawn)
				.append(" featureTotalCount=").append(frame.featureTotalCount)
				.append(" featureVisitedCount=").append(frame.featureVisitedCount)
				.append(" featureCandidateCount=").append(frame.featureCandidateCount)
				.append(" featureSubmittedCount=").append(frame.featureSubmittedCount)
				.append(" globalDrawn=").append(frame.globalDrawn)
				.append(" globalTotalCount=").append(frame.globalTotalCount)
				.append(" globalVisitedCount=").append(frame.globalVisitedCount)
				.append(" globalCandidateCount=").append(frame.globalCandidateCount)
				.append(" globalSubmittedCount=").append(frame.globalSubmittedCount)
				.append(" eventCullComputeNs=").append(frame.eventCullMeasured ? frame.eventCullComputeNs : NOT_MEASURED)
				.append(" eventRenderElapsedNs=").append(frame.eventRenderMeasured ? frame.eventRenderElapsedNs : NOT_MEASURED)
				.append(" animationVisited=").append(frame.visitedEvents)
				.append(" animationSubmitted=").append(frame.drawnEvents)
				.append(" animationSkipped=").append(frame.skippedEvents)
				.append(" diskReads=").append(frame.diskReadCount)
				.append(" diskWrites=").append(frame.diskWriteCount)
				.append('\n');
		}
	}

	private static volatile String commitCache;

	private static String commitSha() {
		String cached = commitCache;
		if (cached != null) {
			return cached;
		}
		try {
			Process process = new ProcessBuilder("git", "rev-parse", "--short=12", "HEAD")
				.redirectErrorStream(true)
				.start();
			String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
			if (process.waitFor() == 0 && !text.isEmpty() && !text.contains(" ")) {
				commitCache = text;
				return text;
			}
		} catch (IOException ex) {
			LOGGER.debug("无法读取 git 提交号", ex);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			LOGGER.debug("读取 git 提交号被中断", ex);
		}
		commitCache = "unavailable";
		return commitCache;
	}

	private static long percentile(long[] ring, int size, double percentile) {
		if (size <= 0) {
			return -1L;
		}
		long[] copy = Arrays.copyOf(ring, size);
		Arrays.sort(copy);
		int index = (int) Math.ceil(percentile * size) - 1;
		if (index < 0) {
			index = 0;
		}
		if (index >= size) {
			index = size - 1;
		}
		return copy[index];
	}

	private enum Stage { HEADER, CONTENT, WAVEFORM, HIT, PERSIST }

	static final class FrameSample {
		long frameId;
		long totalCpuNanos;
		int layoutBuildCount;
		long layoutBuildNanos;
		int logicalRows;
		int visibleModelRows;
		int viewportRows;
		int viewportCandidateRows;
		int culledRows;
		int drawnRows;
		int totalEvents;
		int visitedEvents;
		int drawnEvents;
		int skippedEvents;
		int visibleRowEventCount;
		int timeWindowCandidateCount;
		int culledEventCount;
		int submittedEventCount;
		boolean animationDrawn;
		boolean cameraClipDrawn;
		boolean cameraKeyframeDrawn;
		boolean audioDrawn;
		boolean featureDrawn;
		boolean globalDrawn;
		int animationTotalCount;
		int animationVisitedCount;
		int animationCandidateCount;
		int animationSubmittedCount;
		int cameraCandidateCount;
		int cameraSubmittedCount;
		int cameraClipTotalCount;
		int cameraClipVisitedCount;
		int cameraClipCandidateCount;
		int cameraClipSubmittedCount;
		int cameraKeyframeTotalCount;
		int cameraKeyframeVisitedCount;
		int cameraKeyframeCandidateCount;
		int cameraKeyframeSubmittedCount;
		int audioTotalCount;
		int audioVisitedCount;
		int audioCandidateCount;
		int audioSubmittedCount;
		int featureTotalCount;
		int featureVisitedCount;
		int featureCandidateCount;
		int featureSubmittedCount;
		int globalTotalCount;
		int globalVisitedCount;
		int globalCandidateCount;
		int globalSubmittedCount;
		long rowRangeComputeNs;
		long eventCullComputeNs;
		long eventRenderElapsedNs;
		boolean eventCullMeasured;
		boolean eventRenderMeasured;
		long headerNanos;
		long contentNanos;
		long waveformNanos;
		long hitTestNanos;
		long hashNanos;
		long persistNanos;
		int diskReadCount;
		int diskWriteCount;
		long diskReadNanos;
		long diskWriteNanos;

		void clear() {
			frameId = 0L;
			totalCpuNanos = 0L;
			layoutBuildCount = 0;
			layoutBuildNanos = 0L;
			logicalRows = 0;
			visibleModelRows = 0;
			viewportRows = 0;
			viewportCandidateRows = 0;
			culledRows = 0;
			drawnRows = 0;
			totalEvents = 0;
			visitedEvents = 0;
			drawnEvents = 0;
			skippedEvents = 0;
			visibleRowEventCount = 0;
			timeWindowCandidateCount = 0;
			culledEventCount = 0;
			submittedEventCount = 0;
			animationDrawn = false;
			cameraClipDrawn = false;
			cameraKeyframeDrawn = false;
			audioDrawn = false;
			featureDrawn = false;
			globalDrawn = false;
			animationTotalCount = 0;
			animationVisitedCount = 0;
			animationCandidateCount = 0;
			animationSubmittedCount = 0;
			cameraCandidateCount = 0;
			cameraSubmittedCount = 0;
			cameraClipTotalCount = 0;
			cameraClipVisitedCount = 0;
			cameraClipCandidateCount = 0;
			cameraClipSubmittedCount = 0;
			cameraKeyframeTotalCount = 0;
			cameraKeyframeVisitedCount = 0;
			cameraKeyframeCandidateCount = 0;
			cameraKeyframeSubmittedCount = 0;
			audioTotalCount = 0;
			audioVisitedCount = 0;
			audioCandidateCount = 0;
			audioSubmittedCount = 0;
			featureTotalCount = 0;
			featureVisitedCount = 0;
			featureCandidateCount = 0;
			featureSubmittedCount = 0;
			globalTotalCount = 0;
			globalVisitedCount = 0;
			globalCandidateCount = 0;
			globalSubmittedCount = 0;
			rowRangeComputeNs = 0L;
			eventCullComputeNs = 0L;
			eventRenderElapsedNs = 0L;
			eventCullMeasured = false;
			eventRenderMeasured = false;
			headerNanos = 0L;
			contentNanos = 0L;
			waveformNanos = 0L;
			hitTestNanos = 0L;
			hashNanos = 0L;
			persistNanos = 0L;
			diskReadCount = 0;
			diskWriteCount = 0;
			diskReadNanos = 0L;
			diskWriteNanos = 0L;
		}

		void copyFrom(FrameSample other) {
			frameId = other.frameId;
			totalCpuNanos = other.totalCpuNanos;
			layoutBuildCount = other.layoutBuildCount;
			layoutBuildNanos = other.layoutBuildNanos;
			logicalRows = other.logicalRows;
			visibleModelRows = other.visibleModelRows;
			viewportRows = other.viewportRows;
			viewportCandidateRows = other.viewportCandidateRows;
			culledRows = other.culledRows;
			drawnRows = other.drawnRows;
			totalEvents = other.totalEvents;
			visitedEvents = other.visitedEvents;
			drawnEvents = other.drawnEvents;
			skippedEvents = other.skippedEvents;
			visibleRowEventCount = other.visibleRowEventCount;
			timeWindowCandidateCount = other.timeWindowCandidateCount;
			culledEventCount = other.culledEventCount;
			submittedEventCount = other.submittedEventCount;
			animationDrawn = other.animationDrawn;
			cameraClipDrawn = other.cameraClipDrawn;
			cameraKeyframeDrawn = other.cameraKeyframeDrawn;
			audioDrawn = other.audioDrawn;
			featureDrawn = other.featureDrawn;
			globalDrawn = other.globalDrawn;
			animationTotalCount = other.animationTotalCount;
			animationVisitedCount = other.animationVisitedCount;
			animationCandidateCount = other.animationCandidateCount;
			animationSubmittedCount = other.animationSubmittedCount;
			cameraCandidateCount = other.cameraCandidateCount;
			cameraSubmittedCount = other.cameraSubmittedCount;
			cameraClipTotalCount = other.cameraClipTotalCount;
			cameraClipVisitedCount = other.cameraClipVisitedCount;
			cameraClipCandidateCount = other.cameraClipCandidateCount;
			cameraClipSubmittedCount = other.cameraClipSubmittedCount;
			cameraKeyframeTotalCount = other.cameraKeyframeTotalCount;
			cameraKeyframeVisitedCount = other.cameraKeyframeVisitedCount;
			cameraKeyframeCandidateCount = other.cameraKeyframeCandidateCount;
			cameraKeyframeSubmittedCount = other.cameraKeyframeSubmittedCount;
			audioTotalCount = other.audioTotalCount;
			audioVisitedCount = other.audioVisitedCount;
			audioCandidateCount = other.audioCandidateCount;
			audioSubmittedCount = other.audioSubmittedCount;
			featureTotalCount = other.featureTotalCount;
			featureVisitedCount = other.featureVisitedCount;
			featureCandidateCount = other.featureCandidateCount;
			featureSubmittedCount = other.featureSubmittedCount;
			globalTotalCount = other.globalTotalCount;
			globalVisitedCount = other.globalVisitedCount;
			globalCandidateCount = other.globalCandidateCount;
			globalSubmittedCount = other.globalSubmittedCount;
			rowRangeComputeNs = other.rowRangeComputeNs;
			eventCullComputeNs = other.eventCullComputeNs;
			eventRenderElapsedNs = other.eventRenderElapsedNs;
			eventCullMeasured = other.eventCullMeasured;
			eventRenderMeasured = other.eventRenderMeasured;
			headerNanos = other.headerNanos;
			contentNanos = other.contentNanos;
			waveformNanos = other.waveformNanos;
			hitTestNanos = other.hitTestNanos;
			hashNanos = other.hashNanos;
			persistNanos = other.persistNanos;
			diskReadCount = other.diskReadCount;
			diskWriteCount = other.diskWriteCount;
			diskReadNanos = other.diskReadNanos;
			diskWriteNanos = other.diskWriteNanos;
		}
	}
}
