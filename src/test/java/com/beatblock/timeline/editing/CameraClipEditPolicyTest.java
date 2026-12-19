package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraClipEditPolicyTest {

	@Test
	void adjacentHalfOpenIntervalsDoNotOverlap() {
		assertFalse(CameraClipEditPolicy.intervalsOverlapHalfOpen(0.0, 5.0, 5.0, 10.0));
		assertTrue(CameraClipEditPolicy.containsTime(0.0, 5.0, 4.999));
		assertFalse(CameraClipEditPolicy.containsTime(0.0, 5.0, 5.0));
		assertTrue(CameraClipEditPolicy.containsTime(5.0, 10.0, 5.0));
	}

	@Test
	void partialContainmentAndIdenticalRangesOverlap() {
		assertTrue(CameraClipEditPolicy.intervalsOverlapHalfOpen(0.0, 6.0, 4.0, 8.0));
		assertTrue(CameraClipEditPolicy.intervalsOverlapHalfOpen(0.0, 10.0, 2.0, 4.0));
		assertTrue(CameraClipEditPolicy.intervalsOverlapHalfOpen(1.0, 3.0, 1.0, 3.0));
	}

	@Test
	void invalidIntervalsAreRejected() {
		assertFalse(CameraClipEditPolicy.isValidInterval(2.0, 2.0));
		assertFalse(CameraClipEditPolicy.isValidInterval(4.0, 1.0));
		assertFalse(CameraClipEditPolicy.isValidInterval(Double.NaN, 2.0));
		assertFalse(CameraClipEditPolicy.isValidInterval(0.0, Double.POSITIVE_INFINITY));
		assertFalse(CameraClipEditPolicy.isValidInterval(-1.0, 2.0));
	}

	@Test
	void moveBlocksAtNeighborBoundaryAndKeepsDuration() {
		Timeline timeline = Timeline.createDefault();
		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip left = TimelineOperations.addClip(camera, 0.0, 4.0);
		Clip moving = TimelineOperations.addClip(camera, 6.0, 8.0);
		double start = CameraClipEditPolicy.resolveBlockedMoveStart(
			camera, moving.getId(), 2.0, 2.0, moving.getStartTimeSeconds());
		assertEquals(4.0, start, 1e-9);
		assertEquals(left.getEndTimeSeconds(), start, 1e-9);
	}

	@Test
	void legacyOverlapCanEscapeIntoLegalGap() {
		Timeline timeline = Timeline.createDefault();
		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		TimelineOperations.addClip(camera, 0.0, 4.0);
		Clip overlapping = TimelineOperations.addClip(camera, 2.0, 5.0);
		double escaped = CameraClipEditPolicy.resolveBlockedMoveStart(
			camera, overlapping.getId(), 6.0, 3.0, overlapping.getStartTimeSeconds());
		assertEquals(6.0, escaped, 1e-9);
		assertTrue(CameraClipEditPolicy.isProposedBoundsLegal(camera, overlapping.getId(), 6.0, 9.0));
	}

	@Test
	void dragPreviewAllowsCrossingNeighbors() {
		assertEquals(2.0, CameraClipEditPolicy.resolveDragPreviewStart(2.0), 1e-9);
		assertEquals(0.0, CameraClipEditPolicy.resolveDragPreviewStart(-3.0), 1e-9);
	}

	@Test
	void trimFallsBackWhenFinalIntervalWouldConflict() {
		Timeline timeline = Timeline.createDefault();
		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		Clip left = TimelineOperations.addClip(camera, 0.0, 4.0);
		TimelineOperations.addClip(camera, 4.0, 8.0);
		double end = CameraClipEditPolicy.clampTrimEnd(
			camera, left.getId(), 0.0, 6.0, 0.05, left.getEndTimeSeconds());
		assertEquals(4.0, end, 1e-9);
	}

	@Test
	void trimCannotInvadeNeighbor() {
		Timeline timeline = Timeline.createDefault();
		Track camera = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		TimelineOperations.addClip(camera, 0.0, 4.0);
		Clip right = TimelineOperations.addClip(camera, 6.0, 10.0);
		double end = CameraClipEditPolicy.clampTrimEnd(camera, right.getId(), 6.0, 12.0, 0.05);
		assertEquals(12.0, end, 1e-9);
		Clip left = camera.getClips().getFirst();
		double leftEnd = CameraClipEditPolicy.clampTrimEnd(camera, left.getId(), 0.0, 8.0, 0.05);
		assertEquals(6.0, leftEnd, 1e-9);
		double leftStart = CameraClipEditPolicy.clampTrimStart(camera, right.getId(), 2.0, 10.0, 0.05);
		assertEquals(4.0, leftStart, 1e-9);
	}

	@Test
	void animationTrackIsNotConstrained() {
		Timeline timeline = Timeline.createDefault();
		Track animation = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		if (animation == null) {
			return;
		}
		TimelineOperations.addClip(animation, 0.0, 4.0);
		assertTrue(CameraClipEditPolicy.isProposedBoundsLegal(animation, null, 1.0, 3.0));
	}
}
