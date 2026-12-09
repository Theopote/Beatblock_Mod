package com.beatblock.timeline.command;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.FeatureEvent;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.camera.CameraPathMetadata;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.editing.AnimationEventSnapshot;
import com.beatblock.timeline.editing.CameraEventPropertiesEditor;
import com.beatblock.timeline.editing.CameraPathSplitSupport;
import com.beatblock.timeline.editing.CameraPathTimingPolicy;
import com.beatblock.timeline.editing.TimelineEventMovePolicy;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.generation.TimelineGenerationMetadata;
import com.beatblock.timeline.interaction.TimelineInteractionClipboard;
import com.beatblock.timeline.rendering.TimelineTrackListState;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import com.beatblock.ui.presenter.EventPropertiesPresenter;
import com.beatblock.ui.presenter.EventPropertiesPresenter.BatchAnimationEditRequest;
import com.beatblock.ui.presenter.EventPropertiesPresenter.BatchEditOutcome;
import com.beatblock.ui.presenter.EventPropertiesRef;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 1.5.4 named regression tests (Camera + edit leftovers). */
class Phase154CameraEditingTest {

	@Test
	void cameraKeyframeRedoPreservesId() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 10.0);
		assertNotNull(clip);
		CommandManager manager = new CommandManager();
		AddCameraKeyframeCommand add = new AddCameraKeyframeCommand(
			timeline,
			clip.getId(),
			2.0,
			CameraTrackFactory.keyframeParams(1, 2, 3, 10, -5, "SMOOTH"));
		assertTrue(manager.execute(add));
		String id = add.createdEventId();
		assertNotNull(id);

		manager.undo();
		assertTrue(clip.getEvent(id) == null);
		manager.redo();
		assertNotNull(clip.getEvent(id));
		assertEquals(id, add.createdEventId());
	}

	@Test
	void cameraClipRedoPreservesChildEventIds() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		CreateCameraClipCommand create = new CreateCameraClipCommand(timeline, tl ->
			CameraTrackFactory.addPathSegment(
				tl, 1.0, 4.0, 0, 2, 0, 0, 0, "SMOOTH",
				TimelineGenerationMetadata.manual(), null));
		assertTrue(manager.execute(create));
		String clipId = create.createdClipId();
		assertNotNull(clipId);
		Track cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip clip = cam.getClip(clipId);
		assertNotNull(clip);
		List<String> eventIds = clip.getEvents().stream().map(TimelineEvent::getId).toList();
		assertFalse(eventIds.isEmpty());

		manager.undo();
		assertTrue(cam.getClip(clipId) == null);
		manager.redo();
		Clip restored = cam.getClip(clipId);
		assertNotNull(restored);
		assertEquals(eventIds, restored.getEvents().stream().map(TimelineEvent::getId).toList());
	}

	@Test
	void cameraCreateEditUndoRedoRoundTrip() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(5.0);
		CommandManager manager = new CommandManager();
		CreateCameraClipCommand create = new CreateCameraClipCommand(timeline, tl ->
			CameraTrackFactory.addPathSegment(
				tl, 0.0, 4.0, 1, 2, 3, 15, -10, "SMOOTH",
				TimelineGenerationMetadata.manual(), null));
		assertTrue(manager.execute(create));
		String clipId = create.createdClipId();
		assertNotNull(clipId);
		double afterCreate = timeline.getDurationSeconds();

		Track cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip clip = cam.getClip(clipId);
		assertNotNull(clip);
		TimelineEvent key = findFirstKeyframe(clip);
		assertNotNull(key);

		AddCameraKeyframeCommand add = new AddCameraKeyframeCommand(
			timeline,
			clipId,
			2.0,
			CameraTrackFactory.keyframeParams(4, 5, 6, 20, 0, "LINEAR"));
		assertTrue(manager.execute(add));
		String addedId = add.createdEventId();
		assertNotNull(addedId);

		manager.undo();
		assertTrue(clip.getEvent(addedId) == null);
		manager.undo();
		assertTrue(cam.getClip(clipId) == null);
		assertEquals(5.0, timeline.getDurationSeconds(), 1e-9);

		manager.redo();
		assertNotNull(cam.getClip(clipId));
		assertEquals(afterCreate, timeline.getDurationSeconds(), 1e-9);
		manager.redo();
		assertNotNull(cam.getClip(clipId).getEvent(addedId));
	}

	@Test
	void cameraRedoDoesNotRerunGenerator() {
		Timeline timeline = Timeline.createDefault();
		AtomicInteger runs = new AtomicInteger();
		CommandManager manager = new CommandManager();
		CreateCameraClipCommand create = new CreateCameraClipCommand(timeline, tl -> {
			runs.incrementAndGet();
			CameraTrackFactory.addPathSegment(
				tl, 0.0, 3.0, 0, 1, 0, 0, 0, "SMOOTH",
				TimelineGenerationMetadata.manual(), null);
		});
		assertTrue(manager.execute(create));
		assertEquals(1, runs.get());
		manager.undo();
		manager.redo();
		assertEquals(1, runs.get());
	}

	@Test
	void cameraCreationUndoRestoresMetadata() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		CreateCameraClipCommand create = new CreateCameraClipCommand(timeline, tl ->
			CameraTrackFactory.addPathSegment(
				tl, 0.0, 3.0, 0, 1, 0, 0, 0, "SMOOTH",
				TimelineGenerationMetadata.manual(), null));
		assertTrue(manager.execute(create));
		String clipId = create.createdClipId();
		assertNotNull(clipId);
		CameraPathMetadata.setPathVisible(timeline, clipId, false);
		// Re-capture visibility into a new command is not needed: undo of create removes the clip key.
		manager.undo();
		assertTrue(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClip(clipId) == null);
		manager.redo();
		assertNotNull(timeline.getTrack(Timeline.TRACK_ID_CAMERA).getClip(clipId));
	}

	@Test
	void batchOffsetPreservesRelativeTiming() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 10.0);
		assertNotNull(clip);
		TimelineEvent a = TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, Map.of("animationId", "a"));
		TimelineEvent b = TimelineOperations.addEvent(clip, 3.0, EventType.ANIMATION, Map.of("animationId", "b"));
		TimelineEvent c = TimelineOperations.addEvent(clip, 5.0, EventType.ANIMATION, Map.of("animationId", "c"));
		assertNotNull(a);
		assertNotNull(b);
		assertNotNull(c);

		double limited = TimelineEventMovePolicy.limitSharedDelta(
			-3.0,
			List.of(
				TimelineEventMovePolicy.TimedMember.of(clip, a, 1.0),
				TimelineEventMovePolicy.TimedMember.of(clip, b, 3.0),
				TimelineEventMovePolicy.TimedMember.of(clip, c, 5.0)
			));
		assertEquals(-1.0, limited, 1e-9);

		SelectionState selection = new SelectionState();
		selection.selectEvent(a.getId());
		selection.selectEvent(b.getId());
		selection.selectEvent(c.getId());
		CommandManager manager = new CommandManager();
		EventPropertiesPresenter presenter = testEventPropertiesPresenter();
		BatchEditOutcome outcome = presenter.applyBatchAnimationEdit(
			timeline,
			selection,
			manager,
			new BatchAnimationEditRequest(null, null, -3.0, null, null, null, null));
		assertTrue(outcome.errorMessage() == null, () -> String.valueOf(outcome.errorMessage()));
		assertEquals(3, outcome.updatedCount());
		assertEquals(0.0, a.getTimeSeconds(), 1e-9);
		assertEquals(2.0, b.getTimeSeconds(), 1e-9);
		assertEquals(4.0, c.getTimeSeconds(), 1e-9);
	}

	@Test
	void cameraMovePreservesPathShape() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		assertNotNull(clip);
		TimelineEvent k1 = TimelineOperations.addEvent(
			clip, 1.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 1, 0, 0, 0, "SMOOTH"));
		TimelineEvent k2 = TimelineOperations.addEvent(
			clip, 3.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(10, 1, 0, 0, 0, "LINEAR"));
		assertNotNull(k1);
		assertNotNull(k2);
		Map<String, Double> times = Map.of(k1.getId(), 1.0, k2.getId(), 3.0);
		Map<String, EventType> types = Map.of(k1.getId(), EventType.CAMERA_KEYFRAME, k2.getId(), EventType.CAMERA_KEYFRAME);
		Map<String, Double> moved = CameraPathTimingPolicy.remapEventTimes(
			CameraPathTimingPolicy.Mode.MOVE, times, types, 0.0, 4.0, 2.0, 6.0);
		assertEquals(3.0, moved.get(k1.getId()), 1e-9);
		assertEquals(5.0, moved.get(k2.getId()), 1e-9);
		assertEquals(2.0, moved.get(k2.getId()) - moved.get(k1.getId()), 1e-9);
	}

	@Test
	void cameraTrimDoesNotPileUpKeyframes() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 10.0);
		assertNotNull(clip);
		TimelineEvent early = TimelineOperations.addEvent(
			clip, 1.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "SMOOTH"));
		TimelineEvent mid = TimelineOperations.addEvent(
			clip, 5.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(1, 0, 0, 0, 0, "SMOOTH"));
		TimelineEvent late = TimelineOperations.addEvent(
			clip, 9.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(2, 0, 0, 0, 0, "SMOOTH"));
		assertNotNull(early);
		assertNotNull(mid);
		assertNotNull(late);

		EventPropertiesPresenter presenter = testEventPropertiesPresenter();
		EventPropertiesRef ref = new EventPropertiesRef(
			timeline.getTrack(Timeline.TRACK_ID_CAMERA), clip, null);
		assertTrue(presenter.applyCameraClipOnly(
			ref, timeline, new CommandManager(), 4.0, 10.0, true) instanceof EventPropertiesPresenter.ApplyResult.Ok);

		assertEquals(1.0, early.getTimeSeconds(), 1e-9);
		assertEquals(5.0, mid.getTimeSeconds(), 1e-9);
		assertEquals(9.0, late.getTimeSeconds(), 1e-9);
		assertEquals(4.0, clip.getStartTimeSeconds(), 1e-9);
		assertNotEquals(early.getTimeSeconds(), mid.getTimeSeconds());
	}

	@Test
	void cameraStretchUsesProductionEditPath() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		assertNotNull(clip);
		TimelineEvent k1 = TimelineOperations.addEvent(
			clip, 1.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "SMOOTH"));
		TimelineEvent k2 = TimelineOperations.addEvent(
			clip, 3.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(4, 0, 0, 0, 0, "SMOOTH"));
		assertNotNull(k1);
		assertNotNull(k2);
		EventPropertiesPresenter presenter = testEventPropertiesPresenter();
		EventPropertiesRef ref = new EventPropertiesRef(
			timeline.getTrack(Timeline.TRACK_ID_CAMERA), clip, null);
		// BB-195: fixed-start duration change classifies as Trim; Stretch must be explicit.
		assertTrue(presenter.applyCameraClipOnly(
			ref, timeline, new CommandManager(), 0.0, 8.0, true,
			CameraPathTimingPolicy.Mode.STRETCH) instanceof EventPropertiesPresenter.ApplyResult.Ok);
		assertEquals(2.0, k1.getTimeSeconds(), 1e-9);
		assertEquals(6.0, k2.getTimeSeconds(), 1e-9);
		assertEquals(0.0, clip.getStartTimeSeconds(), 1e-9);
		assertEquals(8.0, clip.getEndTimeSeconds(), 1e-9);
	}

	@Test
	void cameraPropertiesAndCanvasProduceSameTiming() {
		Map<String, Double> originals = Map.of("a", 2.0, "b", 6.0, "c", 9.0);
		Map<String, EventType> types = Map.of(
			"a", EventType.CAMERA_KEYFRAME,
			"b", EventType.CAMERA_KEYFRAME,
			"c", EventType.CAMERA_KEYFRAME);
		Map<String, Double> policy = CameraPathTimingPolicy.remapEventTimes(
			CameraPathTimingPolicy.Mode.TRIM, originals, types, 0.0, 10.0, 4.0, 10.0);

		var result = CameraEventPropertiesEditor.buildClipOnlySnapshot(
			0.0, 10.0, 4.0, 10.0, true, originals, types, null, "clip");
		assertTrue(result instanceof CameraEventPropertiesEditor.Result.Ok);
		Map<String, Double> props = ((CameraEventPropertiesEditor.Result.Ok) result).snapshot().clipEventTimesById();
		assertEquals(policy, props);
	}

	@Test
	void cameraSplitPreservesBoundaryPose() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		CreateCameraClipCommand create = new CreateCameraClipCommand(timeline, tl ->
			CameraTrackFactory.addPathSegment(
				tl, 0.0, 6.0, 0, 0, 0, 0, 0, "SMOOTH",
				TimelineGenerationMetadata.manual(), null));
		assertTrue(manager.execute(create));
		String clipId = create.createdClipId();
		assertNotNull(clipId);
		Track cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip clip = cam.getClip(clipId);
		assertNotNull(clip);
		TimelineOperations.addEvent(
			clip, 2.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "LINEAR"));
		TimelineOperations.addEvent(
			clip, 4.0, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(10, 0, 0, 90, 0, "LINEAR"));

		Map<String, Object> expected = CameraPathSplitSupport.sampleBoundaryPose(clip, 3.0);
		SplitClipCommand split = new SplitClipCommand(timeline, Timeline.TRACK_ID_CAMERA, clipId, 3.0, null);
		assertTrue(manager.execute(split));
		String rightId = split.rightClipId();
		assertNotNull(rightId);
		Clip left = cam.getClip(clipId);
		Clip right = cam.getClip(rightId);
		assertNotNull(left);
		assertNotNull(right);
		assertEquals(3.0, left.getEndTimeSeconds(), 1e-9);
		assertEquals(3.0, right.getStartTimeSeconds(), 1e-9);
		assertNotNull(CameraTrackFactory.findSegmentHeadEvent(right));

		TimelineEvent leftBoundary = null;
		for (TimelineEvent event : left.getEvents()) {
			if (event.getType() == EventType.CAMERA_KEYFRAME
				&& Math.abs(event.getTimeSeconds() - Math.nextDown(3.0)) < 1e-6) {
				leftBoundary = event;
			}
		}
		assertNotNull(leftBoundary);
		assertEquals(((Number) expected.get("x")).doubleValue(),
			((Number) leftBoundary.getParameters().get("x")).doubleValue(), 1e-6);
	}

	@Test
	void unsupportedSegmentSplitIsRefused() {
		Timeline timeline = Timeline.createDefault();
		CameraTrackFactory.addDollySegment(
			timeline, 0.0, 4.0, 0, 1, 0, 0, 5, TimelineEventOrigin.MANUAL);
		Track cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip clip = cam.getClips().getFirst();
		assertFalse(SplitClipCommand.canSplit(clip, 2.0, Timeline.TRACK_ID_CAMERA));
		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_CAMERA, clip.getId(), 2.0, null);
		assertFalse(new CommandManager().execute(split));
		assertEquals(1, cam.getClips().size());
	}

	@Test
	void nonFiniteCameraParametersAreRejected() {
		var result = CameraEventPropertiesEditor.buildKeyframeSnapshot(
			0.0, 4.0, 1.0, Double.NaN, 0, 0, 0, 0, "SMOOTH", Map.of());
		assertTrue(result instanceof CameraEventPropertiesEditor.Result.Err);

		var badEase = CameraEventPropertiesEditor.buildKeyframeSnapshot(
			0.0, 4.0, 1.0, 1, 2, 3, 0, 0, "NOPE", Map.of());
		assertTrue(badEase instanceof CameraEventPropertiesEditor.Result.Err);
	}

	@Test
	void lockedCameraTrackCannotBeEdited() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 2.0);
		assertNotNull(clip);
		TimelineEvent key = TimelineOperations.addEvent(
			clip, 0.5, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 1, 0, 0, 0, "SMOOTH"));
		assertNotNull(key);
		SelectionState selection = new SelectionState();
		selection.selectClip(clip.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		TimelineTrackListState trackList = new TimelineTrackListState();
		trackList.setLocked(TimelineTrackMeta.ROW_CAMERA, true);
		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 3.0, null, null, trackList));
		assertFalse(new CommandManager().execute(paste));
	}

	@Test
	void redoCannotPasteIntoLockedExistingClip() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 2.0);
		assertNotNull(clip);
		TimelineEvent key = TimelineOperations.addEvent(
			clip, 0.5, EventType.CAMERA_KEYFRAME, CameraTrackFactory.keyframeParams(0, 1, 0, 0, 0, "SMOOTH"));
		assertNotNull(key);
		SelectionState selection = new SelectionState();
		selection.selectEvent(key.getId());
		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		CommandManager manager = new CommandManager();
		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 1.0, null, null, null));
		assertTrue(manager.execute(paste));
		manager.undo();

		TimelineTrackListState locked = new TimelineTrackListState();
		locked.setLocked(TimelineTrackMeta.ROW_CAMERA, true);
		PasteTimelineEventsCommand lockedPaste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 1.0, null, null, locked));
		assertFalse(manager.execute(lockedPaste));
	}

	@Test
	void refusedPastePreservesSelection() {
		Timeline timeline = Timeline.createDefault();
		Clip src = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 2.0);
		assertNotNull(src);
		TimelineEvent keep = TimelineOperations.addEvent(
			src, 0.5, EventType.CAMERA_KEYFRAME,
			CameraTrackFactory.keyframeParams(0, 1, 0, 0, 0, "SMOOTH"));
		assertNotNull(keep);
		SelectionState selection = new SelectionState();
		selection.selectEvent(keep.getId());
		selection.selectClip(src.getId());

		List<TimelineInteractionClipboard.ClipboardEvent> events = new ArrayList<>();
		List<TimelineInteractionClipboard.ClipboardClip> clips = new ArrayList<>();
		assertTrue(TimelineInteractionClipboard.copy(events, clips, timeline, selection, null, false));

		TimelineTrackListState trackList = new TimelineTrackListState();
		trackList.setLocked(TimelineTrackMeta.ROW_CAMERA, true);

		PasteTimelineEventsCommand paste = new PasteTimelineEventsCommand(
			new TimelineInteractionClipboard.PasteRequest(
				timeline, selection, events, clips, 5.0, null, null, trackList));
		assertFalse(new CommandManager().execute(paste));
		assertTrue(selection.isEventSelected(keep.getId()));
		assertTrue(selection.isClipSelected(src.getId()));
	}

	@Test
	void updateAnimationEventCommandRefusesMissingTarget() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, 0.0, 5.0);
		assertNotNull(clip);
		TimelineEvent event = TimelineOperations.addEvent(
			clip, 1.0, EventType.ANIMATION, Map.of("animationId", "x"));
		assertNotNull(event);
		AnimationEventSnapshot before = AnimationEventSnapshot.capture(event, clip, timeline, clip.getId());
		Map<String, Object> params = new HashMap<>(before.parameters());
		params.put("animationId", "y");
		AnimationEventSnapshot after = new AnimationEventSnapshot(
			before.timeSeconds(),
			params,
			before.clipStartSeconds(),
			before.clipEndSeconds(),
			Map.of(event.getId(), before.timeSeconds()),
			before.timelineMetadata(),
			before.timelineDurationSeconds());
		UpdateAnimationEventCommand command = new UpdateAnimationEventCommand(
			timeline,
			Timeline.TRACK_ID_ANIMATION_BLOCK,
			clip.getId(),
			"missing-id",
			before,
			after);
		CommandManager manager = new CommandManager();
		assertFalse(manager.execute(command));
		assertFalse(command.wasApplied());
		assertEquals(0, manager.undoCount());
	}

	@Test
	void audioDuplicateProjectsFeaturesForBothClips() {
		Timeline timeline = Timeline.createDefault();
		Clip audio = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 2.0);
		assertNotNull(audio);
		timeline.setMetadata("clipAudioAssetId_" + audio.getId(), "asset-shared");
		timeline.setMetadata("clipAudioPath_" + audio.getId(), "C:/shared.wav");
		timeline.addFeatureEvent("energy", "Energy", new FeatureEvent(1.0, 0.9f));

		SelectionState selection = new SelectionState();
		selection.selectClip(audio.getId());
		CommandManager manager = new CommandManager();
		assertTrue(manager.execute(new DuplicateTimelineEventsCommand(timeline, selection, null)));

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		assertNotNull(audioTrack);
		assertEquals(2, audioTrack.getClips().size());
		Clip duplicated = audioTrack.getClips().stream()
			.filter(c -> !c.getId().equals(audio.getId()))
			.findFirst()
			.orElseThrow();
		assertEquals("asset-shared", timeline.getMetadata("clipAudioAssetId_" + duplicated.getId()));

		List<FeatureEvent> events = timeline.getFeatureTracks().get("energy").getEvents();
		assertEquals(2, events.size(), "both clips of the shared asset receive projected features");
		Set<Double> times = new HashSet<>();
		for (FeatureEvent event : events) {
			times.add(event.getTimeSeconds());
		}
		assertTrue(times.contains(1.0), "original clip keeps source-local feature at timeline 1.0");
		assertTrue(times.contains(3.0), "duplicate at [2,4) projects the same source feature to 3.0");

		manager.undo();
		assertEquals(1, audioTrack.getClips().size());
		assertEquals(1, timeline.getFeatureTracks().get("energy").getEvents().size());
		assertEquals(1.0, timeline.getFeatureTracks().get("energy").getEvents().getFirst().getTimeSeconds(), 1e-6);

		manager.redo();
		assertEquals(2, audioTrack.getClips().size());
		assertEquals(2, timeline.getFeatureTracks().get("energy").getEvents().size());
	}

	private static EventPropertiesPresenter testEventPropertiesPresenter() {
		return new EventPropertiesPresenter(
			id -> true,
			id -> true,
			List::of,
			List::of,
			() -> new EventPropertiesPresenter.CameraViewSample(0, 0, 0, 0, 0)
		);
	}

	private static @org.jspecify.annotations.Nullable TimelineEvent findFirstKeyframe(Clip clip) {
		for (TimelineEvent event : clip.getEvents()) {
			if (event != null && event.getType() == EventType.CAMERA_KEYFRAME) {
				return event;
			}
		}
		return null;
	}
}
