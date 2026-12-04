package com.beatblock.ui.properties.adapters;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.ui.presenter.EventPropertiesRef;
import com.beatblock.ui.properties.TimelinePropertyContext;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraPropertyAdapterTest {

	@Test
	void supportsCameraClipSegmentAndKeyframeOnly() {
		CameraPropertyAdapter adapter = new CameraPropertyAdapter();
		assertEquals(TimelinePropertyContext.class, adapter.getTargetType());
		assertEquals(90, adapter.getPriority());
		assertEquals("beatblock.camera.title", adapter.getTitleKey());

		Timeline timeline = Timeline.createDefault();
		Track camTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		Clip clip = new Clip("c1", 0.0, 2.0);
		TimelineEvent seg = new TimelineEvent("s1", 0.0, EventType.CAMERA_SEGMENT, Map.of());
		TimelineEvent kf = new TimelineEvent("k1", 1.0, EventType.CAMERA_KEYFRAME, Map.of());

		assertTrue(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(camTrack, clip, null), timeline, null, null, null)));
		assertTrue(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(camTrack, clip, seg), timeline, null, null, null)));
		assertTrue(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(camTrack, clip, kf), timeline, null, null, null)));
		assertFalse(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(audioTrack, clip, null), timeline, null, null, null)));
		assertFalse(adapter.supports(null));
	}
}
