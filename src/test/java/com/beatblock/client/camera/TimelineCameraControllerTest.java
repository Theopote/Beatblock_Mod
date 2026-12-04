package com.beatblock.client.camera;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineCameraControllerTest {

	private static final class FakeCameraSink implements TimelineCameraController.CameraTargetSink {
		boolean timelineOwner;
		TimelineCameraEvaluator.CameraSample lastSample;
		int lerpTicks;

		@Override
		public boolean isTimelineOwner() {
			return timelineOwner;
		}

		@Override
		public void takeTimelineOwnership() {
			timelineOwner = true;
		}

		@Override
		public void releaseTimelineOwnership() {
			timelineOwner = false;
		}

		@Override
		public void applyTimelineSample(TimelineCameraEvaluator.CameraSample sample) {
			lastSample = sample;
		}

		@Override
		public void tickPlayerLerp(float deltaSeconds) {
			lerpTicks++;
		}
	}

	private TimelineCameraController controller;
	private FakeCameraSink sink;
	private Timeline timeline;

	@BeforeEach
	void setUp() {
		controller = TimelineCameraController.getInstance();
		controller.resetForTests();
		sink = new FakeCameraSink();
		timeline = Timeline.createDefault();
		Track camTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip clip = new Clip("cam-1", 2.0, 6.0);
		clip.addEvent(new TimelineEvent("kf-1", 2.0, EventType.CAMERA_KEYFRAME, Map.of(
			"x", 10.0, "y", 70.0, "z", -5.0, "yawDeg", 45.0, "pitchDeg", -12.0
		)));
		camTrack.addClip(clip);
	}

	@AfterEach
	void tearDown() {
		controller.resetForTests();
	}

	@Test
	void takesOwnershipDuringActiveClipAndReleasesInGap() {
		controller.tickWithState(true, false, 3.0, timeline, sink, Vec3d.ZERO, 0f, 0f, 1f / 60f);
		assertTrue(sink.isTimelineOwner());
		assertNotNull(sink.lastSample);
		assertEquals(10.0, sink.lastSample.position().x, 1e-6);
		assertEquals(45.0f, sink.lastSample.yawDeg(), 1e-4f);

		controller.tickWithState(true, false, 8.0, timeline, sink, Vec3d.ZERO, 0f, 0f, 1f / 60f);
		assertFalse(sink.isTimelineOwner());
		assertEquals(1, sink.lerpTicks);
	}

	@Test
	void keyframePreviewTakesOwnershipForFiveFramesThenReleases() {
		var previewSample = new TimelineCameraEvaluator.CameraSample(new Vec3d(3, 68, 4), 90f, 5f);
		controller.previewKeyframeDirect(previewSample);

		for (int i = 0; i < 5; i++) {
			controller.tickWithState(false, false, 0.0, timeline, sink, Vec3d.ZERO, 0f, 0f, 1f / 60f);
			assertTrue(controller.isPreviewingKeyframe());
			assertTrue(sink.isTimelineOwner());
			assertEquals(3.0, sink.lastSample.position().x, 1e-6);
		}

		controller.tickWithState(false, false, 0.0, timeline, sink, Vec3d.ZERO, 0f, 0f, 1f / 60f);
		assertFalse(controller.isPreviewingKeyframe());
		assertFalse(sink.isTimelineOwner());
	}

	@Test
	void applyExportSampleManagesOwnershipCleanly() {
		var exportSample = new TimelineCameraEvaluator.CameraSample(new Vec3d(1, 65, 2), -30f, 0f);
		controller.applyExportSample(exportSample, sink);
		assertTrue(sink.isTimelineOwner());
		assertEquals(-30f, sink.lastSample.yawDeg(), 1e-4f);

		controller.applyExportSample(null, sink);
		assertFalse(sink.isTimelineOwner());
	}
}
