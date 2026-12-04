package com.beatblock.ui.properties.adapters;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.ui.presenter.EventPropertiesRef;
import com.beatblock.ui.properties.TimelinePropertyContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClipPropertyAdaptersTest {

	@Test
	void audioAndBuildLayerClipAdaptersMatchTheirRespectiveTracks() {
		AudioClipPropertyAdapter audioAdapter = new AudioClipPropertyAdapter();
		BuildLayerClipPropertyAdapter layerAdapter = new BuildLayerClipPropertyAdapter();

		assertEquals(TimelinePropertyContext.class, audioAdapter.getTargetType());
		assertEquals(TimelinePropertyContext.class, layerAdapter.getTargetType());

		Timeline timeline = Timeline.createDefault();
		Track audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		Track layerTrack = new Track("build_layer_hero", "Hero", TrackType.ANIMATION);
		Clip clip = new Clip("c1", 0.0, 4.0);

		TimelinePropertyContext audioCtx = new TimelinePropertyContext(new EventPropertiesRef(audioTrack, clip, null), timeline, null, null, null);
		TimelinePropertyContext layerCtx = new TimelinePropertyContext(new EventPropertiesRef(layerTrack, clip, null), timeline, null, null, null);

		assertTrue(audioAdapter.supports(audioCtx));
		assertFalse(audioAdapter.supports(layerCtx));
		assertTrue(layerAdapter.supports(layerCtx));
		assertFalse(layerAdapter.supports(audioCtx));
	}
}
