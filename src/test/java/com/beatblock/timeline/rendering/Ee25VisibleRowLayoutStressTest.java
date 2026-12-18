package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.5: visible row + interactive slot build at max dynamic cap stays consistent. */
class Ee25VisibleRowLayoutStressTest {

	@Test
	void sixtyFourDynamicsProduce64InteractiveSlots() {
		Timeline timeline = Timeline.createDefault();
		for (int i = 0; i < DynamicAnimationTrackSupport.MAX_TRACKS; i++) {
			timeline.addTrack(new Track(
				DynamicAnimationTrackSupport.nextTrackId(),
				"D " + i,
				TrackType.ANIMATION));
		}
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		assertEquals(64, dynamic.size());

		TimelineTrackListState state = new TimelineTrackListState();
		state.beginDocumentFrame(timeline, dynamic);
		var model = TimelineVisibleRowBuilder.build(
			timeline,
			state,
			TrackRegistry.buildAudioSubTracks(timeline),
			TrackRegistry.buildBlockAnimationControlTracks(timeline),
			dynamic,
			TrackRegistry.buildBuildLayerTracks(timeline));

		TimelineLayout layout = new TimelineLayout();
		layout.applyVisibleRowGeometry(model);
		layout.contentTop = 0f;

		long dynSlots = TimelineInteractiveTrackSlots.buildForLayout(timeline, layout).stream()
			.filter(s -> s.trackId() != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(s.trackId()))
			.count();
		assertEquals(64, dynSlots);
		assertTrue(model.totalHeightPx() > 0f);
	}
}