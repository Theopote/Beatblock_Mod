package com.beatblock.audio;

import com.beatblock.audio.assets.AudioAsset;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BB-388: short audio replacing a long authored project must not truncate the timeline.
 */
class Bb388AudioImportIntegrityTest {

	@Test
	void authoredProjectDurationIsNotShrunkByShorterMedia() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"auto-1", 50.0, 1.0, "Pulse", "target", 0.5f, Map.of()));

		AudioLoader.applyImportDurationPolicy(timeline, 20.0);
		assertEquals(60.0, timeline.getDurationSeconds(), 1e-6);
	}

	@Test
	void emptyProjectAdoptsMediaDuration() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(5.0);
		AudioLoader.applyImportDurationPolicy(timeline, 20.0);
		assertEquals(20.0, timeline.getDurationSeconds(), 1e-6);
	}

	@Test
	void legacyRootClipUsesMediaLengthNotProjectLength() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		timeline.setMetadata("audioPath", "song.wav");
		AudioAsset asset = new AudioAsset((Path) null);
		asset.setDurationSeconds(20.0);

		Clip root = TimelineAudioBindingSupport.ensureLegacyRootAudioClip(
			timeline, asset, "song.wav", false, 20.0);
		assertTrue(root != null);
		assertEquals(20.0, root.getDurationSeconds(), 1e-6);
		assertEquals(60.0, timeline.getDurationSeconds(), 1e-6);
	}

	@Test
	void loadRespectsAuthoredDurationViaContext() {
		Timeline timeline = Timeline.createDefault();
		timeline.setDurationSeconds(60.0);
		timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
			"auto-1", 55.0, 1.0, "Pulse", "t", 0.4f, Map.of()));
		MusicPlayer musicPlayer = new MusicPlayer();
		TimelineEditor editor = new TimelineEditor(timeline, musicPlayer);
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.musicPlayer(musicPlayer)
			.build();
		AudioLoader loader = new AudioLoader(() -> context);
		DecodedAudio audio = new DecodedAudio(new float[44100 * 2], 44100, 2.0);
		loader.loadFromDecoded(audio);
		assertEquals(60.0, timeline.getDurationSeconds(), 1e-6);
	}
}
