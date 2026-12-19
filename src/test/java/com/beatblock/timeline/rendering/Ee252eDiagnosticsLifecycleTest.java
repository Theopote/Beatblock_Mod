package com.beatblock.timeline.rendering;

import com.beatblock.test.WithBeatBlockContext;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DeleteSelectedTimelineEntriesCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.project.ProjectRuntimeResetService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.2e lifecycle and typed-stat closure.
 * Minecraft client frames remain NOT MEASURED.
 */
@WithBeatBlockContext
class Ee252eDiagnosticsLifecycleTest {

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void beginFrameSyncsCacheWhenCameraRowIsNotDrawn() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineEvent key = TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		editor.prepareRenderCaches();
		assertSame(key, editor.cachedCameraKeyframes(clip).get(0));
		assertEquals(1, editor.cameraKeyframeCacheSize());

		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		assertTrue(new CommandManager().execute(new DeleteSelectedTimelineEntriesCommand(
			timeline, selection, new TimelineTrackListState())));

		editor.prepareRenderCaches();
		assertEquals(0, editor.cameraKeyframeCacheSize());
		editor.shutdown();
	}

	@Test
	void projectSwitchAndUiCloseReleaseCacheWithoutDrawingCamera() {
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline);
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		editor.prepareRenderCaches();
		editor.cachedCameraKeyframes(clip);
		assertEquals(1, editor.cameraKeyframeCacheSize());

		editor.clearTransientEditState();
		assertEquals(0, editor.cameraKeyframeCacheSize());

		editor.prepareRenderCaches();
		editor.cachedCameraKeyframes(clip);
		assertEquals(1, editor.cameraKeyframeCacheSize());

		ProjectRuntimeResetService reset = new ProjectRuntimeResetService(() -> editor);
		reset.reset(ProjectRuntimeResetService.Mode.CLOSE_UI);
		assertEquals(0, editor.cameraKeyframeCacheSize());

		editor.prepareRenderCaches();
		editor.cachedCameraKeyframes(clip);
		editor.shutdown();
		assertEquals(0, editor.cameraKeyframeCacheSize());
	}

	@Test
	void typedSessionMeanMaxAndPercentilesMatchRecordedFrames() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);

		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 40, 6, 4, 4,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.CAMERA_CLIP, 3, 3, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();

		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 40, 2, 1, 1,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();

		String report = TimelinePerfSampler.exportReport();
		// log2 bucket 0 reports 0 for values 0 and 1, so P50 of {4,1} is the bucket-0 edge.
		assertTrue(report.contains(
			"featureCandidateCount.session.samples=2 min=1 mean=2.5 approxP50=0 approxP95=4 approxP99=4 max=4"));
		assertTrue(report.contains("featureVisitedCount.last=2"));
		assertTrue(report.contains("featureTotalCount.last=40"));
		assertTrue(report.contains("featureCandidateCount.last=1"));
		assertTrue(report.contains("featureSubmittedCount.last=1"));
		assertTrue(report.contains("cameraClipDrawn.last=false"));
		assertTrue(report.contains("cameraClipCandidateCount.last=0"));
		assertTrue(report.contains("cameraClipTotalCount.last=0"));
		assertTrue(report.contains(
			"cameraClipCandidateCount.session.samples=2 min=0 mean=1.0 approxP50=0 approxP95=2"));
		assertTrue(report.contains("animationTotalCount.last="));
		assertTrue(report.contains("audioVisitedCount.last="));
		assertTrue(report.contains("globalSubmittedCount.last="));
		assertTrue(report.contains("cameraKeyframeVisitedCount.session.samples=2"));
		assertTrue(report.contains("eventCullCompute.session.samples=0"));
		assertTrue(report.contains("zeroTypedCount=either the row was not drawn this frame"));
		assertTrue(report.contains("slowFrame "));
		assertTrue(report.contains("featureCandidateCount=4") || report.contains("featureCandidateCount=1"));
		assertTrue(report.contains("eventCullComputeNs=-1"));
		assertTrue(report.contains("featureDrawn=true"));
	}

	@Test
	void undrawnCameraFrameIsZeroBecauseTheRowWasNotSubmitted() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.ANIMATION, 10, 10, 3, 3, 100L, 200L);
		TimelinePerfSampler.endFrame();

		String report = TimelinePerfSampler.exportReport();
		assertTrue(report.contains("animationDrawn.last=true"));
		assertTrue(report.contains("cameraClipDrawn.last=false"));
		assertTrue(report.contains("cameraKeyframeDrawn.last=false"));
		assertTrue(report.contains("cameraClipVisitedCount.last=0"));
		assertTrue(report.contains("eventCullCompute.session.samples=1"));
		assertTrue(report.contains("eventRenderElapsed.session.samples=1"));
		assertFalse(report.contains("cameraClipDrawn.last=true"));
	}

	@Test
	void resetAndDisabledSamplerClearTypedSession() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 12, 3, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();
		assertEquals(1, TimelinePerfSampler.frameCount());

		TimelinePerfSampler.reset();
		String afterReset = TimelinePerfSampler.exportReport();
		assertEquals(0, TimelinePerfSampler.frameCount());
		assertTrue(afterReset.contains("featureCandidateCount.session.samples=0"));
		assertTrue(afterReset.contains("featureTotalCount.session.samples=0"));
		assertTrue(afterReset.contains("mean=-1.0"));

		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.AUDIO, 4, 4, 1, 1,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();
		assertEquals(0, TimelinePerfSampler.frameCount());
	}
}
