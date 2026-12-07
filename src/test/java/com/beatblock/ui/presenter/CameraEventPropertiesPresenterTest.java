package com.beatblock.ui.presenter;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraSegmentKind;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import com.beatblock.ui.presenter.EventPropertiesPresenter.CameraViewSample;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraEventPropertiesPresenterTest {

	private Timeline timeline;
	private Track cameraTrack;
	private Clip clip;
	private TimelineEvent segmentEvent;
	private TimelineEvent keyframeEvent;
	private CommandManager commands;
	private AtomicInteger edits;
	private TimelineDocumentChangeNotifier.Listener editListener;
	private CameraEventPropertiesPresenter presenter;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		cameraTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		clip = new Clip("cam1", 1.0, 5.0);
		segmentEvent = new TimelineEvent("seg1", 1.0, EventType.CAMERA_SEGMENT, Map.of("kind", "DOLLY"));
		keyframeEvent = new TimelineEvent("kf1", 2.0, EventType.CAMERA_KEYFRAME, Map.of("x", 0.0, "y", 64.0, "z", 0.0));
		clip.addEvent(segmentEvent);
		clip.addEvent(keyframeEvent);
		cameraTrack.addClip(clip);
		commands = new CommandManager();
		edits = new AtomicInteger();
		editListener = edits::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(editListener);
		presenter = new CameraEventPropertiesPresenter(
			() -> new CameraViewSample(10.0, 70.0, -5.0, 45.0f, -15.0f),
			new EventPropertiesCommitter(null)
		);
	}

	@AfterEach
	void tearDown() {
		TimelineDocumentChangeNotifier.removeListener(editListener);
	}

	@Test
	void applyCameraClipOnlyUpdatesTimingWithUndo() {
		EventPropertiesRef ref = new EventPropertiesRef(cameraTrack, clip, null);
		ApplyResult res = presenter.applyCameraClipOnly(ref, timeline, commands, 2.0, 6.0, true);
		assertInstanceOf(ApplyResult.Ok.class, res);
		assertEquals(1, edits.get());
		assertEquals(2.0, clip.getStartTimeSeconds(), 1e-9);
		assertEquals(6.0, clip.getEndTimeSeconds(), 1e-9);
	}

	@Test
	void applyCameraKindChangeSwitchesSegmentKindAndPopulatesDefaults() {
		EventPropertiesRef ref = new EventPropertiesRef(cameraTrack, clip, segmentEvent);
		ApplyResult res = presenter.applyCameraKindChange(ref, timeline, commands, CameraSegmentKind.ORBIT);
		assertInstanceOf(ApplyResult.Ok.class, res);
		assertEquals("ORBIT", segmentEvent.getParameters().get("kind"));
		assertTrue(segmentEvent.getParameters().containsKey("targetX"));
	}

	@Test
	void applyAndDeleteCameraKeyframeCommitToUndoStack() {
		EventPropertiesRef kfRef = new EventPropertiesRef(cameraTrack, clip, keyframeEvent);
		ApplyResult editRes = presenter.applyCameraKeyframe(kfRef, timeline, commands, 2.5, 1.0, 65.0, 2.0, 30.0, -10.0, "SMOOTH");
		assertInstanceOf(ApplyResult.Ok.class, editRes);
		assertEquals(2.5, keyframeEvent.getTimeSeconds(), 1e-9);

		ApplyResult delRes = presenter.deleteCameraKeyframe(kfRef, timeline, commands);
		assertInstanceOf(ApplyResult.Ok.class, delRes);
		assertFalse(clip.getEvents().contains(keyframeEvent));

		commands.undo();
		assertTrue(clip.getEvents().contains(keyframeEvent));
	}

	@Test
	void deleteCameraKeyframeRejectsNonKeyframeEvent() {
		EventPropertiesRef segRef = new EventPropertiesRef(cameraTrack, clip, segmentEvent);
		assertInstanceOf(ApplyResult.Err.class, presenter.deleteCameraKeyframe(segRef, timeline, commands));
		assertInstanceOf(ApplyResult.Err.class, presenter.deleteCameraKeyframe(segRef, timeline, null));
	}

	@Test
	void captureSegmentViewParamsExtractsCameraPoseForAllKinds() {
		assertTrue(presenter.currentCameraView().isPresent());
		for (CameraSegmentKind kind : CameraSegmentKind.values()) {
			var captured = presenter.captureSegmentViewParams(kind);
			assertTrue(captured.isPresent());
			var defaults = presenter.defaultSegmentParams(kind);
			if (kind != CameraSegmentKind.PATH) {
				assertFalse(defaults.isEmpty());
			}
		}

		CameraEventPropertiesPresenter noCam = new CameraEventPropertiesPresenter(null, new EventPropertiesCommitter(() -> {}));
		assertTrue(noCam.currentCameraView().isEmpty());
		assertTrue(noCam.captureSegmentViewParams(CameraSegmentKind.DOLLY).isEmpty());
	}
}
