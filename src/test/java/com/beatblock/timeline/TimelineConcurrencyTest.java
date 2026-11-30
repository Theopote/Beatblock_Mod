package com.beatblock.timeline;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimelineConcurrencyTest {

	@Test
	void concurrentStructuralEditsDoNotLoseUpdatesAndReadersKeepStableSnapshots() throws Exception {
		Track track = new Track("track", "Track", TrackType.ANIMATION);
		Clip clip = new Clip("clip", 0, 10);
		FeatureTrack featureTrack = new FeatureTrack("kick", "Kick");
		TimelineEvent event = new TimelineEvent("event", 0, EventType.ANIMATION, Map.of());
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(8);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int worker = 0; worker < 8; worker++) {
				int base = worker * 50;
				futures.add(executor.submit(() -> {
					start.await();
					for (int i = 0; i < 50; i++) {
						int value = base + i;
						track.addClip(new Clip("clip-" + value, value, value + 1));
						clip.addEvent(new TimelineEvent("event-" + value, value, EventType.ANIMATION, Map.of()));
						featureTrack.addEvent(new FeatureEvent(value, 0.5f));
						event.setParameter("key-" + value, value);
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(10, TimeUnit.SECONDS);
			}

			assertEquals(400, track.getClips().size());
			assertEquals(400, clip.getEvents().size());
			assertEquals(400, featureTrack.getEvents().size());
			assertEquals(400, event.getParameters().size());

			List<Clip> snapshot = track.getClips();
			track.addClip(new Clip("later", 500, 501));
			assertEquals(400, snapshot.size());
			assertEquals(401, track.getClips().size());
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void timelineCachesPublishStableSnapshotsDuringConcurrentEdits() throws Exception {
		Timeline timeline = Timeline.createDefault();
		List<TimelineAnimationEvent> emptySnapshot = timeline.getStageEvents();
		List<TimelineMarker> emptyMarkers = timeline.getMarkers();
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(8);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int worker = 0; worker < 8; worker++) {
				int base = worker * 50;
				futures.add(executor.submit(() -> {
					start.await();
					for (int i = 0; i < 50; i++) {
						int value = base + i;
						timeline.addAutoAnimationEvent(new TimelineAnimationEvent(
							"event-" + value, value, 1.0, "pulse", "stage", 1f, java.util.Map.of()));
						timeline.addMarker(new TimelineMarker("marker-" + value, value, "Marker"));
						timeline.getStageEvents();
						timeline.getAnimationEvents(Timeline.TRACK_ID_ANIMATION_AUTO);
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(10, TimeUnit.SECONDS);
			}

			assertEquals(400, timeline.getStageEvents().size());
			assertEquals(400, timeline.getAutoAnimationEvents().size());
			assertEquals(400, timeline.getMarkers().size());
			assertTrue(emptySnapshot.isEmpty());
			assertTrue(emptyMarkers.isEmpty());
			assertThrows(UnsupportedOperationException.class,
				() -> timeline.getStageEvents().add(timeline.getStageEvents().get(0)));
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void resetKeepsDocumentGenerationMonotonic() {
		Timeline timeline = Timeline.createDefault();
		for (int i = 0; i < 5; i++) {
			timeline.bumpDocumentGeneration();
		}
		long beforeReset = timeline.getDocumentGeneration();

		timeline.resetToEmptyProject();

		assertTrue(timeline.getDocumentGeneration() > beforeReset);
		assertTrue(timeline.getStageEvents().isEmpty());
		assertTrue(timeline.getMarkers().isEmpty());
	}
}
