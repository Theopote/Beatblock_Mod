package com.beatblock.timeline.rendering;

import com.beatblock.timeline.Timeline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EE.2.5.1a capture correctness. Does not assert wall-clock thresholds. */
class Ee251aTimelinePerfCaptureTest {

	@TempDir
	Path tempDir;

	@AfterEach
	void resetSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
		TimelinePerfSampler.setScenario("unspecified");
	}

	@Test
	void disabledSamplerRecordsNothing() {
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.recordLayoutBuild(1_000L);
		TimelinePerfSampler.recordHash(1_000L);
		TimelinePerfSampler.recordDiskWrite(1_000L);
		TimelinePerfSampler.endFrame();
		assertEquals(0, TimelinePerfSampler.layoutBuildCount());
		assertEquals(0, TimelinePerfSampler.frameCount());
		assertEquals(0, TimelinePerfSampler.diskWriteCount());
	}

	@Test
	void frameCountersRestartEachFrame() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.recordLayoutBuild(100L);
		assertEquals(1, TimelinePerfSampler.currentLayoutBuildCount());
		TimelinePerfSampler.endFrame();
		TimelinePerfSampler.beginFrame();
		assertEquals(0, TimelinePerfSampler.currentLayoutBuildCount());
		TimelinePerfSampler.endFrame();
		assertEquals(2, TimelinePerfSampler.frameCount());
	}

	@Test
	void ringKeepsOnlyTheLatestCapacity() {
		TimelinePerfSampler.setEnabled(true);
		int extra = 10;
		for (int i = 0; i < TimelinePerfSampler.CAPACITY + extra; i++) {
			TimelinePerfSampler.beginFrame();
			TimelinePerfSampler.endFrame();
		}
		assertEquals(TimelinePerfSampler.CAPACITY + extra, TimelinePerfSampler.frameCount());
		assertEquals(TimelinePerfSampler.CAPACITY, TimelinePerfSampler.retainedFrameCount());
	}

	@Test
	void percentilesUseSortedRetainedSamples() {
		long[] values = new long[100];
		for (int i = 0; i < values.length; i++) {
			values[i] = i + 1L;
		}
		assertEquals(50L, TimelinePerfSampler.percentileForTests(values, 0.50));
		assertEquals(95L, TimelinePerfSampler.percentileForTests(values, 0.95));
		assertEquals(99L, TimelinePerfSampler.percentileForTests(values, 0.99));
		assertEquals(100L, TimelinePerfSampler.percentileForTests(values, 1.0));
	}

	@Test
	void resetDropsPreviousSamples() {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.setScenario("idle");
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.recordLayoutBuild(50L);
		TimelinePerfSampler.endFrame();
		TimelinePerfSampler.reset();
		assertEquals(0, TimelinePerfSampler.frameCount());
		assertEquals(0, TimelinePerfSampler.layoutBuildCount());
		assertEquals(-1L, TimelinePerfSampler.percentileFrameNanos(0.95));
	}

	@Test
	void backoffSkipIsNotADiskWrite() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		AtomicLong clock = new AtomicLong(20_000L);
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		store.setClockMsForTests(clock::get);
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "persist-stats");
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(project, state);
		state.setTrackHeaderWidth(275f);

		store.setTestWritesBeforeFailure(0);
		assertFalse(store.writeStateToProjectKey("id:persist-stats", state));

		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.reset();
		clock.addAndGet(100L);
		assertFalse(store.writeStateToProjectKey("id:persist-stats", state));
		assertEquals(1, TimelinePerfSampler.persistRequestedCount());
		assertEquals(1, TimelinePerfSampler.persistDeferredCount());
		assertEquals(0, TimelinePerfSampler.persistSucceededCount());
		assertEquals(0, TimelinePerfSampler.diskWriteCount());

		clock.addAndGet(6_000L);
		store.setTestWritesBeforeFailure(-1);
		assertTrue(store.writeStateToProjectKey("id:persist-stats", state));
		assertEquals(1, TimelinePerfSampler.persistSucceededCount());
		assertEquals(1, TimelinePerfSampler.diskWriteCount());
		assertEquals(0, TimelinePerfSampler.persistFailedCount());
	}

	@Test
	void failedPersistIsSeparateFromSuccess() throws Exception {
		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		Timeline project = Timeline.createDefault();
		project.setMetadata("projectId", "fail-stats");
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(project, state);
		state.setTrackHeaderWidth(280f);
		TimelinePerfSampler.setEnabled(true);
		store.setTestWritesBeforeFailure(0);
		assertFalse(store.writeStateToProjectKey("id:fail-stats", state));
		assertEquals(1, TimelinePerfSampler.persistFailedCount());
		assertEquals(0, TimelinePerfSampler.diskWriteCount());
		assertEquals(0, TimelinePerfSampler.persistSucceededCount());
	}

	@Test
	void exportIncludesScenarioAndSampleCount() throws Exception {
		TimelinePerfSampler.setEnabled(true);
		TimelinePerfSampler.setScenario("playback");
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.recordLayoutBuild(20L);
		TimelinePerfSampler.endFrame();
		String report = TimelinePerfSampler.exportReport();
		assertTrue(report.contains("scenario=playback"));
		assertTrue(report.contains("frameSamplesTotal=1"));
		assertTrue(report.contains("frameSamplesRetained=1"));
		Path out = tempDir.resolve("report.txt");
		TimelinePerfSampler.exportTo(out);
		assertTrue(Files.readString(out).contains("scenario=playback"));
	}
}
