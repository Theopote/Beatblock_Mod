package com.beatblock.audio;

import com.beatblock.ui.i18n.BBTexts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MusicPlayerTest {

	@TempDir
	Path temp;

	@Test
	void loadAudioRejectsBlankPath() {
		MusicPlayer player = new MusicPlayer();

		assertFalse(player.loadAudio(null));
		assertFalse(player.loadAudio("  "));
		assertEquals(BBTexts.get("beatblock.audio.player.error.missing_path"), player.getLastLoadError());
		assertNull(player.getLoadedAudioPath());
	}

	@Test
	void embeddedAudioRequiresProjectRoot() {
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> {});

		assertFalse(player.loadEmbeddedAudio("audio.wav", null));
		assertEquals(BBTexts.get("beatblock.audio.player.error.project_dir_unavailable"), player.getLastLoadError());
		assertTrue(workers.isEmpty());
		assertNull(player.getLoadedAudioPath());
	}

	@Test
	void staleAsyncCompletionCannotReplaceNewerRequest() throws Exception {
		Path first = Files.write(temp.resolve("first.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("second.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		List<Path> installed = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> installed.add(audio.path()));

		assertTrue(player.loadAudio(first.toString()));
		assertTrue(player.loadAudio(second.toString()));
		workers.remove(0).run();
		assertTrue(installed.isEmpty());
		assertTrue(player.isLoading());
		workers.remove(0).run();

		assertEquals(1, installed.size());
		assertTrue(AudioPathPolicy.sameFile(second, installed.getFirst()));
		assertTrue(AudioPathPolicy.sameFile(second, Path.of(player.getLoadedAudioPath())));
	}

	@Test
	void failedPreparationPreservesCurrentlyInstalledAudio() throws Exception {
		Path first = Files.write(temp.resolve("first.wav"), new byte[]{1});
		Path broken = Files.write(temp.resolve("broken.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger installs = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> {
				if (AudioPathPolicy.sameFile(path, broken)) throw new IOException("decode failed");
				return prepared(path);
			});
		MusicPlayer player = new MusicPlayer(service, audio -> installs.incrementAndGet());

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		PreparedAudio current = player.getPreparedAudio();
		assertTrue(player.loadAudio(broken.toString()));
		workers.remove(0).run();

		assertEquals(1, installs.get());
		assertTrue(AudioPathPolicy.sameFile(first, Path.of(player.getLoadedAudioPath())));
		assertEquals(current, player.getPreparedAudio());
		assertEquals("decode failed", player.getLastLoadError());
	}

	@Test
	void playAndSeekQueueWorkWithoutDecodingOnCallerThread() throws Exception {
		Path audio = Files.write(temp.resolve("audio.wav"), new byte[]{1});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> {
				decodes.incrementAndGet();
				return prepared(path);
			});
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadEmbeddedAudio("audio.wav", temp));
		player.setDurationSeconds(10.0);
		player.setCurrentTimeSeconds(4.0);
		player.play();

		assertEquals(0, decodes.get());
		assertEquals(1, workers.size());
		assertTrue(player.isLoading());
		workers.remove(0).run();
		assertEquals(1, decodes.get());
		assertEquals(4.0, player.getCurrentTimeSeconds(), 1e-6);
		assertTrue(player.isPlaying());
	}

	@Test
	void backendInstallFailurePreservesPreparedAudio() throws Exception {
		Path first = Files.write(temp.resolve("first.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("second.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger installs = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> {
			if (installs.incrementAndGet() > 1) throw new IllegalStateException("backend failed");
		});

		player.loadAudio(first.toString());
		workers.remove(0).run();
		PreparedAudio current = player.getPreparedAudio();
		player.loadAudio(second.toString());
		workers.remove(0).run();

		assertEquals(current, player.getPreparedAudio());
		assertTrue(AudioPathPolicy.sameFile(first, Path.of(player.getLoadedAudioPath())));
		assertTrue(player.getLastLoadError().contains("backend failed"));
	}

		private static PreparedAudio prepared(Path path) {
			return prepared(path, 10.0);
		}

		private static PreparedAudio prepared(Path path, double durationSeconds) {
			AudioFormat format = new AudioFormat(44100.0f, 16, 1, true, false);
			return new PreparedAudio(path, new byte[]{0, 0}, format, durationSeconds, null);
		}

	@Test
	void tickAdvancesTimeWhenNoBackendLoaded() {
		MusicPlayer player = new MusicPlayer();
		player.setDurationSeconds(10);
		player.play();

		player.tick(1.5);

		assertEquals(1.5, player.getCurrentTimeSeconds(), 1e-6);
	}

	@Test
	void muteFlagIsTracked() {
		MusicPlayer player = new MusicPlayer();
		assertFalse(player.isMuted());
		player.setMuted(true);
		assertTrue(player.isMuted());
	}

	@Test
	void playbackSpeedClampsAndScalesFallbackClock() {
		MusicPlayer player = new MusicPlayer();
		player.setDurationSeconds(20.0);
		player.setPlaybackSpeed(0.5);
		assertEquals(0.5, player.getPlaybackSpeed(), 1e-6);
		player.play();
		player.tick(2.0);
		assertEquals(1.0, player.getCurrentTimeSeconds(), 1e-6);

		player.setPlaybackSpeed(2.0);
		assertEquals(2.0, player.getPlaybackSpeed(), 1e-6);
		player.tick(2.0);
		assertEquals(5.0, player.getCurrentTimeSeconds(), 1e-6);

		player.setPlaybackSpeed(10.0);
		assertEquals(4.0, player.getPlaybackSpeed(), 1e-6);
		player.setPlaybackSpeed(0.01);
		assertEquals(0.25, player.getPlaybackSpeed(), 1e-6);
	}

	@Test
	void preparedAudioCommitDoesNotProbeFilesystemOnPlaybackTick() throws Exception {
		Path audio = Files.write(temp.resolve("committed.wav"), new byte[]{1});
		AudioPreparationService service = new AudioPreparationService(
			Runnable::run, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.commitPreparedAudio(prepared(audio), audio.toString(), null));
		assertEquals(audio.toString(), player.getBoundRequestRawPath());
		assertNull(player.getBoundRequestProjectRoot());
		for (int i = 0; i < 20; i++) {
			assertTrue(player.isAudioReadyOrPending(audio.toString(), null));
			player.tick(0.01);
		}
		assertTrue(player.isAudioReadyOrPending(audio.toString(), null));
	}

	@Test
	void returnToLoadedAudioCancelsPendingReplacement() throws Exception {
		Path first = Files.write(temp.resolve("a.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("b.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger installs = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> installs.incrementAndGet());

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		PreparedAudio installed = player.getPreparedAudio();
		assertEquals(1, installs.get());

		assertTrue(player.loadAudio(second.toString()));
		assertTrue(player.isLoading());
		assertEquals(1, workers.size());

		assertTrue(player.loadAudio(first.toString()));
		assertFalse(player.isLoading(), "returning to installed A must cancel pending B");
		assertTrue(player.isAudioReadyOrPending(first.toString(), null));

		workers.remove(0).run(); // stale B callback
		assertEquals(1, installs.get());
		assertEquals(installed, player.getPreparedAudio());
		assertTrue(AudioPathPolicy.sameFile(first, Path.of(player.getLoadedAudioPath())));
	}

	@Test
	void stalePendingReplacementCannotOverrideLatestSelection() throws Exception {
		Path first = Files.write(temp.resolve("sel-a.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("sel-b.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		List<Path> installed = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> installed.add(audio.path()));

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		assertTrue(player.loadAudio(second.toString()));
		assertTrue(player.loadAudio(first.toString()));
		assertFalse(player.isLoading());
		workers.forEach(Runnable::run);
		assertEquals(1, installed.size());
		assertTrue(AudioPathPolicy.sameFile(first, installed.getFirst()));
	}

	@Test
	void pendingAudioSeekIsNotOverwrittenByOldBackend() throws Exception {
		Path first = Files.write(temp.resolve("seek-a.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("seek-b.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		player.setCurrentTimeSeconds(1.0);
		player.play();
		player.tick(2.0);

		assertTrue(player.loadAudio(second.toString()));
		assertTrue(player.isLoading());
		player.setCurrentTimeSeconds(7.0);
		player.play();
		for (int i = 0; i < 10; i++) {
			player.tick(0.5);
		}
		workers.remove(0).run();
		assertFalse(player.isLoading());
		assertEquals(7.0, player.getCurrentTimeSeconds(), 1e-6);
	}

	@Test
	void staleAudioCompletionCannotOverrideLatestRequest() throws Exception {
		Path first = Files.write(temp.resolve("stale-a.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("stale-b.wav"), new byte[]{2});
		Path third = Files.write(temp.resolve("stale-c.wav"), new byte[]{3});
		List<Runnable> workers = new ArrayList<>();
		List<Path> installed = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> installed.add(audio.path()));

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		assertEquals(1, installed.size());

		assertTrue(player.loadAudio(second.toString()));
		Runnable staleB = workers.remove(0);
		assertTrue(player.loadAudio(third.toString()));
		assertEquals(1, workers.size());
		staleB.run();
		assertEquals(1, installed.size(), "stale B must not install over pending C");
		workers.remove(0).run();
		assertEquals(2, installed.size());
		assertTrue(AudioPathPolicy.sameFile(third, installed.get(1)));
	}

	@Test
	void sameFileAliasDoesNotTriggerDuplicateDecode() throws Exception {
		Path audio = Files.write(temp.resolve("alias.wav"), new byte[]{1});
		AtomicInteger decodes = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			Runnable::run,
			Runnable::run,
			path -> {
				decodes.incrementAndGet();
				return prepared(path);
			},
			true,
			8,
			1024L * 1024L,
			true
		);

		assertNotNull(service.prepareBlocking(audio.toString(), null));
		assertEquals(1, decodes.get());
		Path real = audio.toRealPath();
		assertNotNull(service.prepareBlocking(real.toUri().toString(), null));
		assertEquals(1, decodes.get(), "same real file must hit PCM cache");
	}

	@Test
	void pendingRequestsWithDifferentAccessPoliciesAreNotMerged() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path audio = Files.write(project.resolve("song.wav"), new byte[]{1});
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadAudio(audio.toString()));
		assertEquals(1, workers.size());
		assertTrue(player.isLoading());
		assertTrue(player.isAudioReadyOrPending(audio.toString(), null));

		assertTrue(player.loadEmbeddedAudio("song.wav", project));
		assertEquals(2, workers.size(), "import and embedded must not share pending identity");
		assertFalse(player.isAudioReadyOrPending(audio.toString(), null));
		assertTrue(player.isAudioReadyOrPending("song.wav", project));
	}

	@Test
	void explicitImportCannotAuthorizeEscapingEmbeddedAlias() throws Exception {
		Path project = Files.createDirectory(temp.resolve("project"));
		Path external = Files.write(temp.resolve("external.wav"), new byte[]{1});
		Path link = project.resolve("linked.wav");
		try {
			Files.createSymbolicLink(link, external);
		} catch (UnsupportedOperationException | IOException | SecurityException ex) {
			org.junit.jupiter.api.Assumptions.assumeTrue(false, "symbolic links unavailable: " + ex.getMessage());
			return;
		}

		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadAudio(external.toString()));
		workers.remove(0).run();
		assertTrue(player.isAudioReadyOrPending(external.toString(), null));
		assertFalse(player.isAudioReadyOrPending("linked.wav", project));

		assertTrue(player.loadEmbeddedAudio("linked.wav", project));
		workers.remove(0).run();
		assertTrue(player.getLastLoadError() != null && !player.getLastLoadError().isBlank());
		assertTrue(player.isAudioReadyOrPending(external.toString(), null));
		assertFalse(player.isAudioReadyOrPending("linked.wav", project));
	}

	@Test
	void pauseDuringPendingAudioLoadPreventsAutoplay() throws Exception {
		Path first = Files.write(temp.resolve("pause-a.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("pause-b.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		assertTrue(player.loadAudio(second.toString()));
		assertTrue(player.isLoading());
		player.play(); // playWhenReady on pending
		assertFalse(player.isPlaying());
		player.pause(); // BB-153: must clear playWhenReady
		workers.remove(0).run();
		assertFalse(player.isLoading());
		assertFalse(player.isPlaying(), "paused pending load must not autoplay on complete");
	}

	@Test
	void restoreDuringPendingAudioLoadPreventsAutoplay() throws Exception {
		Path first = Files.write(temp.resolve("restore-a.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("restore-b.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		assertTrue(player.loadAudio(second.toString()));
		player.play();
		assertTrue(player.isLoading());
		assertFalse(player.isPlaying());
		// Restore path: unconditional pause clears playWhenReady (BB-153).
		player.pause();
		workers.remove(0).run();
		assertFalse(player.isPlaying(), "restore during pending load must not autoplay");
	}

	@Test
	void pendingSeekUsesTargetAssetDuration() throws Exception {
		Path shortClip = Files.write(temp.resolve("short.wav"), new byte[]{1});
		Path longClip = Files.write(temp.resolve("long.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> {
				if (path.getFileName().toString().startsWith("long")) {
					return prepared(path, 60.0);
				}
				return prepared(path, 5.0);
			});
		MusicPlayer player = new MusicPlayer(service, ignored -> {});

		assertTrue(player.loadAudio(shortClip.toString()));
		workers.remove(0).run();
		assertEquals(5.0, player.getDurationSeconds(), 1e-6);
		player.setCurrentTimeSeconds(4.0);

		assertTrue(player.loadAudio(longClip.toString()));
		assertTrue(player.isLoading());
		// BB-144: do not clamp to old 5s duration while pending the 60s asset.
		player.setCurrentTimeSeconds(40.0);
		assertEquals(40.0, player.getCurrentTimeSeconds(), 1e-6);
		workers.remove(0).run();
		assertFalse(player.isLoading());
		assertEquals(40.0, player.getCurrentTimeSeconds(), 1e-6);
		assertEquals(60.0, player.getDurationSeconds(), 1e-6);
	}

	@Test
	void oldBackendRemainsSilentDuringPreparation() throws Exception {
		Path first = Files.write(temp.resolve("old.wav"), new byte[]{1});
		Path second = Files.write(temp.resolve("new.wav"), new byte[]{2});
		List<Runnable> workers = new ArrayList<>();
		AtomicInteger backendStarts = new AtomicInteger();
		AudioPreparationService service = new AudioPreparationService(
			workers::add, Runnable::run, path -> prepared(path));
		MusicPlayer player = new MusicPlayer(service, audio -> backendStarts.incrementAndGet());

		assertTrue(player.loadAudio(first.toString()));
		workers.remove(0).run();
		assertEquals(1, backendStarts.get());
		player.play();
		assertTrue(player.isPlaying());

		assertTrue(player.loadAudio(second.toString()));
		assertTrue(player.isLoading());
		player.play(); // BB-145: silence old backends; only mark playWhenReady
		assertFalse(player.isPlaying(), "old backend must stay silent while pending");
		assertEquals(1, backendStarts.get(), "must not install/start a second backend early");
		workers.remove(0).run();
		assertFalse(player.isLoading());
		assertTrue(player.isPlaying(), "new asset plays only after completeLoad");
		assertEquals(2, backendStarts.get());
	}

	@Test
	void missingAudioDoesNotBlockPlaybackLoop() {
		Path missing = temp.resolve("missing.wav");
		MusicPlayer player = new MusicPlayer(
			new AudioPreparationService(Runnable::run, Runnable::run, path -> prepared(path)),
			ignored -> {}
		);
		assertFalse(player.isAudioReadyOrPending(missing.toString(), null));
		player.tick(0.05);
		assertTrue(player.loadAudio(missing.toString()), "request may be accepted before prepare fails");
		assertFalse(player.isLoading());
		assertFalse(player.isAudioReadyOrPending(missing.toString(), null));
		assertNotNull(player.getLastLoadError());
		player.tick(0.05);
		player.play();
		player.tick(0.05);
	}

	@Test
	void concurrentPlayPauseTickAndSeekStayConsistent() throws Exception {
		MusicPlayer player = new MusicPlayer();
		player.setDurationSeconds(30.0);
		int iterations = 1_500;
		CountDownLatch start = new CountDownLatch(1);
		AtomicReference<Throwable> failure = new AtomicReference<>();

		Runnable guard = () -> {
			try {
				start.await(5, TimeUnit.SECONDS);
				for (int i = 0; i < iterations; i++) {
					switch (i % 4) {
						case 0 -> player.play();
						case 1 -> player.pause();
						case 2 -> player.tick(0.02);
						default -> player.setCurrentTimeSeconds(i % 30);
					}
					double time = player.getCurrentTimeSeconds();
					if (time < 0 || time > 30.0) {
						throw new AssertionError("time out of bounds: " + time);
					}
				}
			} catch (Throwable t) {
				failure.compareAndSet(null, t);
			}
		};

		Thread t1 = new Thread(guard, "music-player-1");
		Thread t2 = new Thread(guard, "music-player-2");
		Thread t3 = new Thread(guard, "music-player-3");
		t1.start();
		t2.start();
		t3.start();
		start.countDown();
		t1.join(10_000);
		t2.join(10_000);
		t3.join(10_000);

		if (failure.get() != null) {
			throw new AssertionError("concurrent MusicPlayer access failed", failure.get());
		}
		assertTrue(player.getCurrentTimeSeconds() >= 0);
		assertTrue(player.getCurrentTimeSeconds() <= 30.0);
	}

	@Test
	void nonFiniteDurationAndTickDoNotPoisonPlaybackTime() {
		MusicPlayer player = new MusicPlayer();
		player.setDurationSeconds(Double.NaN);
		assertEquals(0.0, player.getDurationSeconds(), 1e-9);
		player.setDurationSeconds(Double.POSITIVE_INFINITY);
		assertEquals(0.0, player.getDurationSeconds(), 1e-9);
		player.setDurationSeconds(30.0);
		player.setCurrentTimeSeconds(5.0);
		player.play();
		player.tick(Double.NaN);
		assertEquals(5.0, player.getCurrentTimeSeconds(), 1e-9);
		player.tick(Double.POSITIVE_INFINITY);
		assertEquals(5.0, player.getCurrentTimeSeconds(), 1e-9);
	}
}
