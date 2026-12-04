package com.beatblock.ui.properties;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.Track;
import com.beatblock.ui.presenter.EventPropertiesRef;
import com.beatblock.ui.properties.adapters.AnimationEventPropertyAdapter;
import com.beatblock.ui.properties.adapters.AudioClipPropertyAdapter;
import com.beatblock.ui.properties.adapters.CameraPropertyAdapter;
import com.beatblock.ui.properties.adapters.GlobalEventPropertyAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PropertyAdapterBootstrapTest {

	@BeforeEach
	void setUp() {
		PropertyAdapterBootstrap.resetForTests();
	}

	@AfterEach
	void tearDown() {
		PropertyAdapterBootstrap.resetForTests();
	}

	@Test
	void initializeRegistersAllBuiltInAdaptersIdempotently() {
		PropertyAdapterBootstrap.initialize();
		PropertyAdapterBootstrap.initialize();

		Timeline timeline = Timeline.createDefault();
		Clip clip = new Clip("c1", 0.0, 2.0);

		Track animTrack = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		TimelineEvent anim = new TimelineEvent("a1", 0.5, EventType.ANIMATION, Map.of());
		var animCtx = new TimelinePropertyContext(new EventPropertiesRef(animTrack, clip, anim), timeline, null, null, null);
		assertInstanceOf(AnimationEventPropertyAdapter.class, PropertyAdapterRegistry.getAdapterFor(animCtx));

		Track camTrack = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		var camCtx = new TimelinePropertyContext(new EventPropertiesRef(camTrack, clip, null), timeline, null, null, null);
		assertInstanceOf(CameraPropertyAdapter.class, PropertyAdapterRegistry.getAdapterFor(camCtx));

		Track globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		TimelineEvent global = new TimelineEvent("g1", 0.5, EventType.GLOBAL, Map.of());
		var globalCtx = new TimelinePropertyContext(new EventPropertiesRef(globalTrack, clip, global), timeline, null, null, null);
		assertInstanceOf(GlobalEventPropertyAdapter.class, PropertyAdapterRegistry.getAdapterFor(globalCtx));

		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var audioCtx = new TimelinePropertyContext(new EventPropertiesRef(audioTrack, clip, null), timeline, null, null, null);
		assertInstanceOf(AudioClipPropertyAdapter.class, PropertyAdapterRegistry.getAdapterFor(audioCtx));

		assertTrue(PropertyAdapterRegistry.registeredAdapters().size() >= 5);
	}
}
