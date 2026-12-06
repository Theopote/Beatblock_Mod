package com.beatblock.audio;

import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioLoaderTest {

	@TempDir
	Path temp;

	@Test
	void loadFromDecodedUsesInjectedContext() {
		Timeline timeline = Timeline.createDefault();
		MusicPlayer musicPlayer = new MusicPlayer();
		TimelineEditor editor = new TimelineEditor(timeline, musicPlayer);
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.musicPlayer(musicPlayer)
			.build();
		AudioLoader loader = new AudioLoader(() -> context);

		DecodedAudio audio = new DecodedAudio(new float[]{0.1f, -0.2f, 0.3f}, 44100, 3.0 / 44100.0);
		loader.loadFromDecoded(audio);

		assertTrue(loader.isLoaded("(decoded)"));
		assertEquals("(decoded)", timeline.getMetadata("audioPath"));
		assertEquals(3.0 / 44100.0, musicPlayer.getDurationSeconds(), 1e-6);
	}

	@Test
	void projectRollbackPreservesEmbeddedRequestIdentity() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path audio = Files.write(project.resolve("song.wav"), new byte[]{1, 2, 3});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> {
				decodes.incrementAndGet();
				AudioFormat format = new AudioFormat(44100.0f, 16, 1, true, false);
				return new PreparedAudio(path, new byte[]{0, 0}, format, 4.0, null);
			});
		MusicPlayer musicPlayer = new MusicPlayer(service, ignored -> {});
		Timeline timeline = Timeline.createDefault();
		TimelineEditor editor = new TimelineEditor(timeline, musicPlayer);
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(timeline)
			.timelineEditor(editor)
			.musicPlayer(musicPlayer)
			.build();
		AudioLoader loader = new AudioLoader(() -> context);

		assertTrue(musicPlayer.loadEmbeddedAudio("song.wav", project));
		workers.remove(0).run();
		assertEquals(1, decodes.get());
		musicPlayer.setCurrentTimeSeconds(1.5);
		musicPlayer.setMuted(true);

		AudioLoader.AudioSnapshot snapshot = loader.captureAudioState();
		assertNotNull(snapshot);
		assertEquals("song.wav", snapshot.requestRawPath());
		assertEquals(project, snapshot.requestProjectRoot());

		musicPlayer.clearAudio();
		assertNull(musicPlayer.getBoundRequestRawPath());

		assertTrue(loader.restoreAudioState(snapshot));
		assertEquals("song.wav", musicPlayer.getBoundRequestRawPath());
		assertEquals(project, musicPlayer.getBoundRequestProjectRoot());
		assertTrue(musicPlayer.isAudioReadyOrPending("song.wav", project));
		assertFalse(musicPlayer.isAudioReadyOrPending(audio.toString(), null),
			"embedded identity must not become an explicit import");
		assertEquals(1.5, musicPlayer.getCurrentTimeSeconds(), 1e-6);
		assertTrue(musicPlayer.isMuted());
		assertEquals(1, decodes.get(), "rollback must reuse prepared PCM");
	}

	@Test
	void projectRollbackDoesNotRequestDuplicateDecode() throws Exception {
		Path audio = Files.write(temp.resolve("roll.wav"), new byte[]{9});
		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			Runnable::run, Runnable::run, path -> {
				decodes.incrementAndGet();
				AudioFormat format = new AudioFormat(44100.0f, 16, 1, true, false);
				return new PreparedAudio(path, new byte[]{0, 0}, format, 2.0, null);
			});
		MusicPlayer musicPlayer = new MusicPlayer(service, ignored -> {});
		BeatBlockContext context = BeatBlockContext.builder()
			.timeline(Timeline.createDefault())
			.musicPlayer(musicPlayer)
			.build();
		AudioLoader loader = new AudioLoader(() -> context);

		assertTrue(musicPlayer.commitPreparedAudio(
			service.prepareBlocking(audio.toString(), null),
			audio.toString(),
			null
		));
		assertEquals(1, decodes.get());
		AudioLoader.AudioSnapshot snapshot = loader.captureAudioState();
		assertTrue(loader.restoreAudioState(snapshot));
		assertTrue(loader.restoreAudioState(snapshot));
		assertEquals(1, decodes.get());
		assertTrue(musicPlayer.isAudioReadyOrPending(audio.toString(), null));
	}
}
