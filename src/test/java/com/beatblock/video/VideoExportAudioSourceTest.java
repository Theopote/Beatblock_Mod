package com.beatblock.video;

import com.beatblock.audio.MusicPlayer;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoExportAudioSourceTest {

	@TempDir
	Path tempDir;

	@Test
	void nullContextIsUnavailable() {
		assertFalse(VideoExportAudioSource.isAvailable(null));
		assertNull(VideoExportAudioSource.resolve(null));
		assertNull(VideoExportAudioSource.displayPath(null));
	}

	@Test
	void resolvesExistingTimelineAudioPath() throws Exception {
		Path audio = tempDir.resolve("song.mp3");
		Files.writeString(audio, "fake");
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", audio.toString());
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(new TimelineEditor(timeline, new MusicPlayer()))
			.build();

		assertTrue(VideoExportAudioSource.isAvailable(context));
		assertEquals(audio, VideoExportAudioSource.resolve(context));
		assertEquals(audio.toString(), VideoExportAudioSource.displayPath(context));
	}

	@Test
	void loadedMusicPlayerAudioTakesPrecedenceOverTimelineMetadata() throws Exception {
		Path playerAudio = tempDir.resolve("loaded.wav");
		Path metaAudio = tempDir.resolve("meta.mp3");
		Files.writeString(playerAudio, "wav");
		Files.writeString(metaAudio, "mp3");

		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", metaAudio.toString());
		MusicPlayer stubPlayer = new MusicPlayer() {
			@Override
			public synchronized String getLoadedAudioPath() {
				return playerAudio.toString();
			}
		};
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.musicPlayer(stubPlayer)
			.timelineEditor(new TimelineEditor(timeline, stubPlayer))
			.build();

		assertEquals(playerAudio, VideoExportAudioSource.resolve(context));
		assertEquals(playerAudio.toString(), VideoExportAudioSource.displayPath(context));
	}

	@Test
	void fallsBackToTimelineMetadataWhenPlayerPathIsMissing() throws Exception {
		Path metaAudio = tempDir.resolve("fallback.wav");
		Files.writeString(metaAudio, "wav");
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", metaAudio.toString());
		MusicPlayer stubPlayer = new MusicPlayer() {
			@Override
			public synchronized String getLoadedAudioPath() {
				return tempDir.resolve("deleted.wav").toString();
			}
		};
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.musicPlayer(stubPlayer)
			.timelineEditor(new TimelineEditor(timeline, stubPlayer))
			.build();

		assertEquals(metaAudio, VideoExportAudioSource.resolve(context));
		assertNotNull(VideoExportAudioSource.displayPath(context));
	}

	@Test
	void missingDirectoryOrInvalidPathIsUnavailable() {
		Timeline timeline = Timeline.createDefault();
		timeline.setMetadata("audioPath", tempDir.resolve("missing.mp3").toString());
		BeatBlockContext missingContext = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(new TimelineEditor(timeline, new MusicPlayer()))
			.build();

		assertFalse(VideoExportAudioSource.isAvailable(missingContext));
		assertNull(VideoExportAudioSource.resolve(missingContext));
		assertNull(VideoExportAudioSource.displayPath(missingContext));

		// Directories are not regular files
		timeline.setMetadata("audioPath", tempDir.toString());
		assertNull(VideoExportAudioSource.resolve(missingContext));

		// Invalid path characters must fail safely without throwing
		timeline.setMetadata("audioPath", "bad\u0000path.wav");
		assertNull(VideoExportAudioSource.resolve(missingContext));
	}
}
