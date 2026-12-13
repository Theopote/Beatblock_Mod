package com.beatblock.timeline.playback;

import com.beatblock.audio.MusicPlayer;
import com.beatblock.testutil.MinecraftTestBootstrap;
import com.beatblock.timeline.IAudioPlayer;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.editor.TimelineClock;
import com.beatblock.timeline.editor.TimelineEditorState;
import com.beatblock.timeline.rendering.TimelineToolbarState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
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

	@BeforeAll
	static void bootstrapMinecraft() {
		MinecraftTestBootstrap.ensureInitialized();
	}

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
		assertEquals(WorldReconstructReason.LOOP, session.consumePendingWorldReconstructReason());
		assertFalse(session.hasPendingWorldReconstruct());
	}

	@Test
	void explicitSeekRequestsSeekReason() {
		session.seek(4.0);
		assertEquals(WorldReconstructReason.SEEK, session.consumePendingWorldReconstructReason());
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
		session.completeTransportAfterReconstruct(1.0);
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

		session.completeTransportAfterReconstruct(4.0);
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
	void tinyBackwardSeekAcrossBuildBoundaryReconstructs() {
		session.seek(5.0);
		assertTrue(session.consumePendingWorldReconstruct());
		session.seek(5.0 - 1e-6);
		assertTrue(session.hasPendingWorldReconstruct(),
			"explicit Seek always reconstructs, even tiny deltas");
	}

	@Test
	void performanceWithoutAudioContinuesPlaying() {
		session.play();
		audio.playing = false;
		session.syncFromAudio(audio);
		assertTrue(session.isPlaying());
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		assertTrue(clock.isPlaying());
	}

	@Test
	void leadingSilenceDoesNotStopTimeline() {
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var clip = TimelineOperations.addClip(audioTrack, 2.0, 8.0);
		timeline.setMetadata("clipAudioPath_" + clip.getId(), "later.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + clip.getId(), true);
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.seek(0.5);
		session.play();
		session.completeTransportAfterReconstruct(0.5);
		session.syncFromAudio(segmented);
		assertTrue(clock.isPlaying(), "leading silence keeps timeline clock running");
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		assertFalse(segmented.playing);
	}

	@Test
	void playbackUsesFrozenAudioSchedule() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(new CompiledAudioClip(
			"frozen-a", "frozen.wav", null, 1.0, 5.0, 0.0, 4.0, true, null)));
		// Live metadata points elsewhere — formal schedule must win.
		var audioTrack = timeline.getTrack(Timeline.TRACK_ID_AUDIO);
		var live = TimelineOperations.addClip(audioTrack, 1.0, 5.0);
		timeline.setMetadata("clipAudioPath_" + live.getId(), "live.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + live.getId(), true);
		session.seek(2.0);
		assertEquals("frozen-a", timeline.getMetadata("activeAudioClipId"));
		assertTrue(segmented.lastLoadedPath.contains("frozen.wav"));
	}

	@Test
	void adjacentSameAssetClipsPreserveSourceTime() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "same.wav", "asset", 0.0, 3.0, 0.0, 3.0, true, null),
			new CompiledAudioClip("b", "same.wav", "asset", 3.0, 6.0, 3.0, 6.0, true, null)));
		session.seek(2.5);
		session.completeTransportAfterReconstruct(2.5);
		session.play();
		segmented.time = 2.5;
		session.syncFromAudio(segmented);
		int loadsAtBoundary = segmented.loadAudioCalls.get();
		segmented.time = 3.0;
		clock.setCurrentTimeSeconds(3.0);
		session.syncFromAudio(segmented);
		assertEquals(3.0, segmented.time, 1e-9);
		assertTrue(segmented.loadAudioCalls.get() >= loadsAtBoundary);
	}

	@Test
	void seekFromAToBAndBackToACancelsB() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "a.wav", null, 0.0, 4.0, 0.0, 4.0, true, null),
			new CompiledAudioClip("b", "b.wav", null, 4.0, 8.0, 0.0, 4.0, true, null)));
		session.seek(1.0);
		session.seek(5.0);
		session.seek(1.0);
		assertEquals("a", timeline.getMetadata("activeAudioClipId"));
		assertEquals("a.wav", segmented.lastLoadedPath);
		assertTrue(segmented.loadAudioCalls.get() >= 3);
	}

	@Test
	void stopDuringAudioLoadCannotRestartPlayback() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		segmented.forceLoading = true;
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "a.wav", null, 0.0, 4.0, 0.0, 4.0, true, null)));
		session.seek(1.0);
		session.play();
		session.completeTransportAfterReconstruct(1.0);
		assertTrue(session.isPlaying() || session.phase() == PlaybackPhase.PREPARING);
		session.stop();
		assertEquals(PlaybackPhase.STOPPED, session.phase());
		assertFalse(session.isPlaying());
		segmented.forceLoading = false;
		segmented.playing = true;
		session.syncFromAudio(segmented);
		assertFalse(session.isPlaying());
		assertEquals(PlaybackPhase.STOPPED, session.phase());
	}

	@Test
	void worldRestorePausesActualAudioOutput() {
		session.play();
		assertTrue(audio.playing);
		session.pauseRealAudioOutput();
		assertFalse(audio.playing);
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
	}

	@Test
	void loopRestoresWorldBeforeReplaying() {
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(1.0);
		toolbar.setLoopOutSeconds(3.0);
		session.play();
		audio.time = 3.0;
		session.syncFromAudio(audio);
		assertEquals(1.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertTrue(session.hasPendingWorldReconstruct(), "loop wrap must request world restore/reconstruct");
	}

	@Test
	void failedWorldRestoreCannotResumePerformance() {
		session.play();
		session.markRestoreFailed();
		assertEquals(PlaybackPhase.FAILED, session.phase());
		assertFalse(session.isPlaying());
		assertFalse(audio.playing);
		assertFalse(clock.isPlaying());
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

	// ── Phase 1.4.1 named regressions ─────────────────────────────────

	@Test
	void silentPlaybackAdvancesActualClock() {
		session.play();
		audio.playing = false;
		session.syncFromAudio(audio);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		session.tick(1.25);
		assertEquals(1.25, clock.getCurrentTimeSeconds(), 1e-9);
		assertTrue(session.isPlaying());
	}

	@Test
	void silentPlaybackRunsWithoutTimelineRendering() {
		session.play();
		audio.playing = false;
		session.syncFromAudio(audio);
		session.tick(0.5);
		session.tick(0.5);
		assertEquals(1.0, session.currentTimeSeconds(), 1e-9);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
	}

	@Test
	void audioGapIsTraversedWithoutTimeJump() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "a.wav", null, 0.0, 2.0, 0.0, 2.0, true, null),
			new CompiledAudioClip("b", "b.wav", null, 5.0, 8.0, 0.0, 3.0, true, null)));
		session.seek(1.5);
		session.play();
		session.completeTransportAfterReconstruct(1.5);
		segmented.forceLoading = false;
		segmented.time = 2.0;
		clock.setCurrentTimeSeconds(1.5);
		session.syncFromAudio(segmented);
		assertEquals(2.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		assertTrue(clock.getCurrentTimeSeconds() < 5.0 - 1e-6, "must not jump to next clip start");
		session.tick(1.0);
		assertEquals(3.0, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void enteringAudioClipSeeksToCorrectSourceTime() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "a.wav", null, 2.0, 6.0, 1.0, 5.0, true, null)));
		session.seek(0.0);
		session.play();
		session.completeTransportAfterReconstruct(0.0);
		session.syncFromAudio(segmented);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		session.tick(2.0);
		assertEquals(PlaybackPhase.PLAYING_AUDIO, session.phase());
		assertEquals(1.0, segmented.time, 1e-9);
		assertEquals("a.wav", segmented.lastLoadedPath);
	}

	@Test
	void stopDoesNotCreateNewAudioLoad() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "a.wav", null, 0.0, 4.0, 0.0, 4.0, true, null)));
		session.seek(1.0);
		session.play();
		session.completeTransportAfterReconstruct(1.0);
		int loads = segmented.loadAudioCalls.get();
		session.stop();
		assertEquals(PlaybackPhase.STOPPED, session.phase());
		assertEquals(0.0, session.currentTimeSeconds(), 1e-9);
		assertEquals(loads, segmented.loadAudioCalls.get(), "stop must not queue a new load via seek");
		session.syncFromAudio(segmented);
		assertEquals(loads, segmented.loadAudioCalls.get());
	}

	@Test
	void reconstructionFreezesClockAndAudio() {
		session.play();
		audio.time = 4.0;
		session.syncFromAudio(audio);
		session.pauseRealAudioOutput();
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
		assertFalse(audio.playing);
		assertFalse(clock.isPlaying());
		double frozen = clock.getCurrentTimeSeconds();
		session.tick(1.0);
		assertEquals(frozen, clock.getCurrentTimeSeconds(), 1e-9);
		session.syncFromAudio(audio);
		assertEquals(frozen, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void restoreCompletionResumesOnlyLatestUserIntent() {
		session.play();
		session.pause();
		assertFalse(session.userWantsPlaying());
		session.pauseRealAudioOutput();
		session.completeTransportAfterReconstruct(2.5);
		assertEquals(2.5, clock.getCurrentTimeSeconds(), 1e-9);
		assertEquals(PlaybackPhase.PAUSED, session.phase());
		assertFalse(audio.playing);
		assertFalse(clock.isPlaying());

		session.play();
		session.pauseRealAudioOutput();
		session.completeTransportAfterReconstruct(3.0);
		assertTrue(session.userWantsPlaying());
		assertTrue(session.isPlaying());
	}

	@Test
	void emptyFrozenAudioScheduleNeverFallsBackToLiveDocument() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		var live = TimelineOperations.addClip(timeline.getTrack(Timeline.TRACK_ID_AUDIO), 0.0, 4.0);
		timeline.setMetadata("clipAudioPath_" + live.getId(), "live.wav");
		timeline.setMetadata("clipAudioPathExplicitImport_" + live.getId(), true);
		session.bindFormalProgram(formalSnapshot(20.0, List.of()));
		assertTrue(session.isFormalBound());
		session.seek(1.0);
		session.play();
		session.completeTransportAfterReconstruct(1.0);
		session.syncFromAudio(segmented);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		assertFalse(segmented.lastLoadedPath.contains("live.wav"));
		assertEquals(0, segmented.loadAudioCalls.get());
	}

	@Test
	void seekDuringRestoreDoesNotStartAudio() {
		session.play();
		assertTrue(audio.playing);
		session.pauseRealAudioOutput();
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
		session.seek(8.0);
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
		assertFalse(audio.playing);
		assertFalse(clock.isPlaying());
		assertEquals(8.0, clock.getCurrentTimeSeconds(), 1e-9);
	}

	@Test
	void playDuringRestoreOnlyUpdatesIntent() {
		session.pauseRealAudioOutput();
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
		session.play();
		assertTrue(session.userWantsPlaying());
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
		assertFalse(audio.playing);
		session.completeTransportAfterReconstruct(1.0);
		assertTrue(session.isPlaying());
	}

	@Test
	void silentTickCannotSkipShortAudioClip() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("short", "short.wav", null, 2.0, 2.15, 0.0, 0.15, true, null)));
		session.seek(1.9);
		session.play();
		session.completeTransportAfterReconstruct(1.9);
		session.syncFromAudio(segmented);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		session.tick(0.4);
		assertEquals(2.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertEquals(PlaybackPhase.PLAYING_AUDIO, session.phase());
	}

	@Test
	void renderingCannotChangeFrozenClockDuration() {
		session.bindFormalProgram(formalSnapshot(60.0, List.of()));
		timeline.setDurationSeconds(20.0);
		TimelineEditorState editorState = new TimelineEditorState(timeline);
		// Mimic TimelineEditor.syncClockDuration formal-bound path (BB-146).
		assertTrue(session.isFormalBound());
		editorState.syncClockDuration(session.durationSeconds());
		assertEquals(60.0, editorState.getClock().getDurationSeconds(), 1e-9);
		session.seek(35.0);
		assertEquals(35.0, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void timelineUiDoesNotDriveFormalPlayback() {
		TimelineEditor editor = new TimelineEditor(timeline, audio);
		var ps = editor.getPlaybackSession();
		ps.bindFormalProgram(formalSnapshot(30.0, List.of()));
		ps.play();
		assertEquals(PlaybackPhase.PLAYING_SILENT, ps.phase());
		assertFalse(editor.shouldSyncTransportFromUi(), "formal playing must not be UI-driven");
		double before = editor.getClock().getCurrentTimeSeconds();
		audio.time = before + 5.0;
		audio.playing = true;
		// Production renderRulerOnly gates on shouldSyncTransportFromUi — do not sync here.
		if (editor.shouldSyncTransportFromUi()) {
			ps.syncFromAudio(audio);
		}
		assertEquals(before, editor.getClock().getCurrentTimeSeconds(), 1e-9);
		ps.pauseRealAudioOutput();
		assertFalse(editor.shouldSyncTransportFromUi());
		ps.pause();
		ps.completeTransportAfterReconstruct(before);
		assertEquals(PlaybackPhase.PAUSED, ps.phase());
		assertTrue(editor.shouldSyncTransportFromUi(), "paused formal may sync UI scrub");
	}

	@Test
	void failedAudioPreparationDoesNotLoopForever() {
		FakeMusicPlayer segmented = new FakeMusicPlayer();
		session = new PlaybackSession(clock, timeline, toolbar, segmented, segmented);
		session.bindFormalAudioSchedule(List.of(
			new CompiledAudioClip("a", "fail.wav", null, 0.0, 4.0, 0.0, 4.0, true, null)));
		segmented.forceLoading = true;
		session.seek(1.0);
		session.play();
		session.completeTransportAfterReconstruct(1.0);
		assertEquals(PlaybackPhase.PREPARING, session.phase());
		segmented.forceLoading = false;
		segmented.failRequest = true;
		session.tick(0.1);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase());
		session.tick(0.1);
		assertEquals(PlaybackPhase.PLAYING_SILENT, session.phase(), "must not re-enter PREPARING spin");
	}

	@Test
	void frozenProgramDurationIgnoresUncommittedEdits() {
		session.bindFormalProgram(formalSnapshot(12.0, List.of()));
		timeline.setDurationSeconds(99.0);
		assertEquals(12.0, session.durationSeconds(), 1e-9);
		session.seek(50.0);
		assertEquals(12.0, session.currentTimeSeconds(), 1e-9);
	}

	@Test
	void silentLoopRequestsReconstructAtLoopIn() {
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(1.0);
		toolbar.setLoopOutSeconds(3.0);
		session.play();
		audio.playing = false;
		session.syncFromAudio(audio);
		clock.setCurrentTimeSeconds(2.5);
		session.tick(1.0);
		assertEquals(1.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertTrue(session.hasPendingWorldReconstruct());
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase());
	}

	@Test
	void voicedAndSilentLoopsUseSameTransaction() {
		toolbar.setLoop(true);
		toolbar.setLoopInSeconds(2.0);
		toolbar.setLoopOutSeconds(5.0);
		session.play();
		audio.playing = true;
		audio.time = 5.0;
		session.syncFromAudio(audio);
		assertEquals(2.0, clock.getCurrentTimeSeconds(), 1e-9);
		assertTrue(session.hasPendingWorldReconstruct());
		assertEquals(PlaybackPhase.RECONSTRUCTING, session.phase(),
			"voiced Loop must enter RECONSTRUCTING via seek()");
		assertFalse(audio.playing);
	}

	@Test
	void performanceEndTransitionsOutOfPlayingState() {
		clock.setDurationSeconds(2.0);
		timeline.setDurationSeconds(2.0);
		session.play();
		audio.playing = false;
		session.syncFromAudio(audio);
		session.tick(2.5);
		assertFalse(clock.isPlaying());
		assertEquals(PlaybackPhase.PAUSED, session.phase());
		assertFalse(session.userWantsPlaying());
	}

	private static CompiledTimelineSnapshot formalSnapshot(double duration, List<CompiledAudioClip> clips) {
		return new CompiledTimelineSnapshot(
			List.of(),
			List.of(),
			new CompiledCameraTrack(List.of()),
			List.of(),
			List.of(),
			List.of(),
			new CompiledAudioReference("", false, false, 0, null, clips),
			new double[0],
			120.0,
			duration,
			true,
			0,
			null
		);
	}

	static class FakeMusicPlayer extends MusicPlayer {
		boolean playing;
		double time;
		boolean forceLoading;
		boolean failRequest;
		String lastLoadedPath = "";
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
		public synchronized void stop() {
			playing = false;
			time = 0;
		}

		@Override
		public synchronized boolean isLoading() {
			return forceLoading;
		}

		@Override
		public synchronized boolean isAudioReadyOrPending(String path, Path projectRoot) {
			return path != null && path.equals(lastLoadedPath) && !forceLoading && !failRequest;
		}

		@Override
		public synchronized boolean hasFailedRequest(String path, Path projectRoot) {
			return failRequest && path != null;
		}

		@Override
		public synchronized boolean loadAudio(String path) {
			loadAudioCalls.incrementAndGet();
			lastLoadedPath = path != null ? path : "";
			return true;
		}

		@Override
		public synchronized boolean loadEmbeddedAudio(String path, Path projectRoot) {
			loadAudioCalls.incrementAndGet();
			lastLoadedPath = path != null ? path : "";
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
