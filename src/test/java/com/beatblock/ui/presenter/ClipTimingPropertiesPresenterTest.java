package com.beatblock.ui.presenter;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.editing.TimelineDocumentChangeNotifier;
import com.beatblock.ui.presenter.EventPropertiesPresenter.ApplyResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClipTimingPropertiesPresenterTest {

	private Timeline timeline;
	private TimelineEditor editor;
	private Track audioTrack;
	private Clip audioClip;
	private EventPropertiesRef clipRef;
	private AtomicInteger edits;
	private TimelineDocumentChangeNotifier.Listener editListener;
	private ClipTimingPropertiesPresenter presenter;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		editor = new TimelineEditor(timeline);
		audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		audioClip = new Clip("ac1", 1.0, 5.0);
		audioTrack.addClip(audioClip);
		timeline.setMetadata("clipLabel_ac1", "Intro");
		timeline.setMetadata("clipAudioPath_ac1", "/tmp/song.wav");
		clipRef = new EventPropertiesRef(audioTrack, audioClip, null);
		edits = new AtomicInteger();
		editListener = edits::incrementAndGet;
		TimelineDocumentChangeNotifier.addListener(editListener);
		presenter = new ClipTimingPropertiesPresenter(new EventPropertiesCommitter(null));
	}

	@AfterEach
	void tearDown() {
		TimelineDocumentChangeNotifier.removeListener(editListener);
	}

	@Test
	void buildSnapshotsReadClipMetadataAndTiming() {
		var audioSnap = presenter.buildAudioClipFormSnapshot(clipRef, timeline);
		assertEquals("Intro", audioSnap.label());
		assertEquals("/tmp/song.wav", audioSnap.path());
		assertFalse(audioSnap.start().isBlank());
		assertFalse(audioSnap.end().isBlank());

		var timingSnap = presenter.buildClipTimingFormSnapshot(clipRef);
		assertFalse(timingSnap.start().isBlank());
		assertFalse(timingSnap.end().isBlank());

		var empty = presenter.buildAudioClipFormSnapshot(null, timeline);
		assertEquals("", empty.label());
	}

	@Test
	void buildBuildLayerClipSummaryHandlesNullLayerManager() {
		var summary = presenter.buildBuildLayerClipSummary(clipRef, null);
		assertFalse(summary.trackLabel().isBlank());
		assertNull(summary.layerName());
		assertEquals(0, summary.eventCount());
	}

	@Test
	void applyAudioClipPropertiesUpdatesTimingAndLabelWithUndo() {
		CommandManager commands = editor.getCommandManager();
		ApplyResult res = presenter.applyAudioClipProperties(clipRef, timeline, commands, 2.0, 8.0, " Chorus ");
		assertInstanceOf(ApplyResult.Ok.class, res);
		assertEquals(1, edits.get());
		assertEquals(2.0, audioClip.getStartTimeSeconds(), 1e-9);
		assertEquals(8.0, audioClip.getEndTimeSeconds(), 1e-9);
		assertEquals("Chorus", timeline.getMetadata().get("clipLabel_ac1"));

		commands.undo();
		assertEquals(1.0, audioClip.getStartTimeSeconds(), 1e-9);
		assertEquals("Intro", timeline.getMetadata().get("clipLabel_ac1"));
	}

	@Test
	void applyClipTimingRejectsNullCommandManagerAndInvalidRange() {
		assertInstanceOf(ApplyResult.Err.class,
			presenter.applyClipTiming(clipRef, timeline, null, 2.0, 4.0, null));
		assertInstanceOf(ApplyResult.Err.class,
			presenter.applyClipTiming(null, timeline, editor.getCommandManager(), 2.0, 4.0, null));
		assertInstanceOf(ApplyResult.Err.class,
			presenter.applyClipTiming(clipRef, timeline, editor.getCommandManager(), 5.0, 2.0, null));
	}

	@Test
	void isTrackLockedReflectsTrackListState() {
		assertFalse(presenter.isTrackLocked(timeline, editor, Timeline.TRACK_ID_AUDIO));
		assertFalse(presenter.isTrackLocked(timeline, null, Timeline.TRACK_ID_AUDIO));
		editor.getTrackListState().setLocked(0, true);
		assertTrue(presenter.isTrackLocked(timeline, editor, Timeline.TRACK_ID_AUDIO));
	}
}
