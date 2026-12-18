package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Random;

/**
 * Optional JVM probe. Not part of the default CI test task.
 * Run: ./gradlew.bat timelinePerf
 */
@Tag("perf")
class Ee251TimelinePerfProbeTest {

	private static final long SEED = 25101L;
	private static final int WARMUP = 200;
	private static final int SAMPLES = 1000;
	private static final int ROUNDS = 2;
	private static final int[] TRACK_COUNTS = {8, 32, 64, 128, 256};
	private static final int[] EVENT_DENSITIES = {10, 100, 500};

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void layoutAndLargeHashProbe() {
		System.out.println("EE251A_PROBE java=" + System.getProperty("java.version")
			+ " os=" + System.getProperty("os.name")
			+ " warmup=" + WARMUP
			+ " samples=" + SAMPLES
			+ " rounds=" + ROUNDS
			+ " seed=" + SEED);
		for (int round = 1; round <= ROUNDS; round++) {
			for (int tracks : TRACK_COUNTS) {
				for (int density : EVENT_DENSITIES) {
					probeLayout(round, tracks, density);
				}
			}
			probeHash(round, 64);
			probeHash(round, 128);
			probeHash(round, 256);
		}
	}

	private static void probeLayout(int round, int tracks, int density) {
		Timeline timeline = timelineWithDynamics(tracks, density);
		TimelineTrackListState state = new TimelineTrackListState();
		TimelineVisibleRowModel model = buildOnce(timeline, state);
		for (int i = 0; i < WARMUP; i++) {
			buildOnce(timeline, state);
		}
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);
		for (int i = 0; i < SAMPLES; i++) {
			buildOnce(timeline, state);
		}
		System.out.println("EE251A_LAYOUT round=" + round
			+ " tracks=" + tracks
			+ " eventsPerTrack=" + density
			+ " logicalRows=" + model.logicalRowCount()
			+ " visibleRows=" + model.visibleRowCount()
			+ " samples=" + TimelinePerfSampler.layoutBuildCount()
			+ " sessionSamples=" + TimelinePerfSampler.sessionLayoutSampleCount()
			+ " sessionMaxNs=" + TimelinePerfSampler.sessionLayoutMaxNanos()
			+ " p50ns=" + TimelinePerfSampler.percentileLayoutNanos(0.50)
			+ " p95ns=" + TimelinePerfSampler.percentileLayoutNanos(0.95)
			+ " p99ns=" + TimelinePerfSampler.percentileLayoutNanos(0.99)
			+ " maxns=" + TimelinePerfSampler.maxLayoutNanos());
	}

	private static void probeHash(int round, int namedRows) {
		TimelineTrackListState state = new TimelineTrackListState();
		state.setTrackHeaderWidth(275f);
		state.setLocked(1, true);
		state.setGroupCollapsed(TimelineTrackMeta.ROW_AUDIO_GROUP, true);
		java.util.Map<String, Boolean> visibility = new java.util.HashMap<>();
		for (int i = 0; i < namedRows; i++) {
			state.setCustomName(i, "Track " + i);
			visibility.put("doc:animation_dyn_" + i, i % 2 == 0);
		}
		state.applyVisibleByRowId(visibility);
		for (int i = 0; i < WARMUP; i++) {
			TimelineUiStateStore.hashState(state);
		}
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setEnabled(true);
		for (int i = 0; i < SAMPLES; i++) {
			long start = System.nanoTime();
			TimelineUiStateStore.hashState(state);
			TimelinePerfSampler.recordHash(System.nanoTime() - start);
		}
		System.out.println("EE251A_HASH round=" + round
			+ " namedRows=" + namedRows
			+ " samples=" + TimelinePerfSampler.hashCount()
			+ " p50ns=" + TimelinePerfSampler.percentileHashNanos(0.50)
			+ " p95ns=" + TimelinePerfSampler.percentileHashNanos(0.95)
			+ " p99ns=" + TimelinePerfSampler.percentileHashNanos(0.99));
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
