package com.beatblock.timeline.rendering;

import com.beatblock.BeatBlock;
import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.audio.assets.AudioAssetManager;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.command.ApplyClipDragCommand;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.SplitClipCommand;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.editing.ClipDragStateSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineAudioSourceStartTest {

	@TempDir
	Path temp;

	@BeforeEach
	void setUp() {
		AudioAssetManager.getInstance().bindContext(() -> BeatBlockContext.builder().build());
	}

	@AfterEach
	void tearDown() {
		AudioAssetManager manager = AudioAssetManager.getInstance();
		for (AudioAsset asset : java.util.List.copyOf(manager.getAssets())) {
			manager.remove(asset.getId());
		}
		manager.bindContext(BeatBlock::getContext);
	}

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

	@Test
	void undoRedoRestoresExactAudioSourceRange() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 8.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 2.0);

		ClipDragStateSnapshot before = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), Map.of());
		clip.setStartTimeSeconds(1.0);
		clip.setEndTimeSeconds(8.0);
		ClipDragStateSnapshot after = before.captureCurrent(timeline);

		CommandManager commands = new CommandManager();
		commands.execute(new ApplyClipDragCommand(timeline, before, after));
		assertEquals(3.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);

		commands.undo();
		assertEquals(2.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);
		assertEquals(0.0, clip.getStartTimeSeconds(), 1e-9);

		commands.redo();
		assertEquals(3.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);
		assertEquals(1.0, clip.getStartTimeSeconds(), 1e-9);
	}

	@Test
	void audioTrimCannotExtendBeyondSourceBounds() throws Exception {
		Path audio = Files.write(temp.resolve("bounds.wav"), new byte[]{1, 2, 3});
		AudioAsset asset = AudioAssetManager.getInstance().addFromPath(audio.toString());
		asset.setDurationSeconds(10.0);

		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 4.0);
		TimelineAudioBindingSupport.bindClipAudio(timeline, clip.getId(), asset, audio.toString(), true);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 7.0);

		double[] clamped = TimelineAudioBindingSupport.clampAudioClipTiming(
			0.0, 4.0,
			0.0, 8.0,
			7.0,
			asset.getDurationSeconds()
		);
		assertEquals(0.0, clamped[0], 1e-9);
		assertEquals(3.0, clamped[1], 1e-9);
		assertEquals(7.0, clamped[2], 1e-9);

		double[] leftExpand = TimelineAudioBindingSupport.clampAudioClipTiming(
			0.0, 4.0,
			-2.0, 4.0,
			7.0,
			asset.getDurationSeconds()
		);
		assertTrue(leftExpand[2] >= 0.0);
		assertTrue(leftExpand[2] + (leftExpand[1] - leftExpand[0]) <= asset.getDurationSeconds() + 1e-9);
	}

	@Test
	void movingAudioClipPreservesSourceRange() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 1.0, 5.0);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 2.5);

		ClipDragStateSnapshot before = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), Map.of());
		clip.setStartTimeSeconds(4.0);
		clip.setEndTimeSeconds(8.0);
		ClipDragStateSnapshot after = before.captureCurrent(timeline);
		new ApplyClipDragCommand(timeline, before, after).execute();

		assertEquals(2.5, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);
	}

	@Test
	void splittingNonAudioClipDoesNotCreateAudioMetadata() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_ANIMATION_AUTO, 0.0, 10.0);

		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_AUTO, clip.getId(), 4.0, new SelectionState());
		split.execute();
		assertTrue(split.wasApplied());
		String rightId = split.rightClipId();
		assertNull(timeline.getMetadata(TimelineAudioBindingSupport.CLIP_AUDIO_SOURCE_START_PREFIX + rightId));
		assertNull(timeline.getMetadata("clipAudioPath_" + rightId));
		assertEquals(0.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, rightId), 1e-9);
	}

	@Test
	void sourceToTimelineSecondsIsInverseOfTimelineToSource() {
		Clip clip = new Clip("c", 2.0, 10.0);
		double sourceStart = 1.5;
		double timelineTime = 5.0;
		double source = TimelineAudioBindingSupport.timelineToSourceSeconds(clip, timelineTime, sourceStart);
		assertEquals(timelineTime,
			TimelineAudioBindingSupport.sourceToTimelineSeconds(clip, source, sourceStart), 1e-9);
	}
}
