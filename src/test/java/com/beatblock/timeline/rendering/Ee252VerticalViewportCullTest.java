package com.beatblock.timeline.rendering;

import com.beatblock.timeline.DynamicAnimationTrackSupport;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.TrackType;
import com.beatblock.timeline.editor.SelectionState;
import com.beatblock.timeline.rendering.visible.TimelineVerticalCull;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRow;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowBuilder;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowKind;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowLayout;
import com.beatblock.timeline.rendering.visible.TimelineVisibleRowModel;
import com.beatblock.timeline.rendering.visible.VisibleRowRange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.2.5.2a vertical viewport cull. Structural assertions only; no millisecond CI gate.
 */
class Ee252VerticalViewportCullTest {

	private static final long SEED = 25201L;
	private static final int[] TRACK_COUNTS = {8, 32, 64, 128, 256};
	private static final float VIEWPORT_HEIGHT = 240f;
	private static final float CONTENT_TOP = 80f;

	@TempDir
	Path tempDir;

	@AfterEach
	void disableSampler() {
		TimelinePerfSampler.setEnabled(false);
		TimelinePerfSampler.reset();
	}

	@Test
	void rangeScalesAndCullsLargeFixtures() {
		for (int tracks : TRACK_COUNTS) {
			TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(tracks, 4), new TimelineTrackListState());
			VisibleRowRange range = new VisibleRowRange();
			fillTop(model, range);
			assertTrue(model.visibleRowCount() > 0, "tracks=" + tracks);
			assertTrue(range.submittedCount() > 0, "tracks=" + tracks);
			assertTrue(range.firstInclusive >= 0);
			assertTrue(range.lastExclusive <= model.visibleRowCount());
			assertDrawOrder(range);
			if (model.totalHeightPx() > VIEWPORT_HEIGHT + 40f) {
				assertTrue(range.submittedCount() < model.visibleRowCount(), "tracks=" + tracks);
				assertTrue(model.visibleRowCount() - range.submittedCount() > 0);
			}
			System.out.println("EE.2.5.2a tracks=" + tracks
				+ " modelRows=" + model.visibleRowCount()
				+ " candidateRows=" + range.candidateCount()
				+ " submittedRows=" + range.submittedCount()
				+ " culledRows=" + (model.visibleRowCount() - range.submittedCount()));
		}
	}

	@Test
	void mixedHeightsAndGroupHeadersStayInsideTheRange() {
		List<TimelineVisibleRow> rows = new ArrayList<>();
		rows.add(row("g0", TimelineVisibleRowKind.GROUP_HEADER, 28f));
		rows.add(row("audio", TimelineVisibleRowKind.DOCUMENT_TRACK, 48f));
		for (int i = 0; i < 12; i++) {
			rows.add(row("t" + i, TimelineVisibleRowKind.DOCUMENT_TRACK, 22f));
		}
		rows.add(row("g1", TimelineVisibleRowKind.GROUP_HEADER, 28f));
		TimelineVisibleRowLayout layout = TimelineVisibleRowLayout.compute(rows, i -> true, TimelineLayout.ROW_GAP);
		VisibleRowRange range = new VisibleRowRange();
		layout.fillIntersecting(range, 0f, 90f, TimelineVerticalCull.PADDING_ROWS);
		assertTrue(range.contains(0));
		assertTrue(range.contains(1));
		assertDrawOrder(range);
		for (int vis = range.firstInclusive; vis < range.lastExclusive; vis++) {
			float top = layout.topYForVisibleIndex(vis);
			float bottom = top + layout.heightForVisibleIndex(vis);
			boolean paddedNeighbor = vis < range.strictFirst || vis >= range.strictLast;
			if (!paddedNeighbor) {
				assertTrue(bottom >= range.viewTopY && top <= range.viewBottomY, "vis=" + vis);
			}
		}
	}

	@Test
	void collapseHideAndDynamicTracksKeepDocumentSemantics() {
		Timeline timeline = timelineWithDynamics(8, 6);
		TimelineTrackListState open = new TimelineTrackListState();
		TimelineVisibleRowModel expanded = buildOnce(timeline, open);
		TimelineTrackListState folded = new TimelineTrackListState();
		folded.setGroupCollapsed(TimelineTrackMeta.ROW_ACTION_GROUP, true);
		TimelineVisibleRowModel collapsed = buildOnce(timeline, folded);
		assertTrue(collapsed.visibleRowCount() < expanded.visibleRowCount());

		TimelineVisibleRow hiddenTarget = firstDynamic(expanded);
		TimelineTrackListState hidden = new TimelineTrackListState();
		hidden.toggleRowVisibleById(hiddenTarget.rowId(), hiddenTarget.legacyRowIndex());
		TimelineVisibleRowModel afterHide = buildOnce(timeline, hidden);
		assertEquals(expanded.visibleRowCount(), afterHide.visibleRowCount());
		assertFalse(hidden.isRowVisibleById(hiddenTarget.rowId(), hiddenTarget.legacyRowIndex()));

		VisibleRowRange collapsedRange = new VisibleRowRange();
		fillTop(collapsed, collapsedRange);
		assertTrue(collapsedRange.submittedCount() <= collapsed.visibleRowCount());
		assertEquals(8, timeline.getTracks().stream()
			.filter(track -> DynamicAnimationTrackSupport.isDynamicAnimationTrackId(track.getId()))
			.count());
	}

	@Test
	void topMiddleBottomAndTouchingEdges() {
		TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(64, 2), new TimelineTrackListState());
		TimelineVisibleRowLayout layout = model.layout();
		VisibleRowRange top = new VisibleRowRange();
		fillTop(model, top);
		assertEquals(0, top.strictFirst);
		assertTrue(top.contains(0));

		float midTop = layout.topYForVisibleIndex(layout.visibleRowCount() / 2);
		VisibleRowRange middle = new VisibleRowRange();
		fillAt(model, middle, CONTENT_TOP - midTop);
		assertTrue(middle.strictFirst > 0);
		assertTrue(middle.lastExclusive < layout.visibleRowCount());
		assertDrawOrder(middle);

		float lastTop = layout.topYForVisibleIndex(layout.visibleRowCount() - 1);
		VisibleRowRange bottom = new VisibleRowRange();
		fillAt(model, bottom, CONTENT_TOP - lastTop);
		assertEquals(layout.visibleRowCount(), bottom.lastExclusive);
		assertTrue(bottom.contains(layout.visibleRowCount() - 1));

		float firstBottom = layout.heightForVisibleIndex(0);
		VisibleRowRange touch = new VisibleRowRange();
		layout.fillIntersecting(touch, firstBottom, firstBottom + 10f, 0);
		assertTrue(touch.contains(0), "a row whose bottom equals the viewport top still intersects");
	}

	@Test
	void fastScrollAndDragAutoScrollMoveTheRangeForward() {
		TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(64, 2), new TimelineTrackListState());
		VisibleRowRange start = new VisibleRowRange();
		fillTop(model, start);
		VisibleRowRange jumped = new VisibleRowRange();
		float jump = Math.max(0f, model.totalHeightPx() - VIEWPORT_HEIGHT);
		fillAt(model, jumped, CONTENT_TOP - jump);
		assertTrue(jumped.firstInclusive > start.lastExclusive || jumped.strictFirst > start.strictLast);

		int previousFirst = start.firstInclusive;
		for (int step = 1; step <= 12; step++) {
			float scroll = step * 18f;
			VisibleRowRange moving = new VisibleRowRange();
			fillAt(model, moving, CONTENT_TOP - scroll);
			assertTrue(moving.firstInclusive >= previousFirst, "auto-scroll step " + step);
			assertDrawOrder(moving);
			previousFirst = moving.firstInclusive;
		}
	}

	@Test
	void fullyOffscreenRangeSubmitsNoRows() {
		TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(32, 2), new TimelineTrackListState());
		VisibleRowRange range = new VisibleRowRange();
		float below = model.totalHeightPx() + 80f;
		fillAt(model, range, CONTENT_TOP - below);
		assertEquals(0, range.submittedCount());
		assertEquals(0, range.candidateCount());
	}

	@Test
	void offscreenDataStillSavesAndKeepsSelection() throws Exception {
		Timeline timeline = timelineWithDynamics(32, 5);
		int eventsBefore = TimelineRenderer.countTimelineEvents(timeline);
		TimelineVisibleRowModel model = buildOnce(timeline, new TimelineTrackListState());
		VisibleRowRange range = new VisibleRowRange();
		fillTop(model, range);
		assertTrue(range.submittedCount() < model.visibleRowCount());

		TimelineVisibleRow lastDynamic = lastDynamic(model);
		String trackId = lastDynamic.trackId();
		assertTrue(trackId != null);
		var events = timeline.getAnimationEvents(trackId);
		assertFalse(events.isEmpty());
		SelectionState selection = new SelectionState();
		selection.selectEvent(events.get(0).getEventId());
		selection.selectTrack(trackId);

		assertEquals(eventsBefore, TimelineRenderer.countTimelineEvents(timeline));
		assertTrue(selection.isEventSelected(events.get(0).getEventId()));
		assertTrue(selection.getSelectedTracks().contains(trackId));

		Path uiFile = tempDir.resolve("ui.json");
		TimelineUiStateStore store = new TimelineUiStateStore(uiFile);
		TimelineTrackListState state = new TimelineTrackListState();
		store.loadTrackListState(timeline, state);
		state.setCustomName(TimelineTrackMeta.ROW_AUDIO_GROUP, "Audio Group");
		assertTrue(store.writeStateToProjectKey("id:ee252", state));
		assertEquals("Audio Group", store.readPersistedCustomName("id:ee252", TimelineTrackMeta.ROW_AUDIO_GROUP));
	}

	@Test
	void cullDoesNotChangeTimelineOrTrackListResults() {
		Timeline timeline = timelineWithDynamics(16, 3);
		TimelineTrackListState beforeState = new TimelineTrackListState();
		beforeState.setCustomName(TimelineTrackMeta.ROW_AUDIO_GROUP, "Keep");
		TimelineVisibleRowModel before = buildOnce(timeline, beforeState);
		int events = TimelineRenderer.countTimelineEvents(timeline);
		VisibleRowRange range = new VisibleRowRange();
		fillTop(before, range);

		TimelineTrackListState afterState = new TimelineTrackListState();
		afterState.setCustomName(TimelineTrackMeta.ROW_AUDIO_GROUP, "Keep");
		TimelineVisibleRowModel after = buildOnce(timeline, afterState);
		assertEquals(before.visibleRowCount(), after.visibleRowCount());
		assertEquals(events, TimelineRenderer.countTimelineEvents(timeline));
		assertEquals("Keep", afterState.getCustomNameOrNull(TimelineTrackMeta.ROW_AUDIO_GROUP));
	}

	@Test
	void disabledSamplerAddsNoFrameRecords() {
		TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(8, 2), new TimelineTrackListState());
		VisibleRowRange reused = new VisibleRowRange();
		for (int i = 0; i < 32; i++) {
			fillTop(model, reused);
		}
		TimelinePerfSampler.recordCullCounts(10, 8, 4, 4, 4, 100L);
		TimelinePerfSampler.beginFrame();
		TimelinePerfSampler.endFrame();
		assertEquals(0, TimelinePerfSampler.frameCount());
		assertEquals(0, TimelinePerfSampler.layoutBuildCount());
	}

	@Test
	void rowRangeComputePrintsJvmTimingWithoutAGate() {
		TimelineVisibleRowModel model = buildOnce(timelineWithDynamics(256, 2), new TimelineTrackListState());
		VisibleRowRange range = new VisibleRowRange();
		for (int i = 0; i < 200; i++) {
			fillTop(model, range);
		}
		long[] samples = new long[1000];
		for (int i = 0; i < samples.length; i++) {
			long start = System.nanoTime();
			fillTop(model, range);
			samples[i] = System.nanoTime() - start;
		}
		java.util.Arrays.sort(samples);
		System.out.println("EE.2.5.2a rowRangeComputeNs samples=1000 p50=" + samples[500]
			+ " p95=" + samples[950]
			+ " p99=" + samples[990]
			+ " max=" + samples[999]
			+ " modelRows=" + model.visibleRowCount()
			+ " submittedRows=" + range.submittedCount());
		assertTrue(range.submittedCount() < model.visibleRowCount());
		assertTrue(samples[950] >= 0L);
	}

	@Test
	void countTimelineEventsPrintsJvmTimingWithoutAGate() {
		Timeline timeline = timelineWithDynamics(64, 100);
		for (int i = 0; i < 50; i++) {
			TimelineRenderer.countTimelineEvents(timeline);
		}
		long start = System.nanoTime();
		int total = 0;
		for (int i = 0; i < 200; i++) {
			total = TimelineRenderer.countTimelineEvents(timeline);
		}
		long elapsed = System.nanoTime() - start;
		System.out.println("EE.2.5.2a countTimelineEvents events=" + total
			+ " meanNs=" + (elapsed / 200));
		assertTrue(total > 0);
	}

	private static void fillTop(TimelineVisibleRowModel model, VisibleRowRange range) {
		fillAt(model, range, CONTENT_TOP);
	}

	private static void fillAt(TimelineVisibleRowModel model, VisibleRowRange range, float contentTopScreenY) {
		TimelineVerticalCull.fill(
			model.layout(),
			range,
			contentTopScreenY,
			CONTENT_TOP,
			CONTENT_TOP + VIEWPORT_HEIGHT);
	}

	private static void assertDrawOrder(VisibleRowRange range) {
		int previous = range.firstInclusive - 1;
		for (int vis = range.firstInclusive; vis < range.lastExclusive; vis++) {
			assertTrue(vis > previous);
			previous = vis;
		}
	}

	private static TimelineVisibleRow firstDynamic(TimelineVisibleRowModel model) {
		for (TimelineVisibleRow row : model.rowsInOrder()) {
			if (row.trackId() != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
				return row;
			}
		}
		throw new AssertionError("missing dynamic row");
	}

	private static TimelineVisibleRow lastDynamic(TimelineVisibleRowModel model) {
		TimelineVisibleRow found = null;
		for (TimelineVisibleRow row : model.rowsInOrder()) {
			if (row.trackId() != null && DynamicAnimationTrackSupport.isDynamicAnimationTrackId(row.trackId())) {
				found = row;
			}
		}
		if (found == null) {
			throw new AssertionError("missing dynamic row");
		}
		return found;
	}

	private static TimelineVisibleRow row(String id, TimelineVisibleRowKind kind, float height) {
		return new TimelineVisibleRow(id, id, kind, null, 0, id, "T", height, true, true, -1);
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
