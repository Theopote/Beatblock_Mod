package com.beatblock.timeline.playback;

import com.beatblock.audio.MusicPlayer;
import com.beatblock.timeline.IAudioPlayer;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaybackSessionTest {

	private Timeline timeline;
	private TimelineClock clock;
	private TimelineToolbarState toolbar;
	private FakeAudio audio;
	private PlaybackSession session;

	@BeforeEach
	void setUp() {
		timeline = Timeline.createDefault();
		timeline.setDurationSeconds(30.0);
		clock = new TimelineClock();
		clock.setDurationSeconds(30.0);
		toolbar = new TimelineToolbarState();
		audio = new FakeAudio();
		session = new PlaybackSession(clock, timeline, toolbar, null, audio);
	}

	@Test
	void seekUpdatesClockAndAudio() {
		session.seek(12.5);
		assertEquals(12.5, clock.getCurrentTimeSeconds(), 1e-9);
		assertEquals(12.5, audio.time, 1e-9);
		assertEquals(12.5, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void seekClampsToDuration() {
		session.seek(999);
		assertEquals(30.0, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void isPlayingFollowsAudioWhenPresent() {
		assertFalse(session.isPlaying());
		session.play();
		assertTrue(audio.playing);
		assertTrue(session.isPlaying());
		assertTrue(clock.isPlaying());

		session.pause();
		assertFalse(audio.playing);
		assertFalse(session.isPlaying());
		assertFalse(clock.isPlaying());
	}

	@Test
	void currentTimeFollowsAudioWhilePlaying() {
		session.play();
		audio.time = 7.0;
		assertEquals(7.0, session.currentTimeSeconds(), 1e-9);
		// sync pulls into clock
		session.syncFromAudio(audio);
		assertEquals(7.0, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void loopRegionWrapsAudioAndClock() {
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(2.0);
		toolbar.setLoopOutSeconds(5.0);
		session.play();
		audio.time = 5.0;
		session.syncFromAudio(audio);
		assertEquals(2.0, audio.time, 1e-9);
		assertEquals(2.0, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void loopWrapRequestsWorldReconstruct() {
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(2.0);
		toolbar.setLoopOutSeconds(5.0);
		session.play();
		audio.time = 5.0;
		assertFalse(session.hasPendingWorldReconstruct());
		session.syncFromAudio(audio);
		assertTrue(session.hasPendingWorldReconstruct());
		assertTrue(session.consumePendingWorldReconstruct());
		assertFalse(session.hasPendingWorldReconstruct());
	}

	@Test
	void loopClampBelowInRequestsWorldReconstruct() {
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(3.0);
		toolbar.setLoopOutSeconds(8.0);
		session.play();
		audio.time = 1.0;
		session.syncFromAudio(audio);
		assertEquals(3.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertTrue(session.consumePendingWorldReconstruct());
	}

	@Test
	void adjacentAudioClipsHaveUniqueBoundaryOwnership() {
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clipA = TimelineOperations.addClip(audioTrack, 0.0, 5.0);
		var clipB = TimelineOperations.addClip(audioTrack, 5.0, 10.0);
		timeline.setMetadata("clipAudioPath_" + clipA.getId(), "a.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clipA.getId(), true);
		timeline.setMetadata("clipAudioPath_" + clipB.getId(), "b.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clipB.getId(), true);
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);

		session.seek(5.0);
		assertEquals(clipB.getId(), timeline.getMetadata("activeAudioClipId"));
		assertEquals(0.0, segmented.time, 1e-9);

		session.seek(4.999);
		assertEquals(clipA.getId(), timeline.getMetadata("activeAudioClipId"));
		assertEquals(4.999, segmented.time, 1e-9);
	}

	@Test
	void seekAndPlaybackResolveSameAudioClip() {
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clipA = TimelineOperations.addClip(audioTrack, 0.0, 5.0);
		var clipB = TimelineOperations.addClip(audioTrack, 5.0, 10.0);
		timeline.setMetadata("clipAudioPath_" + clipA.getId(), "a.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clipA.getId(), true);
		timeline.setMetadata("clipAudioPath_" + clipB.getId(), "b.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clipB.getId(), true);
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);

		session.seek(5.0);
		Object afterSeek = timeline.getMetadata("activeAudioClipId");
		assertEquals(clipB.getId(), afterSeek);

		// Same logical time via seek again — identical ownership (seek + playback helper share resolver).
		session.seek(5.0);
		assertEquals(afterSeek, timeline.getMetadata("activeAudioClipId"));
		assertEquals(0.0, segmented.time, 1e-9);
	}

	@Test
	void segmentedAudioLoopUsesGlobalTimelineTime() {
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clip = TimelineOperations.addClip(audioTrack, 1.0, 10.0);
		timeline.setMetadata("clipAudioPath_" + clip.getId(), "segment.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clip.getId(), true);
		FakeMusicPlayer segmentedAudio = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmentedAudio, segmentedAudio);
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(3.0);
		toolbar.setLoopOutSeconds(6.0);

		session.seek(1.0);
		assertTrue(session.consumePendingWorldReconstruct());
		session.play();
		segmentedAudio.time = 5.0;
		session.syncFromAudio(segmentedAudio);

		assertEquals(3.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertEquals(2.0, segmentedAudio.time, 1e-9);
		assertTrue(session.hasPendingWorldReconstruct());
	}

	@Test
	void segmentedSeekHonorsClipAudioSourceStartOffset() {
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clip = TimelineOperations.addClip(audioTrack, 2.0, 8.0);
		timeline.setMetadata("clipAudioPath_" + clip.getId(), "offset.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clip.getId(), true);
		com.beatblock.timeline.rendering.TimelineAudioBindingSupport.setSourceStartSeconds(
			timeline, clip.getId(), 1.5);
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);

		session.seek(4.0);
		assertEquals(clip.getId(), timeline.getMetadata("activeAudioClipId"));
		assertEquals(3.5, segmented.time, 1e-9);

		session.play();
		segmented.time = 3.5;
		session.syncFromAudio(segmented);
		assertEquals(4.0, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void ensureAudioAlwaysForwardsLoadSoPendingCanCancel() {
		FakeMusicPlayer player = new FakeMusicPlayer();
		timeline.setMetadata("audioPath", "C:/music/ready.wav");
		timeline.setMetadata("audioPathExplicitImport", true);
		session = new PlaybackSession(clock, timeline, toolbar, player, player);

		session.ensureAudioForPlayback();
		session.ensureAudioForPlayback();

		assertEquals(2, player.loadAudioCalls.get(),
			"PlaybackSession must always call load* so A→B→A can cancel pending B");
	}

	@Test
	void backwardSeekWhileDrivingRequestsWorldReconstruct() {
		AtomicBoolean driving = new AtomicBoolean(true);
		session.setDriveControl(new PlaybackSession.DriveControl() {
			@Override
			public boolean isDriving() {
				return driving.get();
			}

			@Override
			public void startDriving() {}

			@Override
			public void stopDriving() {}
		});
		session.seek(10.0);
		assertTrue(session.consumePendingWorldReconstruct());
		session.seek(4.0);
		assertTrue(session.hasPendingWorldReconstruct());
	}

	@Test
	void forwardSeekWhileDrivingRequestsReconstruct() {
		AtomicBoolean driving = new AtomicBoolean(true);
		session.setDriveControl(new PlaybackSession.DriveControl() {
			@Override
			public boolean isDriving() {
				return driving.get();
			}

			@Override
			public void startDriving() {}

			@Override
			public void stopDriving() {}
		});
		session.seek(4.0);
		assertTrue(session.consumePendingWorldReconstruct());
		session.seek(10.0);
		assertTrue(session.hasPendingWorldReconstruct());
	}

	@Test
	void pausedForwardSeekRequestsReconstructButSameTimeDoesNot() {
		session.seek(4.0);
		assertTrue(session.consumePendingWorldReconstruct());
		session.seek(4.0);
		assertFalse(session.hasPendingWorldReconstruct());
		session.seek(10.0);
		assertTrue(session.hasPendingWorldReconstruct());
	}

	@Test
	void driveControlStartedOnPlay() {
		AtomicBoolean driving = new AtomicBoolean(false);
		AtomicInteger starts = new AtomicInteger();
		session.setDriveControl(new PlaybackSession.DriveControl() {
			@Override
			public boolean isDriving() {
				return driving.get();
			}

			@Override
			public void startDriving() {
				starts.incrementAndGet();
				driving.set(true);
			}

			@Override
			public void stopDriving() {
				driving.set(false);
			}
		});
		session.play();
		assertEquals(1, starts.get());
		assertTrue(driving.get());
		session.stop();
		assertFalse(driving.get());
		assertEquals(0.0, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void editorExposesPlaybackSession() {
		TimelineEditor editor = new TimelineEditor(timeline);
		assertEquals(0.0, editor.getPlaybackSession().currentTimeSeconds(), 1e-9);
		editor.getPlaybackSession().seek(3.0);
		assertEquals(3.0, editor.getClock().getCurrentTimeSeconds(), 1e-9);
	}

	static class FakeMusicPlayer extends MusicPlayer {
		boolean playing;
		double time;
		final AtomicInteger loadAudioCalls = new AtomicInteger();

		@Override
		public synchronized boolean isPlaying() {
			return playing;
		}

		@Override
		public synchronized double getCurrentTimeSeconds() {
			return time;
		}

		@Override
		public synchronized void setCurrentTimeSeconds(double timeSeconds) {
			time = timeSeconds;
		}

		@Override
		public synchronized void play() {
			playing = true;
		}

		@Override
		public synchronized void pause() {
			playing = false;
		}

		@Override
		public synchronized boolean isLoading() {
			return false;
		}

		@Override
		public synchronized boolean isAudioReadyOrPending(String path, Path projectRoot) {
			return true;
		}

		@Override
		public synchronized boolean hasFailedRequest(String path, Path projectRoot) {
			return false;
		}

		@Override
		public synchronized boolean loadAudio(String path) {
			loadAudioCalls.incrementAndGet();
			return true;
		}

		@Override
		public synchronized boolean loadEmbeddedAudio(String path, Path projectRoot) {
			return true;
		}

		@Override
		public void preloadAudio(String path, Path projectRoot) {}
	}

	static final class FakeAudio implements IAudioPlayer {
		boolean playing;
		double time;
		double speed = 1.0;

		@Override
		public boolean isPlaying() {
			return playing;
		}

		@Override
		public double getCurrentTimeSeconds() {
			return time;
		}

		@Override
		public void setCurrentTimeSeconds(double timeSeconds) {
			time = timeSeconds;
		}

		@Override
		public void play() {
			playing = true;
		}

		@Override
		public void pause() {
			playing = false;
		}

		@Override
		public void stop() {
			playing = false;
			time = 0;
		}

		@Override
		public double getPlaybackSpeed() {
			return speed;
		}

		@Override
		public void setPlaybackSpeed(double playbackSpeed) {
			speed = playbackSpeed;
		}
	}

	@Test
	void playbackSpeedPropagatesToActiveStemAudioAndPersistsAcrossPlay() {
		session.setPlaybackSpeed(0.5);
		assertEquals(0.5, clock.getPlaybackSpeed(), 1e-6);
		assertEquals(0.5, audio.getPlaybackSpeed(), 1e-6);
		assertEquals(0.5, session.getPlaybackSpeed(), 1e-6);

		// Even if stem audio resets before play(), play() re-applies clock speed
		audio.speed = 1.0;
		session.play();
		assertEquals(0.5, audio.getPlaybackSpeed(), 1e-6);
	}
}
