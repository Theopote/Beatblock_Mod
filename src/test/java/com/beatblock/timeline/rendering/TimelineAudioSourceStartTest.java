package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.ApplyClipDragCommand;
import com.beatblock.timeline.command.SplitClipCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineAudioSourceStartTest {

	@Test
	void splitAdvancesRightClipSourceStart() {
		Timeline timeline = Timeline.createDefault();
		Clip left = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 1.0, 9.0);
		timeline.setMetadata("clipAudioPath_" + left.getId(), "song.wav");
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, left.getId(), 2.0);

		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_AUDIO, left.getId(), 4.0, new SelectionState());
		split.execute();
		assertTrue(split.wasApplied());

		assertEquals(2.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, left.getId()), 1e-9);
		assertEquals(5.0,
			TimelineAudioBindingSupport.getSourceStartSeconds(timeline, split.rightClipId()), 1e-9);
	}

	@Test
	void leftEdgeTrimIncreasesSourceStartWhileMoveDoesNot() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 10.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 1.0);

		ClipDragStateSnapshot before = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), Map.of());
		clip.setStartTimeSeconds(2.0);
		clip.setEndTimeSeconds(10.0);
		ClipDragStateSnapshot afterTrim = before.captureCurrent(timeline);
		new ApplyClipDragCommand(timeline, before, afterTrim).execute();
		assertEquals(3.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);

		ClipDragStateSnapshot beforeMove = afterTrim;
		clip.setStartTimeSeconds(5.0);
		clip.setEndTimeSeconds(13.0);
		ClipDragStateSnapshot afterMove = beforeMove.captureCurrent(timeline);
		new ApplyClipDragCommand(timeline, beforeMove, afterMove).execute();
		assertEquals(3.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);
	}

	@Test
	void timelineToSourceSecondsMapsThroughSourceStart() {
		Clip clip = new Clip("c", 2.0, 8.0);
		assertEquals(3.5, TimelineAudioBindingSupport.timelineToSourceSeconds(clip, 4.0, 1.5), 1e-9);
	}

	@Test
	void copyClipAudioMetadataIncludesSourceStart() {
		Timeline timeline = Timeline.createDefault();
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, "from", 4.25);
		TimelineAudioBindingSupport.copyClipAudioMetadata(timeline, "from", "to");
		assertEquals(4.25, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, "to"), 1e-9);
	}
}
