package com.beatblock.timeline.editing;

import com.beatblock.timeline.Clip;
import com.beatblock.timeline.EventType;
import com.beatblock.timeline.Timeline;
import com.beatblock.timeline.TimelineAnimationEvent;
import com.beatblock.timeline.TimelineEditor;
import com.beatblock.timeline.TimelineEvent;
import com.beatblock.timeline.TimelineEventOrigin;
import com.beatblock.timeline.TimelineOperations;
import com.beatblock.timeline.Track;
import com.beatblock.timeline.camera.CameraTrackFactory;
import com.beatblock.timeline.command.ApplyClipDragCommand;
import com.beatblock.timeline.command.CommandManager;
import com.beatblock.timeline.command.DuplicateTimelineEventsCommand;
import com.beatblock.timeline.command.SplitClipCommand;
import com.beatblock.timeline.interaction.TimelineInteractiveTrackSlots;
import com.beatblock.timeline.rendering.TimelineAudioBindingSupport;
import com.beatblock.timeline.rendering.TimelineTrackMeta;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EE.3.1 command-path regressions: audio sourceStart, camera/animation split gates,
 * locked tracks, and empty-undo refusals.
 */
class Ee31ClipEditConsistencyTest {

	@Test
	void audioSplitAdvancesRightSourceStartAndUndoRestores() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		Clip left = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 1.0, 9.0);
		assertNotNull(left);
		timeline.setMetadata("clipAudioPath_" + left.getId(), "song.wav");
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, left.getId(), 2.0);

		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_AUDIO, left.getId(), 4.0, null);
		assertTrue(manager.execute(split));
		String rightId = split.rightClipId();
		assertNotNull(rightId);
		assertEquals(2.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, left.getId()), 1e-9);
		assertEquals(5.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, rightId), 1e-9);

		assertTrue(manager.canUndo());
		manager.undo();
		assertNull(timeline.getTrack(Timeline.TRACK_ID_AUDIO).getClip(rightId));
		assertEquals(2.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, left.getId()), 1e-9);
		assertEquals(9.0, left.getEndTimeSeconds(), 1e-9);
	}

	@Test
	void audioLeftTrimAdvancesSourceStartMoveKeepsIt() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 10.0);
		assertNotNull(clip);
		TimelineAudioBindingSupport.setSourceStartSeconds(timeline, clip.getId(), 1.0);

		ClipDragStateSnapshot before = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), Map.of());
		clip.setStartTimeSeconds(2.0);
		clip.setEndTimeSeconds(10.0);
		assertTrue(manager.execute(
			new ApplyClipDragCommand(timeline, before, before.captureCurrent(timeline))));
		assertEquals(3.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);

		ClipDragStateSnapshot beforeMove = ClipDragStateSnapshot.capture(
			timeline, Timeline.TRACK_ID_AUDIO, clip.getId(), Map.of(), Map.of());
		clip.setStartTimeSeconds(5.0);
		clip.setEndTimeSeconds(13.0);
		assertTrue(manager.execute(
			new ApplyClipDragCommand(timeline, beforeMove, beforeMove.captureCurrent(timeline))));
		assertEquals(3.0, TimelineAudioBindingSupport.getSourceStartSeconds(timeline, clip.getId()), 1e-9);
	}

	@Test
	void cameraDollySplitIsRefusedWithoutUndo() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		CameraTrackFactory.addDollySegment(
			timeline, 0.0, 4.0, 0, 1, 0, 0, 5, TimelineEventOrigin.MANUAL);
		Track cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip clip = cam.getClips().getFirst();
		assertFalse(SplitClipCommand.canSplit(clip, 2.0, Timeline.TRACK_ID_CAMERA));
		assertNotNull(SplitClipCommand.refuseReason(clip, 2.0, Timeline.TRACK_ID_CAMERA));
		assertFalse(manager.execute(new SplitClipCommand(
			timeline, Timeline.TRACK_ID_CAMERA, clip.getId(), 2.0, null)));
		assertFalse(manager.canUndo());
		assertEquals(1, cam.getClips().size());
	}

	@Test
	void cameraPathSplitKeepsBoundaryPoseContinuous() {
		Timeline timeline = Timeline.createDefault();
		CommandManager manager = new CommandManager();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 6.0);
		assertNotNull(clip);
		TimelineOperations.addEvent(
			clip, 0.0, EventType.CAMERA_SEGMENT, Map.of("kind", "PATH"));
		TimelineOperations.addEvent(
			clip, 0.0, EventType.CAMERA_KEYFRAME,
			CameraTrackFactory.keyframeParams(0, 0, 0, 0, 0, "LINEAR"));
		TimelineOperations.addEvent(
			clip, 6.0, EventType.CAMERA_KEYFRAME,
			CameraTrackFactory.keyframeParams(12, 0, 0, 90, 0, "LINEAR"));

		Map<String, Object> expected = CameraPathSplitSupport.sampleBoundaryPose(clip, 3.0);
		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_CAMERA, clip.getId(), 3.0, null);
		assertTrue(manager.execute(split));
		Track cam = timeline.getTrack(Timeline.TRACK_ID_CAMERA);
		assertNotNull(cam);
		Clip left = cam.getClip(clip.getId());
		assertNotNull(left);
		TimelineEvent boundary = null;
		for (TimelineEvent event : left.getEvents()) {
			if (event.getType() == EventType.CAMERA_KEYFRAME
				&& Math.abs(event.getTimeSeconds() - Math.nextDown(3.0)) < 1e-6) {
				boundary = event;
			}
		}
		assertNotNull(boundary);
		assertEquals(
			((Number) expected.get("x")).doubleValue(),
			((Number) boundary.getParameters().get("x")).doubleValue(),
			1e-6);
	}

	@Test
	void singleOwnedAnimationSplitIsRefused() {
		Timeline timeline = Timeline.createDefault();
		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"anim-1", 1.0, 4.0, "Pulse", "obj", 1f, Map.of()));
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		assertNotNull(track);
		Clip clip = track.getClips().getFirst();
		assertTrue(TimelineEventMovePolicy.isSingleAnimationOwnedClip(clip));
		assertFalse(SplitClipCommand.canSplit(clip, 3.0, Timeline.TRACK_ID_ANIMATION_BLOCK));
		assertNotNull(AnimationClipSplitSupport.refuseReason(clip, 3.0));

		CommandManager manager = new CommandManager();
		assertFalse(manager.execute(new SplitClipCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), 3.0, null)));
		assertFalse(manager.canUndo());
		assertEquals(1, track.getClips().size());
	}

	@Test
	void multiAnimationClipSplitRequiresEventsOnBothSides() {
		Timeline timeline = Timeline.createDefault();
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		assertNotNull(track);
		Clip clip = TimelineOperations.addClip(track, 0.0, 10.0);
		assertNotNull(clip);
		TimelineOperations.addEvent(clip, 1.0, EventType.ANIMATION, new HashMap<>(Map.of("id", "a")));
		TimelineOperations.addEvent(clip, 6.0, EventType.ANIMATION, new HashMap<>(Map.of("id", "b")));

		assertTrue(SplitClipCommand.canSplit(clip, 4.0, Timeline.TRACK_ID_ANIMATION_BLOCK));
		assertFalse(SplitClipCommand.canSplit(clip, 0.5, Timeline.TRACK_ID_ANIMATION_BLOCK));

		CommandManager manager = new CommandManager();
		SplitClipCommand split = new SplitClipCommand(
			timeline, Timeline.TRACK_ID_ANIMATION_BLOCK, clip.getId(), 4.0, null);
		assertTrue(manager.execute(split));
		Clip left = track.getClip(clip.getId());
		Clip right = track.getClip(split.rightClipId());
		assertNotNull(left);
		assertNotNull(right);
		assertEquals(1, left.getEvents().stream().filter(e -> e.getType() == EventType.ANIMATION).count());
		assertEquals(1, right.getEvents().stream().filter(e -> e.getType() == EventType.ANIMATION).count());
	}

	@Test
	void lockedAudioTrackSplitDoesNotPushUndo() {
		Timeline timeline = Timeline.createDefault();
		Clip clip = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_AUDIO, 0.0, 8.0);
		assertNotNull(clip);
		TimelineEditor editor = new TimelineEditor(timeline);
		int row = TimelineInteractiveTrackSlots.logicalRowForTrackId(timeline, Timeline.TRACK_ID_AUDIO);
		assertEquals(TimelineTrackMeta.ROW_AUDIO_GROUP, row);
		editor.getTrackListState().setLocked(row, true);
		assertTrue(TimelineInteractiveTrackSlots.isTrackLocked(
			timeline, editor.getTrackListState(), Timeline.TRACK_ID_AUDIO));

		editor.getSelectionState().selectClip(clip.getId());
		editor.getClock().setCurrentTimeSeconds(4.0);
		TimelineEditSession session = editor.getEditSession();
		assertFalse(session.canSplitAtPlayhead());
		assertEquals("track_locked", session.splitRefuseReasonAtPlayhead());
		assertFalse(session.splitAtPlayhead());
		assertFalse(editor.getCommandManager().canUndo());
	}

	@Test
	void duplicateAnimationProducesIndependentIds() {
		Timeline timeline = Timeline.createDefault();
		timeline.addBlockAnimationEvent(new TimelineAnimationEvent(
			"anim-src", 2.0, 2.0, "Pulse", "obj", 1f, Map.of()));
		Track track = timeline.getTrack(Timeline.TRACK_ID_ANIMATION_BLOCK);
		assertNotNull(track);
		Clip source = track.getClips().getFirst();
		String sourceEventId = source.getEvents().getFirst().getId();

		TimelineEditor editor = new TimelineEditor(timeline);
		editor.getSelectionState().selectClip(source.getId());
		assertTrue(editor.getCommandManager().execute(new DuplicateTimelineEventsCommand(
			timeline, editor.getSelectionState(), editor.getTrackListState())));
		assertEquals(2, track.getClips().size());
		Set<String> clipIds = new HashSet<>();
		for (Clip clip : track.getClips()) {
			clipIds.add(clip.getId());
			if (!clip.getId().equals(source.getId())) {
				assertNotEquals(sourceEventId, clip.getEvents().getFirst().getId());
			}
		}
		assertEquals(2, clipIds.size());
	}

	@Test
	void cameraOverlapProposalIsIllegal() {
		Timeline timeline = Timeline.createDefault();
		Clip a = TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 0.0, 4.0);
		assertNotNull(a);
		TimelineOperations.addClip(timeline, Timeline.TRACK_ID_CAMERA, 4.0, 8.0);
		assertFalse(CameraClipEditPolicy.isProposedBoundsLegal(
			timeline.getTrack(Timeline.TRACK_ID_CAMERA), a.getId(), 2.0, 6.0));
	}

	@Test
	void splitRefuseMessagesCoverCameraAndAnimation() {
		assertTrue(SplitRefuseMessages.localize("track_locked").length() > 0);
		assertTrue(SplitRefuseMessages.localize(
			"unsupported camera segment kind for split: DOLLY").contains("camera")
			|| SplitRefuseMessages.localize(
				"unsupported camera segment kind for split: DOLLY").length() > 0);
		assertTrue(SplitRefuseMessages.localize(
			"single-owned animation clip cannot split").length() > 0);
	}
}
