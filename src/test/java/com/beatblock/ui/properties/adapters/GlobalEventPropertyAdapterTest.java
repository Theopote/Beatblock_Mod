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

class GlobalEventPropertyAdapterTest {

	@Test
	void supportsOnlyGlobalEventRefs() {
		GlobalEventPropertyAdapter adapter = new GlobalEventPropertyAdapter();
		assertEquals(TimelinePropertyContext.class, adapter.getTargetType());
		assertEquals(80, adapter.getPriority());
		assertEquals("beatblock.global.title", adapter.getTitleKey());

		Timeline timeline = Timeline.createDefault();
		Track globalTrack = timeline.getTrack(Timeline.TRACK_ID_GLOBAL);
		Clip clip = new Clip("c1", 0.0, 2.0);
		TimelineEvent global = new TimelineEvent("g1", 0.5, EventType.GLOBAL, Map.of());

		assertTrue(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(globalTrack, clip, global), timeline, null, null, null)));
		assertFalse(adapter.supports(new TimelinePropertyContext(new EventPropertiesRef(globalTrack, clip, null), timeline, null, null, null)));
		assertFalse(adapter.supports(new Object()));
	}
}
