package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.1 structural baseline and optional JVM layout probe.
 * Wall-clock numbers are printed for the report; CI does not assert milliseconds.
 */
class Ee251TimelineLayoutBaselineTest {

	private static final long SEED = 25101L;
	private static final int[] TRACK_COUNTS = {8, 32, 64, 128, 256};
	private static final int[] EVENT_DENSITIES = {10, 100, 500};

	@TempDir
	Path tempDir;

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void samplerStaysIdleUnlessEnabled() {
		Timeline timeline = timelineWithDynamics(8, 10);
		TimelinePerfSampler.reset();
		buildOnce(timeline, new TimelineTrackListState());
		assertEquals(0, TimelinePerfSampler.layoutBuildCount());
	}

	@Test
	void layoutBuildCountScalesWithRepeatedFrames() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.reset();
		Timeline timeline = timelineWithDynamics(64, 10);
		TimelineTrackListState state = new TimelineTrackListState();
		for (int i = 0; i < 5; i++) {
			var model = buildOnce(timeline, state);
			assertTrue(model.visibleRowCount() >= 64);
		}
		assertEquals(5, TimelinePerfSampler.layoutBuildCount());
		assertTrue(TimelinePerfSampler.percentileLayoutNanos(0.95) >= 0L);
	}

	@Test
	void deterministicFixturesGrowWithTrackCount() {
		int previous = 0;
		for (int tracks : TRACK_COUNTS) {
			TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(tracks, 10), new TimelineTrackListState());
			assertTrue(model.visibleRowCount() > previous, "tracks=" + tracks);
			previous = model.visibleRowCount();
		}
	}

	@Test
	void collapsedGroupAndHiddenRowReduceVisibleCount() {
		Timeline timeline = timelineWithDynamics(8, 10);
		TimelineTrackListState open = new TimelineTrackListState();
		TimelineVisibleRowModel expanded = buildOnce(timeline, open);
		int expandedVisible = expanded.visibleRowCount();

		TimelineTrackListState folded = new TimelineTrackListState();
		folded.setGroupCollapsed(TimelineTrackMeta.ROW_ACTION_GROUP, true);
		TimelineVisibleRowModel collapsed = buildOnce(timeline, folded);
		assertTrue(collapsed.visibleRowCount() < expandedVisible);

		TimelineVisibleRow hiddenTarget = null;
		for (TimelineVisibleRow row : expanded.rowsInOrder()) {
			if (row.trackId() != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
				hiddenTarget = row;
				break;
			}
		}
		assertTrue(hiddenTarget != null);
		TimelineTrackListState hidden = new TimelineTrackListState();
		hidden.toggleRowVisibleById(hiddenTarget.rowId(), hiddenTarget.legacyRowIndex());
		buildOnce(timeline, hidden);
		assertTrue(!hidden.isRowVisibleById(hiddenTarget.rowId(), hiddenTarget.legacyRowIndex()));
	}

	@Test
	void jvmLayoutAndHashProbePrintsPercentiles() {
		TimelinePerfSampler.setEnabled(true);
		for (int tracks : TRACK_COUNTS) {
			for (int density : EVENT_DENSITIES) {
				if (tracks >= 128 && density == 500) {
					continue;
				}
				probeLayout(tracks, density);
			}
		}
		probeHash();
	}

	@Test
	void plainProjectRecoveryWithoutEditsStillWrites() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "plain-recover");
		TimelineUiStateStore writer = new TimelineUiStateStore(uiFile);
		TimelineTrackListState prepared = new TimelineTrackListState();
		writer.loadTrackListState(project, prepared);
		prepared.setAudioRowHeight(48f);
		assertTrue(writer.writeStateToProjectKey("id:plain-recover", prepared));

		AtomicLong clock = new AtomicLong(10_000L);
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		store.setClockMsForTests(clock::get);
		TimelineTrackListState state = new TimelineTrackListState();
		store.setTestSimulateDiskReadFailure(true);
		store.loadTrackListState(project, state);
		store.setTestSimulateDiskReadFailure(false);
		clock.addAndGet(3_000L);
		store.resetTestDiskPersistAttempts();
		store.syncAndFlush(project, state);
		assertTrue(store.testDiskPersistAttempts() > 0);
		assertEquals(48f, store.readPersistedAudioRowHeight("id:plain-recover"), 0.01f);
	}

	private static void probeLayout(int tracks, int density) {
		Timeline timeline = timelineWithDynamics(tracks, density);
		TimelineTrackListState state = new TimelineTrackListState();
		state.setGroupCollapsed(TimelineTrackMeta.ROW_AUDIO_GROUP, false);
		TimelineVisibleRowModel model = buildOnce(timeline, state);
		int events = countEvents(timeline);
		for (int i = 0; i < 20; i++) {
			buildOnce(timeline, state);
		}
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);
		for (int i = 0; i < 200; i++) {
			buildOnce(timeline, state);
		}
		System.out.println("EE251_LAYOUT tracks=" + tracks
			+ " eventsPerTrack=" + density
			+ " totalEvents=" + events
			+ " logicalRows=" + model.logicalRowCount()
			+ " visibleRows=" + model.visibleRowCount()
			+ " samples=" + TimelinePerfSampler.layoutBuildCount()
			+ " p50ns=" + TimelinePerfSampler.percentileLayoutNanos(0.50)
			+ " p95ns=" + TimelinePerfSampler.percentileLayoutNanos(0.95)
			+ " p99ns=" + TimelinePerfSampler.percentileLayoutNanos(0.99)
			+ " maxns=" + TimelinePerfSampler.maxLayoutNanos());
	}

	private static void probeHash() {
		TimelineTrackListState state = new TimelineTrackListState();
		state.setTrackHeaderWidth(275f);
		state.setCustomName(0, "Probe");
		state.setLocked(1, true);
		state.setGroupCollapsed(TimelineTrackMeta.ROW_AUDIO_GROUP, true);
		for (int i = 0; i < 20; i++) {
			TimelineUiStateStore.hashState(state);
		}
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);
		for (int i = 0; i < 200; i++) {
			long start = System.nanoTime();
			TimelineUiStateStore.hashState(state);
			TimelinePerfSampler.recordHash(System.nanoTime() - start);
		}
		System.out.println("EE251_HASH samples=" + TimelinePerfSampler.hashCount()
			+ " p50ns=" + TimelinePerfSampler.percentileHashNanos(0.50)
			+ " p95ns=" + TimelinePerfSampler.percentileHashNanos(0.95)
			+ " p99ns=" + TimelinePerfSampler.percentileHashNanos(0.99));
	}

	private static int countEvents(Timeline timeline) {
		int total = 0;
		for (Track track : timeline.getTracks()) {
			if (track.getClips() == null) {
				continue;
			}
			for (var clip : track.getClips()) {
				if (clip.getEvents() != null) {
					total += clip.getEvents().size();
				}
			}
		}
		return total;
	}

	private static TimelineVisibleRowModel buildOnce(Timeline timeline, TimelineTrackListState state) {
		var dynamic = TimelineTrackRowBindings.buildDynamicAnimationTrackDefinitions(timeline);
		state.beginDocumentFrame(timeline, dynamic);
		return TimelineVisibleRowBuilder.build(
			timeline,
			state,
			TrackRegistry.buildAudioSubTracks(timeline),
			TrackRegistry.buildBlockAnimationControlTracks(timeline),
			dynamic,
			TrackRegistry.buildBuildLayerTracks(timeline));
	}

	private static Timeline timelineWithDynamics(int tracks, int eventsPerTrack) {
		Random random = new Random(SEED);
		Timeline timeline = Timeline.createDefault();
		for (int i = 0; i < tracks; i++) {
			Track track = new Track(DynamicAnimationTrackSupport.nextTrackId(), "Anim " + i, TrackType.ANIMATION);
			timeline.addTrack(track);
			var clip = TimelineOperations.addClip(track, 0, 8);
			for (int e = 0; e < eventsPerTrack; e++) {
				TimelineOperations.addEvent(clip, random.nextDouble() * 7.0, EventType.ANIMATION, java.util.Map.of());
			}
		}
		return timeline;
	}
}