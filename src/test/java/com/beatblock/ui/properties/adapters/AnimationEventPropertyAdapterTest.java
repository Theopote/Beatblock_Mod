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

class AnimationEventPropertyAdapterTest {

	@Test
	void supportsOnlyAnimationRefsAndReportsMetadata() {
		AnimationEventPropertyAdapter adapter = new AnimationEventPropertyAdapter();
		assertEquals(TimelinePropertyContext.class, adapter.getTargetType());
		assertEquals(100, adapter.getPriority());
		assertEquals("beatblock.event.title", adapter.getTitleKey());

		Timeline timeline = Timeline.createDefault();
		Track animTrack = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		Clip clip = new Clip("c1", 0.0, 2.0);
		TimelineEvent anim = new TimelineEvent("e1", 0.5, EventType.ANIMATION, Map.of());
		TimelineEvent global = new TimelineEvent("g1", 0.5, EventType.GLOBAL, Map.of());

		assertTrue(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(animTrack, clip, anim), timeline, null, null, null)));
		assertFalse(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(animTrack, clip, global), timeline, null, null, null)));
		assertFalse(adapter.supports("not-a-context"));
	}
}
