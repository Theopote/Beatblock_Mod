package com.beatblock.ui.properties;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.ui.presenter.EventPropertiesRef;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelinePropertyKindsTest {

	@Test
	void classifiesAnimationGlobalCameraAudioAndBuildLayerRefsAccurately() {
		Timeline timeline = Timeline.createDefault();
		Track animTrack = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		Track globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		Track cameraTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		Track layerTrack = new Track("build_layer_main", "Main Layer", TrackType.ANIMATION);

		Clip clip = new Clip("c1", 0.0, 4.0);
		TimelineEvent animEvent = new TimelineEvent("a1", 1.0, EventType.ANIMATION, Map.of());
		TimelineEvent globalEvent = new TimelineEvent("g1", 1.0, EventType.GLOBAL, Map.of());
		TimelineEvent camSegEvent = new TimelineEvent("cs1", 1.0, EventType.CAMERA_SEGMENT, Map.of());
		TimelineEvent camKfEvent = new TimelineEvent("ck1", 1.5, EventType.CAMERA_KEYFRAME, Map.of());

		assertTrue(TimelinePropertyKinds.isAnimationRef(new EventPropertiesRef(animTrack, clip, animEvent)));
		assertFalse(TimelinePropertyKinds.isAnimationRef(new EventPropertiesRef(animTrack, clip, null)));

		assertTrue(TimelinePropertyKinds.isGlobalRef(new EventPropertiesRef(globalTrack, clip, globalEvent)));
		assertTrue(TimelinePropertyKinds.isGlobalTrack(globalTrack));

		assertTrue(TimelinePropertyKinds.isCameraRef(new EventPropertiesRef(cameraTrack, clip, null)));
		assertTrue(TimelinePropertyKinds.isCameraRef(new EventPropertiesRef(cameraTrack, clip, camSegEvent)));
		assertTrue(TimelinePropertyKinds.isCameraRef(new EventPropertiesRef(cameraTrack, clip, camKfEvent)));
		assertTrue(TimelinePropertyKinds.isCameraTrack(cameraTrack));

		assertTrue(TimelinePropertyKinds.isAudioClipRef(new EventPropertiesRef(audioTrack, clip, null)));
		assertFalse(TimelinePropertyKinds.isAudioClipRef(new EventPropertiesRef(audioTrack, clip, animEvent)));
		assertTrue(TimelinePropertyKinds.isAudioTrack(audioTrack));

		assertTrue(TimelinePropertyKinds.isBuildLayerClipRef(new EventPropertiesRef(layerTrack, clip, null)));
		assertFalse(TimelinePropertyKinds.isBuildLayerClipRef(null));
	}
}
