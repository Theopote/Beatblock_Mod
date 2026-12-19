package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DeleteSelectedTimelineEntriesCommand;
import com.beatblock.timeline.command.DuplicateTimelineEventsCommand;
import com.beatblock.timeline.command.MoveEventCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editor.TimelineViewState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.2d cache lifetime, exact invalidation, and typed session stats.
 * Minecraft client frames remain NOT MEASURED.
 */
class Ee252dCacheSafetyTest {

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void cameraKeyframeMoveUndoAndRedoUseTheCommandChain() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 8.0);
		TimelineEvent first = TimelineOperations.addEvent(clip, 3.0, EventType.CAMERA_KEYFRAME, Map.of());
		TimelineEvent second = TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		List<String> before = documentIds(clip);

		assertEquals(second.getId(), cache.sortedKeyframes(clip).get(0).getId());
		assertEquals(first.getId(), cache.sortedKeyframes(clip).get(1).getId());

		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new MoveEventCommand(
			timeline, Timeline.TRACK_ID_CAMERA, clip.getId(), first.getId(), 3.0, 0.5)));
		List<TimelineEvent> afterMove = cache.sortedKeyframes(clip);
		assertEquals(first.getId(), afterMove.get(0).getId());
		assertEquals(second.getId(), afterMove.get(1).getId());
		assertEquals(before, documentIds(clip));

		commands.undo();
		List<TimelineEvent> afterUndo = cache.sortedKeyframes(clip);
		assertEquals(second.getId(), afterUndo.get(0).getId());
		assertEquals(first.getId(), afterUndo.get(1).getId());
		assertEquals(3.0, first.getTimeSeconds(), 1e-9);
		assertEquals(before, documentIds(clip));

		commands.redo();
		List<TimelineEvent> afterRedo = cache.sortedKeyframes(clip);
		assertEquals(first.getId(), afterRedo.get(0).getId());
		assertEquals(0.5, first.getTimeSeconds(), 1e-9);
		assertEquals(before, documentIds(clip));
	}

	@Test
	void sameIdReplacementDoesNotKeepTheOldKeyframeObject() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 8.0);
		TimelineEvent original = TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME, Map.of());
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		assertSame(original, cache.sortedKeyframes(clip).get(0));

		assertTrue(clip.removeEvent(original.getId()));
		TimelineEvent replacement = new TimelineEvent(
			original.getId(), original.getTimeSeconds(), EventType.CAMERA_KEYFRAME, Map.of());
		clip.addEvent(replacement);

		List<TimelineEvent> sorted = cache.sortedKeyframes(clip);
		assertEquals(1, sorted.size());
		assertSame(replacement, sorted.get(0));
		assertNotSame(original, sorted.get(0));
		assertEquals(2, cache.rebuildCount());
	}

	@Test
	void deletedCameraClipsLeaveTheCache() {
		Timeline timeline = Timeline.createDefault();
		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip first = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		Clip second = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 5.0, 8.0);
		TimelineOperations.addEvent(first, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		TimelineOperations.addEvent(second, 6.0, EventType.CAMERA_KEYFRAME, Map.of());
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		cache.sortedKeyframes(first);
		cache.sortedKeyframes(second);
		assertEquals(2, cache.size());

		SelectionState selection = new SelectionState();
		selection.selectClip(first.getId());
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new DeleteSelectedTimelineEntriesCommand(
			timeline, selection, new TimelineTrackListState())));
		cache.retainLiveClips(camera);
		assertEquals(1, cache.size());
		assertFalse(cache.containsClip(first.getId()));
		assertTrue(cache.containsClip(second.getId()));
	}

	@Test
	void repeatedCreateAndDeleteDoesNotGrowTheCache() {
		Timeline timeline = Timeline.createDefault();
		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		for (int i = 0; i < 40; i++) {
			Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, i, i + 0.5);
			TimelineOperations.addEvent(clip, i + 0.1, EventType.CAMERA_KEYFRAME, Map.of());
			cache.sortedKeyframes(clip);
			assertTrue(camera.removeClip(clip.getId()));
			cache.retainLiveClips(camera);
			assertEquals(0, cache.size());
		}
		cache.retainLiveClips(null);
		assertEquals(0, cache.size());
	}

	@Test
	void duplicatedCameraClipDoesNotShareCacheEntry() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineEvent key = TimelineOperations.addEvent(clip, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		assertSame(key, cache.sortedKeyframes(clip).get(0));

		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		CommandManager commands = new CommandManager();
		assertTrue(commands.execute(new DuplicateTimelineEventsCommand(timeline, selection, null)));

		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip copy = null;
		for (Clip candidate : camera.getClips()) {
			if (!candidate.getId().equals(clip.getId())) {
				copy = candidate;
			}
		}
		assertTrue(copy != null);
		List<TimelineEvent> copied = cache.sortedKeyframes(copy);
		assertEquals(1, copied.size());
		assertNotSame(key, copied.get(0));
		assertEquals(2, cache.size());
		assertSame(key, cache.sortedKeyframes(clip).get(0));
	}

	@Test
	void projectSwitchAndCloseIsolateTheRendererCache() {
		EventRenderer renderer = new EventRenderer();
		Timeline projectA = Timeline.createDefault();
		Clip clipA = TimelineOperations.addClip(projectA, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineEvent keyA = TimelineOperations.addEvent(clipA, 1.0, EventType.CAMERA_KEYFRAME, Map.of());
		Track cameraA = projectA.getTrack(Timeline.TRACK_ID_CAMERA);
		renderer.syncCameraKeyframeCache(projectA, cameraA);
		assertSame(keyA, renderer.cachedCameraKeyframes(clipA).get(0));
		assertEquals(1, renderer.cameraKeyframeCacheSize());

		Timeline projectB = Timeline.createDefault();
		Clip clipB = TimelineOperations.addClip(projectB, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		TimelineEvent keyB = TimelineOperations.addEvent(clipB, 2.0, EventType.CAMERA_KEYFRAME, Map.of());
		Track cameraB = projectB.getTrack(Timeline.TRACK_ID_CAMERA);
		renderer.syncCameraKeyframeCache(projectB, cameraB);
		assertEquals(0, renderer.cameraKeyframeCacheSize());
		assertSame(keyB, renderer.cachedCameraKeyframes(clipB).get(0));
		assertEquals(1, renderer.cameraKeyframeCacheSize());

		renderer.syncCameraKeyframeCache(projectA, cameraA);
		assertEquals(0, renderer.cameraKeyframeCacheSize());
		assertSame(keyA, renderer.cachedCameraKeyframes(clipA).get(0));

		renderer.releaseCameraKeyframeCache();
		assertEquals(0, renderer.cameraKeyframeCacheSize());
	}

	@Test
	void equalTimeKeyframesKeepDocumentOrderAndCacheDoesNotRewriteIt() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 8.0);
		TimelineEvent first = TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME, Map.of());
		TimelineEvent second = TimelineOperations.addEvent(clip, 2.0, EventType.CAMERA_KEYFRAME, Map.of());
		List<TimelineEvent> documentBefore = List.copyOf(clip.getEvents());
		CameraPathKeyframeCache cache = new CameraPathKeyframeCache();
		List<TimelineEvent> sorted = cache.sortedKeyframes(clip);
		assertEquals(first.getId(), sorted.get(0).getId());
		assertEquals(second.getId(), sorted.get(1).getId());
		assertEquals(documentBefore, clip.getEvents());
		assertSame(documentBefore.get(0), clip.getEvents().get(0));
	}

	@Test
	void featureVisitedIsTheLowerBoundWalkNotTheWholeList() {
		List<FeatureEvent> events = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			events.add(new FeatureEvent(i * 0.5, 0.4f));
		}
		TimelineEventTimeCull.Counts counts = TimelineEventTimeCull.countFeature(
			events, TimelineEventTimeCull.window(view(5.0), 400f));
		assertEquals(20, counts.total);
		assertTrue(counts.visited < counts.total);
		assertTrue(counts.visited >= counts.candidates);
		assertEquals(counts.candidates, counts.submitted);
	}

	@Test
	void typedSessionStatsCoverMoreThanTheLastFrame() {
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
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.CAMERA_KEYFRAME, 8, 8, 3, 3,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();

		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 40, 2, 1, 1,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.ANIMATION, 10, 10, 3, 3, 100L, 200L);
		TimelinePerfSampler.endFrame();

		String report = TimelinePerfSampler.exportReport();
		assertTrue(report.contains("featureVisitedCount.last=2"));
		assertTrue(report.contains("featureTotalCount.last=40"));
		assertTrue(report.contains("featureCandidateCount.session.samples=2"));
		assertTrue(report.contains("featureCandidateCount.session"));
		assertTrue(report.contains("mean="));
		assertTrue(report.contains("approxP50="));
		assertTrue(report.contains("approxP95="));
		assertTrue(report.contains("max="));
		assertTrue(report.contains("cameraClipCandidateCount.session.samples=2"));
		assertTrue(report.contains("cameraKeyframeCandidateCount.session.samples=2"));
		assertTrue(report.contains("eventCullComputeScope=animation renderAnimationEventBlocks only"));
		assertTrue(report.contains("unmeasuredEventTiming=cameraClip,cameraKeyframe,audio,feature,global NOT MEASURED"));
		assertTrue(report.contains("featureVisited=lower-bound walk, not events.size()"));
		assertTrue(report.contains("eventCullCompute.session.samples=1"));
	}

	@Test
	void disabledSamplerAndResetLeaveNoTypedSession() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 12, 3, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();
		assertEquals(1, TimelinePerfSampler.frameCount());

		TimelinePerfSampler.reset();
		assertEquals(0, TimelinePerfSampler.frameCount());
		String afterReset = TimelinePerfSampler.exportReport();
		assertTrue(afterReset.contains("featureCandidateCount.session.samples=0"));

		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.addTypedEventCullCounts(
			TimelinePerfSampler.EventCullKind.FEATURE, 12, 3, 2, 2,
			TimelinePerfSampler.NOT_MEASURED, TimelinePerfSampler.NOT_MEASURED);
		TimelinePerfSampler.endFrame();
		assertEquals(0, TimelinePerfSampler.frameCount());
	}

	private static List<String> documentIds(Clip clip) {
		List<String> ids = new ArrayList<>();
		for (TimelineEvent event : clip.getEvents()) {
			ids.add(event.getId());
		}
		return ids;
	}

	private static TimelineViewState view(double startSeconds) {
		TimelineViewState view = new TimelineViewState();
		view.setViewStartTimeSeconds(startSeconds);
		view.setZoom(100f);
		view.setViewEndTimeSeconds(startSeconds + 10.0);
		return view;
	}
}
